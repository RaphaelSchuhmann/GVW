package com.gvw.gvwbackend.model.helper;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalTime;
import java.util.UUID;

public record CalendarEntry(
    String id, String title, @JsonFormat(pattern = "HH:mm") LocalTime time, boolean allDay) {
  public CalendarEntry(String title, LocalTime time, boolean allDay) {
    this(UUID.randomUUID().toString(), title, time, allDay);
  }
}
