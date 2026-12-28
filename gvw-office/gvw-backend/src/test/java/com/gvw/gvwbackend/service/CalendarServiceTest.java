package com.gvw.gvwbackend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.model.helper.CalendarEntry;
import com.gvw.gvwbackend.model.helper.Database;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CalendarServiceTest {

  @Mock private DbService dbService;

  @InjectMocks private CalendarService calendarService;

  // January 2027: month = 0, year = 2027
  // Jan 1 2027 is a Friday. Mondays: 4, 11, 18, 25. Fridays: 1, 8, 15, 22, 29.

  @BeforeEach
  void setUp() {
    lenient()
        .when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of());
    lenient()
        .when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventEntry.class)))
        .thenReturn(List.of());
    lenient()
        .when(dbService.findAllByQuery(eq(Database.MEMBERS), any(), eq(MemberDates.class)))
        .thenReturn(List.of());
    lenient()
        .when(dbService.findAllByQuery(eq(Database.MEMBERS), any(), eq(MemberEntry.class)))
        .thenReturn(List.of());
  }

  private static EventDate eventDate(String date, String mode, EventRecurrence recurrence) {
    return new EventDate(date, mode, recurrence);
  }

  private static EventEntry eventEntry(
      String title, String time, String date, String mode, EventRecurrence recurrence) {
    return new EventEntry(title, time, date, mode, recurrence);
  }

  // ---------- getDaysWithEventsInMonth: validation ----------

  @Test
  void getDaysWithEventsInMonth_NegativeMonth_ThrowsBadRequest() {
    assertThrows(
        BadRequestException.class, () -> calendarService.getDaysWithEventsInMonth(-1, 2027));
  }

  @Test
  void getDaysWithEventsInMonth_MonthTooLarge_ThrowsBadRequest() {
    assertThrows(
        BadRequestException.class, () -> calendarService.getDaysWithEventsInMonth(12, 2027));
  }

  @Test
  void getDaysWithEventsInMonth_ZeroYear_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> calendarService.getDaysWithEventsInMonth(0, 0));
  }

  // ---------- getDaysWithEventsInMonth: single events ----------

  @Test
  void getDaysWithEventsInMonth_SingleEventInMonth_ReturnsDate() {
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-01-15T10:00:00Z", "single", null)));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertTrue(result.contains("2027-01-15"));
    assertEquals(1, result.size());
  }

  @Test
  void getDaysWithEventsInMonth_SingleEventOutsideMonth_NotReturned() {
    // DB query would normally filter this out, but occursOn must still reject it
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-02-15T10:00:00Z", "single", null)));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertFalse(result.contains("2027-02-15"));
    assertTrue(result.stream().noneMatch(d -> d.startsWith("2027-02")));
  }

  // ---------- getDaysWithEventsInMonth: weekly recurrence ----------

  @Test
  void getDaysWithEventsInMonth_WeeklyEvent_ReturnsAllMatchingWeekdays() {
    // Starts Monday 2027-01-04 -> Mondays in Jan 2027: 4, 11, 18, 25
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-01-04T10:00:00Z", "weekly", null)));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertEquals(List.of("2027-01-04", "2027-01-11", "2027-01-18", "2027-01-25"), result);
  }

  @Test
  void getDaysWithEventsInMonth_WeeklyEventStartingMidMonth_OnlyFromStartDate() {
    // Starts Wednesday 2027-01-20 -> Wednesdays: 20, 27
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-01-20T10:00:00Z", "weekly", null)));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertEquals(List.of("2027-01-20", "2027-01-27"), result);
  }

  @Test
  void getDaysWithEventsInMonth_WeeklyEventStartingNextMonth_ReturnsEmpty() {
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-02-01T10:00:00Z", "weekly", null)));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertTrue(result.isEmpty());
  }

  // ---------- getDaysWithEventsInMonth: monthly recurrence ----------

  @Test
  void getDaysWithEventsInMonth_MonthlyDateKind_ReturnsDayOfMonth() {
    EventRecurrence recurrence = new EventRecurrence("date", "15", null, null);
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-01-15T10:00:00Z", "monthly", recurrence)));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertEquals(List.of("2027-01-15"), result);
  }

  @Test
  void getDaysWithEventsInMonth_MonthlyDateKind_ClampsToMonthLength() {
    // dayOfMonth 31 in February 2027 (28 days) -> clamps to Feb 28
    EventRecurrence recurrence = new EventRecurrence("date", "31", null, null);
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-01-31T10:00:00Z", "monthly", recurrence)));

    List<String> result = calendarService.getDaysWithEventsInMonth(1, 2027);

    assertEquals(List.of("2027-02-28"), result);
  }

  @Test
  void getDaysWithEventsInMonth_MonthlyWeekdayKind_ReturnsOrdinalWeekday() {
    // Second Monday (weekDay=1, ordinal=2) in Jan 2027 -> Jan 11
    EventRecurrence recurrence = new EventRecurrence("weekday", null, "1", "2");
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-01-04T10:00:00Z", "monthly", recurrence)));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertEquals(List.of("2027-01-11"), result);
  }

  @Test
  void getDaysWithEventsInMonth_MonthlyWithoutRecurrence_ReturnsEmpty() {
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-01-15T10:00:00Z", "monthly", null)));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertTrue(result.isEmpty());
  }

  @Test
  void getDaysWithEventsInMonth_UnknownMode_ReturnsEmpty() {
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-01-15T10:00:00Z", "yearly", null)));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertTrue(result.isEmpty());
  }

  // ---------- getDaysWithEventsInMonth: members ----------

  @Test
  void getDaysWithEventsInMonth_MemberBirthday_ReturnsDateInRequestedYear() {
    MemberDates member = new MemberDates("1990-01-15T00:00:00.000Z", null, false);
    when(dbService.findAllByQuery(eq(Database.MEMBERS), any(), eq(MemberDates.class)))
        .thenReturn(List.of(member));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertTrue(result.contains("2027-01-15"));
  }

  @Test
  void getDaysWithEventsInMonth_MarriedMember_ReturnsAnniversaryDate() {
    MemberDates member = new MemberDates(null, "2010-01-20T00:00:00.000Z", true);
    when(dbService.findAllByQuery(eq(Database.MEMBERS), any(), eq(MemberDates.class)))
        .thenReturn(List.of(member));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertTrue(result.contains("2027-01-20"));
  }

  @Test
  void getDaysWithEventsInMonth_UnmarriedMember_IgnoresMarriedSince() {
    MemberDates member = new MemberDates(null, "2010-01-20T00:00:00.000Z", false);
    when(dbService.findAllByQuery(eq(Database.MEMBERS), any(), eq(MemberDates.class)))
        .thenReturn(List.of(member));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertTrue(result.isEmpty());
  }

  @Test
  void getDaysWithEventsInMonth_DuplicateDates_ReturnedDistinct() {
    MemberDates member =
        new MemberDates("1990-01-15T00:00:00.000Z", "1990-01-15T00:00:00.000Z", true);
    when(dbService.findAllByQuery(eq(Database.MEMBERS), any(), eq(MemberDates.class)))
        .thenReturn(List.of(member));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertEquals(1, result.size());
  }

  // ---------- getEntriesForDay: validation ----------

  @Test
  void getEntriesForDay_InvalidMonth_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> calendarService.getEntriesForDay(2027, 12, 1));
  }

  @Test
  void getEntriesForDay_InvalidDay_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> calendarService.getEntriesForDay(2027, 0, 0));
  }

  @Test
  void getEntriesForDay_DayExceedsMonthLength_ThrowsBadRequest() {
    // February 2027 has 28 days
    assertThrows(BadRequestException.class, () -> calendarService.getEntriesForDay(2027, 1, 30));
  }

  @Test
  void getDaysWithEventsInMonth_UnsupportedYear_ThrowsBadRequest() {
    assertThrows(
        BadRequestException.class,
        () -> calendarService.getDaysWithEventsInMonth(0, Integer.MAX_VALUE));
  }

  // ---------- getEntriesForDay: events ----------

  @Test
  void getEntriesForDay_SingleEventOnDay_ReturnsEntry() {
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventEntry.class)))
        .thenReturn(
            List.of(eventEntry("Konzert", "18:00", "2027-01-15T18:00:00Z", "single", null)));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 15);

    assertEquals(1, result.size());
    assertEquals("Konzert", result.getFirst().title());
    assertEquals("18:00", result.getFirst().time().toString());
    assertFalse(result.getFirst().allDay());
  }

  @Test
  void getEntriesForDay_SingleEventOtherDay_NotReturned() {
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventEntry.class)))
        .thenReturn(
            List.of(eventEntry("Konzert", "18:00", "2027-01-16T18:00:00Z", "single", null)));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 15);

    assertTrue(result.isEmpty());
  }

  @Test
  void getEntriesForDay_WeeklyEventOnMatchingWeekday_Returned() {
    // Monday 2027-01-11
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventEntry.class)))
        .thenReturn(List.of(eventEntry("Probe", "19:00", "2027-01-04T19:00:00Z", "weekly", null)));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 11);

    assertEquals(1, result.size());
    assertEquals("Probe", result.getFirst().title());
  }

  @Test
  void getEntriesForDay_WeeklyEventOnOtherWeekday_NotReturned() {
    // Jan 15 2027 is a Friday, weekly event is on Mondays
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventEntry.class)))
        .thenReturn(List.of(eventEntry("Probe", "19:00", "2027-01-04T19:00:00Z", "weekly", null)));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 15);

    assertTrue(result.isEmpty());
  }

  @Test
  void getEntriesForDay_MixedCaseMode_StillMatches() {
    // Events stored before mode normalization may have mixed-case modes
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventEntry.class)))
        .thenReturn(List.of(eventEntry("Probe", "19:00", "2027-01-04T19:00:00Z", "Weekly", null)));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 11);

    assertEquals(1, result.size());
    assertEquals("Probe", result.getFirst().title());
  }

  @Test
  void getEntriesForDay_InvalidRecurrenceData_SkipsEventButKeepsOthers() {
    EventRecurrence badRecurrence = new EventRecurrence("date", "not-a-number", null, null);
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventEntry.class)))
        .thenReturn(
            List.of(
                eventEntry("Kaputt", "10:00", "2027-01-15T10:00:00Z", "monthly", badRecurrence),
                eventEntry("Konzert", "18:00", "2027-01-15T18:00:00Z", "single", null)));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 15);

    assertEquals(1, result.size());
    assertEquals("Konzert", result.getFirst().title());
  }

  @Test
  void getDaysWithEventsInMonth_InvalidRecurrenceData_DoesNotThrow() {
    EventRecurrence badRecurrence = new EventRecurrence("weekday", null, "9", "2");
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventDate.class)))
        .thenReturn(List.of(eventDate("2027-01-04T10:00:00Z", "monthly", badRecurrence)));

    List<String> result = calendarService.getDaysWithEventsInMonth(0, 2027);

    assertTrue(result.isEmpty());
  }

  @Test
  void getEntriesForDay_MonthlyDateEvent_OnMatchingDay_Returned() {
    EventRecurrence recurrence = new EventRecurrence("date", "15", null, null);
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventEntry.class)))
        .thenReturn(
            List.of(
                eventEntry("Monatlich", "20:00", "2027-01-15T20:00:00Z", "monthly", recurrence)));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 15);

    assertEquals(1, result.size());
    assertEquals("Monatlich", result.getFirst().title());
  }

  // ---------- getEntriesForDay: members ----------

  @Test
  void getEntriesForDay_MemberBirthday_ReturnsAllDayEntry() {
    MemberEntry member =
        new MemberEntry("Max", "Mustermann", "1990-01-15T00:00:00.000Z", null, false);
    when(dbService.findAllByQuery(eq(Database.MEMBERS), any(), eq(MemberEntry.class)))
        .thenReturn(List.of(member));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 15);

    assertEquals(1, result.size());
    CalendarEntry entry = result.getFirst();
    assertEquals("37. Geburtstag: Max Mustermann", entry.title());
    assertNull(entry.time());
    assertTrue(entry.allDay());
  }

  @Test
  void getEntriesForDay_MemberAnniversary_ReturnsAllDayEntry() {
    MemberEntry member =
        new MemberEntry("Max", "Mustermann", null, "2010-01-15T00:00:00.000Z", true);
    when(dbService.findAllByQuery(eq(Database.MEMBERS), any(), eq(MemberEntry.class)))
        .thenReturn(List.of(member));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 15);

    assertEquals(1, result.size());
    assertEquals("17. Hochzeitstag: Max Mustermann", result.getFirst().title());
  }

  @Test
  void getEntriesForDay_MemberNotMatchingDay_ReturnsEmpty() {
    MemberEntry member =
        new MemberEntry("Max", "Mustermann", "1990-01-16T00:00:00.000Z", null, false);
    when(dbService.findAllByQuery(eq(Database.MEMBERS), any(), eq(MemberEntry.class)))
        .thenReturn(List.of(member));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 15);

    assertTrue(result.isEmpty());
  }

  @Test
  void getEntriesForDay_EventAndMember_ReturnsBoth() {
    when(dbService.findAllByQuery(eq(Database.EVENTS), any(), eq(EventEntry.class)))
        .thenReturn(
            List.of(eventEntry("Konzert", "18:00", "2027-01-15T18:00:00Z", "single", null)));
    MemberEntry member =
        new MemberEntry("Max", "Mustermann", "1990-01-15T00:00:00.000Z", null, false);
    when(dbService.findAllByQuery(eq(Database.MEMBERS), any(), eq(MemberEntry.class)))
        .thenReturn(List.of(member));

    List<CalendarEntry> result = calendarService.getEntriesForDay(2027, 0, 15);

    assertEquals(2, result.size());
  }
}
