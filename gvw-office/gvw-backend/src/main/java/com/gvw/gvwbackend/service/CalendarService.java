package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.exception.ErrorDomain;
import com.gvw.gvwbackend.model.helper.CalendarEntry;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

record EventRecurrence(String monthlyKind, String dayOfMonth, String weekDay, String ordinal) {}

record EventDate(String date, String mode, EventRecurrence recurrence) {}

record MemberDates(String birthdate, String marriedSince, Boolean isMarried) {}

record EventEntry(
    String title, String time, String date, String mode, EventRecurrence recurrence) {}

record MemberEntry(
    String name, String surname, String birthdate, String marriedSince, boolean isMarried) {}

@Service
public class CalendarService {
  private final DbService dbService;
  private static final Logger log = LoggerFactory.getLogger(CalendarService.class);

  public CalendarService(DbService dbService) {
    this.dbService = dbService;
  }

  public List<String> getDaysWithEventsInMonth(int month, int year) {
    if (month < 0 || month > 11 || year < 1) {
      throw badRequest();
    }

    YearMonth yearMonth;
    try {
      yearMonth = YearMonth.of(year, month + 1);
    } catch (DateTimeException e) {
      throw badRequest();
    }

    DateTimeFormatter formatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    String startDate = yearMonth.atDay(1).atStartOfDay(ZoneOffset.UTC).format(formatter);

    String endDate =
        yearMonth.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).format(formatter);

    Map<String, Object> eventQuery =
        Map.of(
            "selector",
                Map.of(
                    "$or",
                    List.of(
                        Map.of(
                            "mode", Map.of("$regex", "(?i)^single$"),
                            "date", Map.of("$gte", startDate, "$lt", endDate)),
                        Map.of(
                            "mode", Map.of("$regex", "(?i)^weekly$"),
                            "status", Map.of("$ne", "finished"),
                            "date", Map.of("$lt", endDate)),
                        Map.of(
                            "mode", Map.of("$regex", "(?i)^monthly$"),
                            "status", Map.of("$ne", "finished"),
                            "date", Map.of("$lt", endDate)))),
            "fields", List.of("date", "mode", "recurrence"));

    List<EventDate> eventDates = dbService.findAllByQuery("events", eventQuery, EventDate.class);

    List<String> eventDatesForMonth = new ArrayList<>();

    for (int day = 1; day <= yearMonth.lengthOfMonth(); day++) {
      LocalDate targetDate = yearMonth.atDay(day);

      if (eventDates.stream().anyMatch(event -> occursOn(event, targetDate))) {
        eventDatesForMonth.add(targetDate.toString());
      }
    }

    String regex = String.format("^[0-9]{4}-%02d-", month + 1);

    Map<String, Object> memberQuery =
        Map.of(
            "selector",
                Map.of(
                    "$or",
                    List.of(
                        Map.of("birthdate", Map.of("$regex", regex)),
                        Map.of("isMarried", true, "marriedSince", Map.of("$regex", regex)))),
            "fields", List.of("birthdate", "marriedSince", "isMarried"));

    List<MemberDates> members = dbService.findAllByQuery("members", memberQuery, MemberDates.class);

    List<String> memberDates =
        members.stream()
            .flatMap(
                member ->
                    Stream.of(
                        replaceYear(member.birthdate(), year),
                        Boolean.TRUE.equals(member.isMarried())
                            ? replaceYear(member.marriedSince(), year)
                            : null))
            .filter(Objects::nonNull)
            .toList();

    return Stream.concat(eventDatesForMonth.stream(), memberDates.stream()).distinct().toList();
  }

  public List<CalendarEntry> getEntriesForDay(int year, int month, int day) {
    if (month < 0 || month > 11 || year < 1 || day < 1) {
      throw badRequest();
    }

    LocalDate date;
    try {
      date = LocalDate.of(year, month + 1, day);
    } catch (DateTimeException e) {
      throw badRequest();
    }

    DateTimeFormatter formatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    String startDate = date.atStartOfDay(ZoneOffset.UTC).format(formatter);
    String endDate = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).format(formatter);

    Map<String, Object> eventQuery =
        Map.of(
            "selector",
                Map.of(
                    "$or",
                    List.of(
                        Map.of(
                            "mode", Map.of("$regex", "(?i)^single$"),
                            "date", Map.of("$gte", startDate, "$lt", endDate)),
                        Map.of(
                            "mode", Map.of("$regex", "(?i)^weekly$"),
                            "status", Map.of("$ne", "finished"),
                            "date", Map.of("$lt", endDate)),
                        Map.of(
                            "mode", Map.of("$regex", "(?i)^monthly$"),
                            "status", Map.of("$ne", "finished"),
                            "date", Map.of("$lt", endDate)))),
            "fields", List.of("title", "time", "date", "mode", "recurrence"));

    List<EventEntry> eventEntries =
        dbService.findAllByQuery("events", eventQuery, EventEntry.class);

    String regex = String.format("^[0-9]{4}-%02d-%02d", month + 1, day);

    Map<String, Object> memberQuery =
        Map.of(
            "selector",
                Map.of(
                    "$or",
                    List.of(
                        Map.of("birthdate", Map.of("$regex", regex)),
                        Map.of("isMarried", true, "marriedSince", Map.of("$regex", regex)))),
            "fields", List.of("name", "surname", "birthdate", "marriedSince", "isMarried"));

    List<MemberEntry> memberEntries =
        dbService.findAllByQuery("members", memberQuery, MemberEntry.class);

    List<CalendarEntry> calendarEntries = new ArrayList<>();

    eventEntries.stream()
        .filter(event -> occursOn(event, date))
        .forEach(
            event ->
                calendarEntries.add(
                    new CalendarEntry(event.title(), LocalTime.parse(event.time()), false)));

    memberEntries.forEach(
        member -> {
          String name = member.name() + " " + member.surname();

          if (member.birthdate() != null
              && Pattern.compile(regex).matcher(member.birthdate()).find()) {
            int birthday =
                year - Instant.parse(member.birthdate()).atZone(ZoneOffset.UTC).getYear();

            calendarEntries.add(new CalendarEntry(birthday + ". Geburtstag: " + name, null, true));
          }

          if (member.isMarried()
              && member.marriedSince() != null
              && Pattern.compile(regex).matcher(member.marriedSince()).find()) {
            int anniversary =
                year - Instant.parse(member.marriedSince()).atZone(ZoneOffset.UTC).getYear();

            calendarEntries.add(
                new CalendarEntry(anniversary + ". Hochzeitstag: " + name, null, true));
          }
        });

    return calendarEntries;
  }

  private boolean occursOn(EventDate event, LocalDate targetDate) {
    return occursOn(event.date(), event.mode(), event.recurrence(), targetDate);
  }

  private boolean occursOn(EventEntry event, LocalDate targetDate) {
    return occursOn(event.date(), event.mode(), event.recurrence(), targetDate);
  }

  private boolean occursOn(
      String eventDate, String mode, EventRecurrence recurrence, LocalDate targetDate) {
    try {
      return occursOnUnsafe(eventDate, mode, recurrence, targetDate);
    } catch (RuntimeException e) {
      log.warn("Skipping event with invalid data: {}", eventDate, e);
      return false;
    }
  }

  private boolean occursOnUnsafe(
      String eventDate, String mode, EventRecurrence recurrence, LocalDate targetDate) {
    LocalDate startDate = Instant.parse(eventDate).atZone(ZoneOffset.UTC).toLocalDate();

    if (targetDate.isBefore(startDate)) {
      return false;
    }

    String normalizedMode = mode == null ? "" : mode.toLowerCase(Locale.ROOT);

    return switch (normalizedMode) {
      case "single" -> targetDate.equals(startDate);

      case "weekly" -> targetDate.getDayOfWeek() == startDate.getDayOfWeek();

      case "monthly" -> {
        if (recurrence == null) {
          yield false;
        }

        if ("date".equals(recurrence.monthlyKind())) {
          int dayOfMonth = Integer.parseInt(recurrence.dayOfMonth());

          yield targetDate.getDayOfMonth() == Math.min(dayOfMonth, targetDate.lengthOfMonth());
        }

        if ("weekday".equals(recurrence.monthlyKind())) {
          DayOfWeek weekDay = DayOfWeek.of(Integer.parseInt(recurrence.weekDay()));

          int ordinal = Integer.parseInt(recurrence.ordinal());

          int targetOrdinal = (targetDate.getDayOfMonth() - 1) / 7 + 1;

          yield targetDate.getDayOfWeek() == weekDay && targetOrdinal == ordinal;
        }

        yield false;
      }

      default -> false;
    };
  }

  private String replaceYear(String date, int year) {
    if (date == null || date.length() < 10) {
      return null;
    }
    return year + date.substring(4, 10);
  }

  private BadRequestException badRequest() {
    return new BadRequestException(
        String.valueOf(ErrorDomain.CALENDAR.createCode(ErrorAction.READ_ALL, 400)));
  }
}
