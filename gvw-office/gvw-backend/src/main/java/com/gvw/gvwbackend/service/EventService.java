package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.dto.request.AddEventRequestDTO;
import com.gvw.gvwbackend.dto.request.UpdateEventRequestDTO;
import com.gvw.gvwbackend.dto.response.EventResponseDTO;
import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.exception.ErrorDomain;
import com.gvw.gvwbackend.exception.NotFoundException;
import com.gvw.gvwbackend.mapper.EventMapper;
import com.gvw.gvwbackend.model.Event;
import com.gvw.gvwbackend.model.helper.Database;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Service responsible for managing calendar events.
 *
 * <p>Handles creation, retrieval, updating, and deletion of events. Event changes are broadcast
 * through {@link SseService} so connected clients can update their calendar data automatically.
 *
 * <p>This service also handles automatic status updates for expired single events when retrieving
 * the event list.
 */
@Slf4j
@Service
public class EventService {
  private final DbService dbService;
  private final EventMapper eventMapper;
  private final SseService sseService;

  public EventService(DbService dbService, EventMapper eventMapper, SseService sseService) {
    this.dbService = dbService;
    this.eventMapper = eventMapper;
    this.sseService = sseService;
  }

  /**
   * Retrieves all events from the database.
   *
   * <p>While loading events, expired single events that are still marked as "upcoming" are
   * automatically changed to "finished" and persisted.
   *
   * <p>If automatic status updates occur, connected clients receive an SSE refresh notification.
   *
   * @return all events formatted for the API response
   */
  public List<EventResponseDTO> allEvents() {
    List<Event> events = dbService.findAll(Database.EVENTS, Event.class);
    boolean changed = false;

    if (events.isEmpty()) {
      return List.of();
    }

    for (Event event : events) {
      if (event.getDate() == null || event.getStatus() == null || event.getMode() == null) {
        continue;
      }

      Instant eventDate;
      try {
        eventDate = Instant.parse(event.getDate());
      } catch (Exception ex) {
        log.error("Error converting event date string: {}", event.getDate(), ex);
        throw new RuntimeException(
            String.valueOf(ErrorDomain.EVENTS.createCode(ErrorAction.READ_ALL, 500)), ex);
      }

      if (eventDate.isBefore(Instant.now())
          && event.getStatus().equals("upcoming")
          && event.getMode().equalsIgnoreCase("single")) {
        event.setStatus("finished");
        try {
          String rev = dbService.update(Database.EVENTS, event.getId(), event);
          event.setRev(rev);
          changed = true;
        } catch (RuntimeException ex) {
          log.warn("Failed to persist automatic status change for event {}", event.getId(), ex);
          event.setStatus("upcoming");
        }
      }
    }

    if (changed) {
      sseService.sendRefresh("EVENTS");
    }

    return events.stream()
        .map(
            m ->
                new EventResponseDTO(
                    m.getId(),
                    m.getRev(),
                    m.getTitle(),
                    m.getType(),
                    m.getDate(),
                    m.getTime(),
                    m.getLocation(),
                    m.getDescription(),
                    m.getMode(),
                    m.getStatus(),
                    m.getRecurrence()))
        .toList();
  }

  /**
   * Checks whether an event exists.
   *
   * @param id database ID of the event
   * @throws BadRequestException if the ID is missing
   * @throws NotFoundException if no event exists with the given ID
   */
  public void checkEvent(String id) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.EVENTS.createCode(ErrorAction.CHECK, 400)));
    }

    Event event = dbService.findById(Database.EVENTS, id, Event.class);
    if (event == null) {
      throw new NotFoundException(
          String.valueOf(ErrorDomain.EVENTS.createCode(ErrorAction.CHECK, 404)));
    }
  }

  /**
   * Creates a new calendar event.
   *
   * <p>The recurrence configuration is validated before storing the event. After successful
   * creation, connected clients are notified through SSE.
   *
   * @param request event creation data
   * @throws BadRequestException if the recurrence configuration is invalid
   */
  public void addEvent(AddEventRequestDTO request) {
    if (!validateRecurrence(request.mode(), request.recurrence())) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.EVENTS.createCode(ErrorAction.CREATE, 400)));
    }

    Event event = createEventFromRequest(request);

    dbService.insert(Database.EVENTS, event);

    sseService.sendRefresh("EVENTS");
  }

  /**
   * Deletes an existing event.
   *
   * <p>After successful deletion, connected clients are notified through SSE.
   *
   * @param id database ID of the event
   * @throws BadRequestException if the ID is missing
   * @throws NotFoundException if the event does not exist
   */
  public void deleteEvent(String id) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.EVENTS.createCode(ErrorAction.DELETE, 400)));
    }

    Event event = dbService.findById(Database.EVENTS, id, Event.class);
    if (event == null) {
      throw new NotFoundException(
          String.valueOf(ErrorDomain.EVENTS.createCode(ErrorAction.DELETE, 404)));
    }

    dbService.delete(Database.EVENTS, event.getId(), event.getRev());

    sseService.sendRefresh("EVENTS");
  }

  /**
   * Toggles the status of an event between "upcoming" and "finished".
   *
   * @param id database ID of the event
   * @param _rev CouchDB revision used for optimistic locking
   * @return updated CouchDB revision
   */
  public String updateEventStatus(String id, String _rev) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.EVENTS.createCode(ErrorAction.UPDATE, 400)));
    }

    Event event = dbService.findById(Database.EVENTS, id, Event.class);
    if (event == null) {
      throw new NotFoundException(
          String.valueOf(ErrorDomain.EVENTS.createCode(ErrorAction.UPDATE, 404)));
    }

    event.setRev(_rev);

    if ("upcoming".equals(event.getStatus())) {
      event.setStatus("finished");
    } else {
      event.setStatus("upcoming");
    }

    String rev = dbService.update(Database.EVENTS, event.getId(), event);

    sseService.sendRefresh("EVENTS");

    return rev;
  }

  /**
   * Updates event information using values from an update request.
   *
   * <p>The mapper updates existing fields while preserving database identity information such as
   * the document ID.
   *
   * @param request updated event data
   * @return updated CouchDB revision
   */
  public String updateEvent(UpdateEventRequestDTO request) {
    Event event = dbService.findById(Database.EVENTS, request.id(), Event.class);

    if (event == null) {
      throw new NotFoundException(
          String.valueOf(ErrorDomain.EVENTS.createCode(ErrorAction.UPDATE, 404)));
    }

    eventMapper.updateEventFromDto(request, event);

    if (event.getMode() != null) {
      event.setMode(event.getMode().toLowerCase(Locale.ROOT));
    }

    event.setRecurrence(normalizeRecurrence(event.getRecurrence()));

    event.setRev(request.rev());

    if (!validateRecurrence(event.getMode(), event.getRecurrence())) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.EVENTS.createCode(ErrorAction.UPDATE, 400)));
    }

    String rev = dbService.update(Database.EVENTS, event.getId(), event);

    sseService.sendRefresh("EVENTS");

    return rev;
  }

  /**
   * Validates whether the recurrence configuration matches the selected event mode.
   *
   * <p>Single and weekly events do not require additional recurrence data. Monthly events require
   * either:
   *
   * <ul>
   *   <li>a weekday + ordinal combination (for example: second Monday)
   *   <li>a specific day of month
   * </ul>
   *
   * @param mode event recurrence mode
   * @param recurrence recurrence configuration
   * @return true if the recurrence configuration is valid
   */
  private boolean validateRecurrence(String mode, Event.Recurrence recurrence) {
    if (mode.equalsIgnoreCase("single") || mode.equalsIgnoreCase("weekly")) return true;

    if (recurrence == null) return false;

    if (mode.equalsIgnoreCase("monthly")
        && recurrence.getMonthlyKind() != null
        && !recurrence.getMonthlyKind().isBlank()) {
      return switch (recurrence.getMonthlyKind().trim()) {
        case "weekday" ->
            isValidIntInRange(recurrence.getWeekDay(), 1, 7)
                && isValidIntInRange(recurrence.getOrdinal(), 1, 5);
        case "date" -> isValidIntInRange(recurrence.getDayOfMonth(), 1, 31);
        default -> false;
      };
    }

    return false;
  }

  private boolean isValidIntInRange(String value, int min, int max) {
    if (value == null || value.isBlank()) return false;
    try {
      int parsed = Integer.parseInt(value.trim());
      return parsed >= min && parsed <= max;
    } catch (NumberFormatException e) {
      return false;
    }
  }

  private Event.Recurrence normalizeRecurrence(Event.Recurrence recurrence) {
    if (recurrence == null) return null;

    recurrence.setMonthlyKind(trimToNull(recurrence.getMonthlyKind()));
    recurrence.setDayOfMonth(trimToNull(recurrence.getDayOfMonth()));
    recurrence.setWeekDay(trimToNull(recurrence.getWeekDay()));
    recurrence.setOrdinal(trimToNull(recurrence.getOrdinal()));

    return recurrence;
  }

  private String trimToNull(String value) {
    if (value == null) return null;
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  private Event createEventFromRequest(AddEventRequestDTO request) {
    Event event = new Event();
    event.setTitle(request.title());
    event.setType(request.type());
    event.setDate(request.date());
    event.setTime(request.time());
    event.setLocation(request.location());
    event.setDescription(request.description());
    event.setMode(request.mode().toLowerCase(Locale.ROOT));
    event.setStatus(request.status());
    event.setRecurrence(normalizeRecurrence(request.recurrence()));

    return event;
  }
}
