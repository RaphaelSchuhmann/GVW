package com.gvw.gvwbackend.controller;

import com.gvw.gvwbackend.model.helper.CalendarEntry;
import com.gvw.gvwbackend.service.CalendarService;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/calendar")
public class CalendarController {
  private final CalendarService calendarService;

  public CalendarController(CalendarService calendarService) {
    this.calendarService = calendarService;
  }

  @GetMapping("/{year}/{month}")
  public Map<String, List<String>> getDaysWithEventsForYearAndMonth(
      @PathVariable int year, @PathVariable int month) {
    List<String> dates = calendarService.getDaysWithEventsInMonth(month, year);
    return Map.of("dates", dates);
  }

  @GetMapping("/{year}/{month}/{day}")
  public Map<String, List<CalendarEntry>> getEventsForDay(
      @PathVariable int year, @PathVariable int month, @PathVariable int day) {
    List<CalendarEntry> entries = calendarService.getEntriesForDay(year, month, day);
    return Map.of("entries", entries);
  }
}
