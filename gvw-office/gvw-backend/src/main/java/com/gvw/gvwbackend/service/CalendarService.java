package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.exception.ErrorDomain;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

record EventDate(String date) {}

record MemberBirthday(String birthdate) {}

@Service
public class CalendarService {
  private final DbService dbService;
  private static final Logger log = LoggerFactory.getLogger(CalendarService.class);

  public CalendarService(DbService dbService) {
    this.dbService = dbService;
  }

  public List<String> getDaysWithEventsInMonth(int month, int year) {
    if (month < 0 || year < 0) {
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
            Map.of("birthdate", Map.of("$regex", regex)),
            "fields",
            List.of("birthdate"));
    List<MemberBirthday> memberBirthdays =
        dbService.findByQuery("members", memberQuery, MemberBirthday.class);

    return Stream.concat(
            eventDates.stream().map(EventDate::date),
            memberBirthdays.stream().map(MemberBirthday::birthdate))
        .map(date -> Instant.parse(date).atZone(ZoneOffset.UTC).toLocalDate().toString())
        .distinct()
        .toList();
  }
}
