package com.gvw.gvwbackend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.model.Score;
import com.gvw.gvwbackend.model.ScoreIdCounter;
import com.gvw.gvwbackend.model.helper.Database;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;

@ExtendWith(MockitoExtension.class)
class ScoreIdServiceTest {

  @Mock private DbService dbService;

  private ScoreIdService scoreIdService;

  @BeforeEach
  void setUp() {
    scoreIdService = new ScoreIdService(dbService);
    ReflectionTestUtils.invokeMethod(scoreIdService, "initialize");
  }

  @AfterEach
  void tearDown() {
    ReflectionTestUtils.invokeMethod(scoreIdService, "destroy");
  }

  @Test
  void enqueueScoreIdRequest_ExistingCounter_IncrementsAndReturnsId() throws Exception {
    ScoreIdCounter counter =
        ScoreIdCounter.builder().id("T").letter("T").count(4).rev("1-abc").build();

    when(dbService.findById(Database.SCORE_ID_COUNTERS, "T", ScoreIdCounter.class))
        .thenReturn(counter);
    when(dbService.update(eq(Database.SCORE_ID_COUNTERS), eq("T"), any(ScoreIdCounter.class)))
        .thenReturn("2-def");

    CompletableFuture<String> future =
        scoreIdService.enqueueScoreIdRequest("Twinkle Twinkle", ErrorAction.CREATE);

    assertEquals("T005", future.get(5, TimeUnit.SECONDS));
    assertEquals(5, counter.getCount());
    verify(dbService)
        .update(
            eq(Database.SCORE_ID_COUNTERS),
            eq("T"),
            argThat((ScoreIdCounter c) -> c.getCount() == 5));
    verify(dbService, never()).insert(eq(Database.SCORE_ID_COUNTERS), any());
  }

  @Test
  void enqueueScoreIdRequest_CounterNotFound_CreatesNewCounter() throws Exception {
    when(dbService.findById(Database.SCORE_ID_COUNTERS, "N", ScoreIdCounter.class))
        .thenThrow(notFound());

    CompletableFuture<String> future =
        scoreIdService.enqueueScoreIdRequest("New Score", ErrorAction.CREATE);

    assertEquals("N001", future.get(5, TimeUnit.SECONDS));

    ArgumentCaptor<ScoreIdCounter> captor = ArgumentCaptor.forClass(ScoreIdCounter.class);
    verify(dbService).insert(eq(Database.SCORE_ID_COUNTERS), captor.capture());
    ScoreIdCounter inserted = captor.getValue();
    assertEquals("N", inserted.getId());
    assertEquals("N", inserted.getLetter());
    assertEquals(1, inserted.getCount());
  }

  @Test
  void enqueueScoreIdRequest_CounterNull_CreatesNewCounter() throws Exception {
    when(dbService.findById(Database.SCORE_ID_COUNTERS, "N", ScoreIdCounter.class))
        .thenReturn(null);

    CompletableFuture<String> future =
        scoreIdService.enqueueScoreIdRequest("New Score", ErrorAction.CREATE);

    assertEquals("N001", future.get(5, TimeUnit.SECONDS));
    verify(dbService).insert(eq(Database.SCORE_ID_COUNTERS), any(ScoreIdCounter.class));
  }

  @Test
  void enqueueScoreIdRequest_DbFailure_CompletesFutureExceptionally() {
    when(dbService.findById(Database.SCORE_ID_COUNTERS, "T", ScoreIdCounter.class))
        .thenThrow(new RuntimeException("db down"));

    CompletableFuture<String> future =
        scoreIdService.enqueueScoreIdRequest("Twinkle", ErrorAction.CREATE);

    ExecutionException ex =
        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
    assertInstanceOf(RuntimeException.class, ex.getCause());
    assertEquals("db down", ex.getCause().getMessage());
  }

  @Test
  void enqueueScoreIdRequest_NameWithoutLetters_BadRequest() {
    CompletableFuture<String> future =
        scoreIdService.enqueueScoreIdRequest("123 !!!", ErrorAction.CREATE);

    ExecutionException ex =
        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
    assertInstanceOf(BadRequestException.class, ex.getCause());
    verifyNoInteractions(dbService);
  }

  @Test
  void enqueueScoreIdRequest_Umlauts_MapToBaseLetters() throws Exception {
    when(dbService.findById(eq(Database.SCORE_ID_COUNTERS), anyString(), eq(ScoreIdCounter.class)))
        .thenThrow(notFound());

    CompletableFuture<String> umlaut =
        scoreIdService.enqueueScoreIdRequest("Äpfel", ErrorAction.CREATE);
    CompletableFuture<String> uUmlaut =
        scoreIdService.enqueueScoreIdRequest("über", ErrorAction.CREATE);
    CompletableFuture<String> sharpS =
        scoreIdService.enqueueScoreIdRequest("Straße", ErrorAction.CREATE);

    assertEquals("A001", umlaut.get(5, TimeUnit.SECONDS));
    assertEquals("U001", uUmlaut.get(5, TimeUnit.SECONDS));
    assertEquals("S001", sharpS.get(5, TimeUnit.SECONDS));
  }

  @Test
  void transferAllScoreIds_EmptyLibrary_DoesNothing() {
    when(dbService.findAll(Database.LIBRARY, Score.class)).thenReturn(List.of());

    scoreIdService.transferAllScoreIds();

    verify(dbService, never()).findAll(eq(Database.SCORE_ID_COUNTERS), any());
    verify(dbService, never()).insert(any(), any());
  }

  @Test
  void transferAllScoreIds_CountersAlreadyExist_DoesNothing() {
    when(dbService.findAll(Database.LIBRARY, Score.class))
        .thenReturn(List.of(Score.builder().scoreId("A001").build()));
    when(dbService.findAll(Database.SCORE_ID_COUNTERS, ScoreIdCounter.class))
        .thenReturn(List.of(ScoreIdCounter.builder().id("A").count(1).build()));

    scoreIdService.transferAllScoreIds();

    verify(dbService, never()).insert(any(), any());
  }

  @Test
  void transferAllScoreIds_CreatesCountersWithHighestCounts() {
    when(dbService.findAll(Database.LIBRARY, Score.class))
        .thenReturn(
            List.of(
                Score.builder().scoreId("A001").build(),
                Score.builder().scoreId("A007").build(),
                Score.builder().scoreId("a003").build(),
                Score.builder().scoreId("B002").build(),
                Score.builder().scoreId("not-a-score-id").build(),
                Score.builder().scoreId(null).build()));
    when(dbService.findAll(Database.SCORE_ID_COUNTERS, ScoreIdCounter.class)).thenReturn(List.of());

    scoreIdService.transferAllScoreIds();

    ArgumentCaptor<ScoreIdCounter> captor = ArgumentCaptor.forClass(ScoreIdCounter.class);
    verify(dbService, times(2)).insert(eq(Database.SCORE_ID_COUNTERS), captor.capture());

    List<ScoreIdCounter> inserted = captor.getAllValues();
    assertEquals(2, inserted.size());
    assertTrue(
        inserted.stream()
            .anyMatch(
                c -> c.getId().equals("A") && c.getLetter().equals("A") && c.getCount() == 7));
    assertTrue(
        inserted.stream()
            .anyMatch(
                c -> c.getId().equals("B") && c.getLetter().equals("B") && c.getCount() == 2));
  }

  @Test
  void transferAllScoreIds_NoValidScoreIds_DoesNothing() {
    when(dbService.findAll(Database.LIBRARY, Score.class))
        .thenReturn(
            List.of(
                Score.builder().scoreId("invalid").build(), Score.builder().scoreId(null).build()));
    when(dbService.findAll(Database.SCORE_ID_COUNTERS, ScoreIdCounter.class)).thenReturn(List.of());

    scoreIdService.transferAllScoreIds();

    verify(dbService, never()).insert(any(), any());
  }

  @Test
  void transferAllScoreIds_InsertFailure_ThrowsIllegalStateException() {
    when(dbService.findAll(Database.LIBRARY, Score.class))
        .thenReturn(
            List.of(
                Score.builder().scoreId("A001").build(), Score.builder().scoreId("B001").build()));
    when(dbService.findAll(Database.SCORE_ID_COUNTERS, ScoreIdCounter.class)).thenReturn(List.of());
    doAnswer(
            invocation -> {
              ScoreIdCounter counter = invocation.getArgument(1);
              if ("A".equals(counter.getId())) {
                throw new RuntimeException("insert failed");
              }
              return null;
            })
        .when(dbService)
        .insert(eq(Database.SCORE_ID_COUNTERS), any(ScoreIdCounter.class));

    IllegalStateException ex =
        assertThrows(IllegalStateException.class, () -> scoreIdService.transferAllScoreIds());

    assertTrue(ex.getMessage().contains("1"));
    verify(dbService, times(2)).insert(eq(Database.SCORE_ID_COUNTERS), any(ScoreIdCounter.class));
  }

  private static HttpClientErrorException.NotFound notFound() {
    return mock(HttpClientErrorException.NotFound.class);
  }
}
