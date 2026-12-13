package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.exception.ErrorDomain;
import com.gvw.gvwbackend.model.helper.CalendarEntry;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

record EventDate(String date) {}

record MemberDates(String birthdate, String marriedSince, Boolean isMarried) {}

record EventEntry(String title, String time) {}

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
      throw new BadRequestException(
          String.valueOf(ErrorDomain.CALENDAR.createCode(ErrorAction.READ_ALL, 400)));
    }

    YearMonth yearMonth = YearMonth.of(year, month + 1);

    String startDate =
        yearMonth.atDay(1).atStartOfDay(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT);

    String endDate =
        yearMonth
            .plusMonths(1)
            .atDay(1)
            .atStartOfDay(ZoneOffset.UTC)
            .format(DateTimeFormatter.ISO_INSTANT);

    // TODO: Ask if recurrence should be respected here
    Map<String, Object> eventQuery =
        Map.of(
            "selector",
            Map.of("date", Map.of("$gte", startDate, "$lt", endDate)),
            "fields",
            List.of("date"));
    List<EventDate> eventDates = dbService.findByQuery("events", eventQuery, EventDate.class);

    String regex = String.format("^[0-9]{4}-%02d-", month + 1);
    Map<String, Object> memberQuery =
        Map.of(
            "selector",
            Map.of(
                "$or",
                List.of(
                    Map.of("birthdate", Map.of("$regex", regex)),
                    Map.of("isMarried", true, "marriedSince", Map.of("$regex", regex)))),
            "fields",
            List.of("birthdate", "marriedSince", "isMarried"));
    List<MemberDates> members = dbService.findByQuery("members", memberQuery, MemberDates.class);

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

    return Stream.concat(eventDates.stream().map(EventDate::date), memberDates.stream())
        .map(date -> Instant.parse(date).atZone(ZoneOffset.UTC).toLocalDate().toString())
        .distinct()
        .toList();
  }

  public List<CalendarEntry> getEntriesForDay(int year, int month, int day) {
    if (month < 0 || month > 11 || year < 1 || day < 1) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.CALENDAR.createCode(ErrorAction.READ_ALL, 400)));
    }

    LocalDate date = LocalDate.of(year, month + 1, day);

    DateTimeFormatter formatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    String startDate = date.atStartOfDay(ZoneOffset.UTC).format(formatter);

    String endDate = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).format(formatter);

    Map<String, Object> eventQuery =
        Map.of(
            "selector",
            Map.of("date", Map.of("$gte", startDate, "$lt", endDate)),
            "fields",
            List.of("title", "time"));

    List<EventEntry> eventEntries = dbService.findByQuery("events", eventQuery, EventEntry.class);

    String regex = String.format("^[0-9]{4}-%02d-%02d", month + 1, day);
    Map<String, Object> memberQuery =
        Map.of(
            "selector",
            Map.of(
                "$or",
                List.of(
                    Map.of("birthdate", Map.of("$regex", regex)),
                    Map.of("isMarried", true, "marriedSince", Map.of("$regex", regex)))),
            "fields",
            List.of("name", "surname", "birthdate", "marriedSince", "isMarried"));

    List<MemberEntry> memberEntries =
        dbService.findByQuery("members", memberQuery, MemberEntry.class);

    List<CalendarEntry> calendarEntries = new ArrayList<>();

    eventEntries.forEach(
        event -> {
          calendarEntries.add(
              new CalendarEntry(event.title(), LocalTime.parse(event.time()), false));
        });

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

  private String replaceYear(String date, int year) {
    return date == null ? null : year + date.substring(4);
  }
}
