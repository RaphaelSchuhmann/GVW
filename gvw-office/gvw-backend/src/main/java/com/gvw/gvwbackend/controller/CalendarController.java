package com.gvw.gvwbackend.controller;

import com.gvw.gvwbackend.service.CalendarService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/calendar")
public class CalendarController {
  private final CalendarService calendarService;

  public CalendarController(CalendarService calendarService) {
    this.calendarService = calendarService;
  }

  @GetMapping("/{year}/{month}")
  public Map<String, List<String>> getDaysWithEventsForYearAndMonth(@PathVariable int year, @PathVariable int month) {
    List<String> dates = calendarService.getDaysWithEventsInMonth(month, year);
    return Map.of("dates", dates);
  }
}
