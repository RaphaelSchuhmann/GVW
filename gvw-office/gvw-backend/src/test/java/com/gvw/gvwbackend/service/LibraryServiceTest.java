package com.gvw.gvwbackend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.gvw.gvwbackend.dto.request.AddScoreRequestDTO;
import com.gvw.gvwbackend.dto.request.UpdateScoreRequestDTO;
import com.gvw.gvwbackend.dto.response.FullScoreResponseDTO;
import com.gvw.gvwbackend.dto.response.ScoreResponseDTO;
import com.gvw.gvwbackend.exception.*;
import com.gvw.gvwbackend.model.AppSettings;
import com.gvw.gvwbackend.model.File;
import com.gvw.gvwbackend.model.Score;
import com.gvw.gvwbackend.model.helper.Database;
import com.gvw.gvwbackend.model.helper.LibraryData;
import com.gvw.gvwbackend.model.helper.LibrarySection;
import com.gvw.gvwbackend.model.helper.ScoreEntry;
import com.gvw.gvwbackend.util.FileUtils;
import com.gvw.gvwbackend.util.PDFGenerator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

@ExtendWith(MockitoExtension.class)
class LibraryServiceTest {

  @Mock private DbService dbService;

  @Mock private SseService sseService;

  @Mock private FileUtils fileUtils;

  @Mock private PDFGenerator pdfGenerator;

  @Mock private TemplateEngine templateEngine;

  @Mock private AppSettingsService appSettingsService;

  @Mock private ScoreIdService scoreIdService;

  @InjectMocks private LibraryService libraryService;

  private Score score;

  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(libraryService, "scoresDir", "./api-data/scores");

    score =
        Score.builder()
            .id("score-1")
            .rev("1-abc")
            .scoreId("SCORE-001")
            .title("Test Score")
            .artist("Test Artist")
            .type("SATB")
            .voices(List.of("Soprano", "Alto", "Tenor", "Bass"))
            .voiceCount(4)
            .isMixedChoir(false)
            .files(new ArrayList<>())
            .build();
  }

  @Test
  void getAllScores_Success() {
    when(dbService.findAll(Database.LIBRARY, Score.class)).thenReturn(List.of(score));

    List<ScoreResponseDTO> result = libraryService.getAllScores();

    assertEquals(1, result.size());
    assertEquals("score-1", result.getFirst().id());
    assertEquals("Test Score", result.getFirst().title());
  }

  @Test
  void getAllScores_Empty_ReturnsEmptyList() {
    when(dbService.findAll(Database.LIBRARY, Score.class)).thenReturn(List.of());

    List<ScoreResponseDTO> result = libraryService.getAllScores();

    assertTrue(result.isEmpty());
  }

  @Test
  void getFullScore_Success() {
    when(dbService.findById(Database.LIBRARY, "score-1", Score.class)).thenReturn(score);

    FullScoreResponseDTO result = libraryService.getFullScore("score-1");

    assertEquals("score-1", result.id());
    assertEquals("Test Score", result.title());
  }

  @Test
  void getFullScore_NullId_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> libraryService.getFullScore(null));
  }

  @Test
  void getFullScore_NotFound_ThrowsNotFound() {
    when(dbService.findById(Database.LIBRARY, "non-existent", Score.class)).thenReturn(null);

    assertThrows(NotFoundException.class, () -> libraryService.getFullScore("non-existent"));
  }

  @Test
  void checkScore_Success() {
    when(dbService.findById(Database.LIBRARY, "score-1", Score.class)).thenReturn(score);

    assertDoesNotThrow(() -> libraryService.checkScore("score-1"));
  }

  @Test
  void checkScore_NullId_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> libraryService.checkScore(null));
  }

  @Test
  void checkScore_NotFound_ThrowsNotFound() {
    when(dbService.findById(Database.LIBRARY, "non-existent", Score.class)).thenReturn(null);

    assertThrows(NotFoundException.class, () -> libraryService.checkScore("non-existent"));
  }

  @Test
  void createScore_Success() {
    AddScoreRequestDTO request =
        new AddScoreRequestDTO("New Score", "New Artist", "SATB", List.of("Soprano"), false, 1);

    CompletableFuture<String> future = new CompletableFuture<>();
    future.complete("N001");

    when(dbService.findByQuery(
            Database.LIBRARY,
            Map.of(
                "selector",
                Map.of("title", "New Score", "artist", "New Artist", "isMixedChoir", false)),
            Score.class))
        .thenReturn(List.of());
    when(scoreIdService.enqueueScoreIdRequest(eq("New Score"), any())).thenReturn(future);
    when(fileUtils.storeFiles(
            isNull(), eq("./api-data/scores"), eq(ErrorDomain.LIBRARY), eq(ErrorAction.CREATE)))
        .thenReturn(List.of());

    libraryService.createScore(request, null);

    verify(dbService).insert(eq(Database.LIBRARY), any(Score.class));
    verify(sseService).sendRefresh("SCORES");
  }

  @Test
  void createScore_DifferentChoirType_NotDuplicate() {
    AddScoreRequestDTO request =
        new AddScoreRequestDTO("New Score", "New Artist", "SATB", List.of("Soprano"), true, 1);

    CompletableFuture<String> future = new CompletableFuture<>();
    future.complete("N001");

    when(dbService.findByQuery(
            Database.LIBRARY,
            Map.of(
                "selector",
                Map.of("title", "New Score", "artist", "New Artist", "isMixedChoir", true)),
            Score.class))
        .thenReturn(List.of());
    when(scoreIdService.enqueueScoreIdRequest(eq("New Score"), any())).thenReturn(future);
    when(fileUtils.storeFiles(
            isNull(), eq("./api-data/scores"), eq(ErrorDomain.LIBRARY), eq(ErrorAction.CREATE)))
        .thenReturn(List.of());

    libraryService.createScore(request, null);

    verify(dbService).insert(eq(Database.LIBRARY), any(Score.class));
    verify(sseService).sendRefresh("SCORES");
  }

  @Test
  void createScore_Duplicate_ThrowsConflict() {
    AddScoreRequestDTO request =
        new AddScoreRequestDTO("Test Score", "Test Artist", "SATB", List.of("Soprano"), false, 1);
    when(dbService.findByQuery(
            Database.LIBRARY,
            Map.of(
                "selector",
                Map.of("title", "Test Score", "artist", "Test Artist", "isMixedChoir", false)),
            Score.class))
        .thenReturn(List.of(score));

    assertThrows(ConflictException.class, () -> libraryService.createScore(request, null));
  }

  @Test
  void createScore_ScoreIdRejected_ThrowsBadRequest() {
    AddScoreRequestDTO request =
        new AddScoreRequestDTO("New Score", "New Artist", "SATB", List.of("Soprano"), false, 1);

    CompletableFuture<String> future = new CompletableFuture<>();
    future.completeExceptionally(new BadRequestException("4000000"));

    when(dbService.findByQuery(
            Database.LIBRARY,
            Map.of(
                "selector",
                Map.of("title", "New Score", "artist", "New Artist", "isMixedChoir", false)),
            Score.class))
        .thenReturn(List.of());
    when(scoreIdService.enqueueScoreIdRequest(eq("New Score"), any())).thenReturn(future);

    assertThrows(BadRequestException.class, () -> libraryService.createScore(request, null));
  }

  @Test
  void createScore_InsertFailsButScoreCommitted_KeepsFiles() {
    AddScoreRequestDTO request =
        new AddScoreRequestDTO("New Score", "New Artist", "SATB", List.of("Soprano"), false, 1);

    CompletableFuture<String> future = new CompletableFuture<>();
    future.complete("N001");

    File storedFile = File.builder().id("file-1").extension("pdf").build();

    when(dbService.findByQuery(
            Database.LIBRARY,
            Map.of(
                "selector",
                Map.of("title", "New Score", "artist", "New Artist", "isMixedChoir", false)),
            Score.class))
        .thenReturn(List.of());
    when(dbService.findByQuery(
            Database.LIBRARY, Map.of("selector", Map.of("scoreId", "N001")), Score.class))
        .thenReturn(List.of(score));
    when(scoreIdService.enqueueScoreIdRequest(eq("New Score"), any())).thenReturn(future);
    when(fileUtils.storeFiles(
            isNull(), eq("./api-data/scores"), eq(ErrorDomain.LIBRARY), eq(ErrorAction.CREATE)))
        .thenReturn(List.of(storedFile));
    doThrow(new RuntimeException("timeout"))
        .when(dbService)
        .insert(eq(Database.LIBRARY), any(Score.class));

    assertThrows(RuntimeException.class, () -> libraryService.createScore(request, null));

    verify(fileUtils, never()).deleteFile(anyString(), anyString());
  }

  @Test
  void createScore_InsertFailsAndScoreNotCommitted_DeletesFiles() {
    AddScoreRequestDTO request =
        new AddScoreRequestDTO("New Score", "New Artist", "SATB", List.of("Soprano"), false, 1);

    CompletableFuture<String> future = new CompletableFuture<>();
    future.complete("N001");

    File storedFile = File.builder().id("file-1").extension("pdf").build();

    when(dbService.findByQuery(
            Database.LIBRARY,
            Map.of(
                "selector",
                Map.of("title", "New Score", "artist", "New Artist", "isMixedChoir", false)),
            Score.class))
        .thenReturn(List.of());
    when(dbService.findByQuery(
            Database.LIBRARY, Map.of("selector", Map.of("scoreId", "N001")), Score.class))
        .thenReturn(List.of());
    when(scoreIdService.enqueueScoreIdRequest(eq("New Score"), any())).thenReturn(future);
    when(fileUtils.storeFiles(
            isNull(), eq("./api-data/scores"), eq(ErrorDomain.LIBRARY), eq(ErrorAction.CREATE)))
        .thenReturn(List.of(storedFile));
    doThrow(new RuntimeException("timeout"))
        .when(dbService)
        .insert(eq(Database.LIBRARY), any(Score.class));

    assertThrows(RuntimeException.class, () -> libraryService.createScore(request, null));

    verify(fileUtils).deleteFile("file-1.pdf", "./api-data/scores");
  }

  @Test
  void deleteScore_Success() {
    when(dbService.findById(Database.LIBRARY, "score-1", Score.class)).thenReturn(score);

    libraryService.deleteScore("score-1");

    verify(dbService).delete(Database.LIBRARY, "score-1", "1-abc");
    verify(sseService).sendRefresh("SCORES");
  }

  @Test
  void deleteScore_NullId_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> libraryService.deleteScore(null));
  }

  @Test
  void deleteScore_NotFound_ThrowsNotFound() {
    when(dbService.findById(Database.LIBRARY, "non-existent", Score.class)).thenReturn(null);

    assertThrows(NotFoundException.class, () -> libraryService.deleteScore("non-existent"));
  }

  @Test
  void updateScore_Success() {
    UpdateScoreRequestDTO request =
        new UpdateScoreRequestDTO(
            "score-1",
            "Updated Title",
            "Test Artist",
            "SATB",
            List.of("Soprano"),
            1,
            false,
            "1-abc");
    when(dbService.findById(Database.LIBRARY, "score-1", Score.class)).thenReturn(score);
    when(dbService.update(Database.LIBRARY, "score-1", score)).thenReturn("2-def");

    String result = libraryService.updateScore(request, List.of(), List.of());

    assertEquals("2-def", result);
    verify(sseService).sendRefresh("SCORES");
  }

  @Test
  void updateScore_NotFound_ThrowsNotFound() {
    UpdateScoreRequestDTO request =
        new UpdateScoreRequestDTO(
            "non-existent", "Title", "Artist", "SATB", List.of("Soprano"), 1, false, "1-abc");
    when(dbService.findById(Database.LIBRARY, "non-existent", Score.class)).thenReturn(null);

    assertThrows(NotFoundException.class, () -> libraryService.updateScore(request, null, null));
  }

  @Test
  void exportLibraryAsPDF_Success_ReturnsPdfAndBuildsLibraryData() throws IOException {
    Score mixedScore =
        Score.builder()
            .id("score-2")
            .scoreId("B-002")
            .title("Mixed Score")
            .artist("Mixed Artist")
            .type("SSA")
            .voices(List.of("Soprano", "Soprano", "Alto"))
            .voiceCount(3)
            .isMixedChoir(true)
            .build();

    when(dbService.findAll(Database.LIBRARY, Score.class)).thenReturn(List.of(mixedScore, score));

    AppSettings settings =
        AppSettings.builder()
            .scoreCategories(Map.of("SATB", "SATB Category", "SSA", "SSA Category"))
            .build();
    when(appSettingsService.appSettings(ErrorAction.READ_ALL, ErrorResource.LIBRARY_CATEGORY))
        .thenReturn(settings);
    when(templateEngine.process(eq("pdf/library/libraryBase"), any(Context.class)))
        .thenReturn("<html>library</html>");

    ByteArrayOutputStream pdfOutput = new ByteArrayOutputStream();
    pdfOutput.write(new byte[] {'%', 'P', 'D', 'F'});
    when(pdfGenerator.generatePdf("<html>library</html>")).thenReturn(pdfOutput);

    ResponseEntity<StreamingResponseBody> response = libraryService.exportLibraryAsPDF();

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertEquals("application/pdf", response.getHeaders().getFirst("Content-Type"));
    assertEquals(
        "attachment; filename=\"Notenbibliothek.pdf\"",
        response.getHeaders().getFirst("Content-Disposition"));

    ByteArrayOutputStream responseBody = new ByteArrayOutputStream();
    assertNotNull(response.getBody());
    response.getBody().writeTo(responseBody);
    assertArrayEquals(pdfOutput.toByteArray(), responseBody.toByteArray());

    ArgumentCaptor<Context> contextCaptor = ArgumentCaptor.forClass(Context.class);
    verify(templateEngine).process(eq("pdf/library/libraryBase"), contextCaptor.capture());

    Context context = contextCaptor.getValue();
    assertEquals(Locale.GERMAN, context.getLocale());

    LibraryData data = (LibraryData) context.getVariable("data");
    assertNotNull(data);
    assertEquals(2, data.sections().size());

    LibrarySection maleSection = data.sections().getFirst();
    assertEquals("Männerchor", maleSection.name());
    assertEquals(1, maleSection.subSections().size());
    assertEquals("S", maleSection.subSections().getFirst().name());
    assertEquals(
        List.of(new ScoreEntry("SCORE-001", "Test Score", "SATB Category", "Test Artist")),
        maleSection.subSections().getFirst().scores());

    LibrarySection mixedSection = data.sections().get(1);
    assertEquals("Gemischterchor", mixedSection.name());
    assertEquals(1, mixedSection.subSections().size());
    assertEquals("B", mixedSection.subSections().getFirst().name());
    assertEquals(
        List.of(new ScoreEntry("B-002", "Mixed Score", "SSA Category", "Mixed Artist")),
        mixedSection.subSections().getFirst().scores());
  }

  @Test
  void exportLibraryAsPDF_EmptyLibrary_ReturnsEmptySections() throws IOException {
    when(dbService.findAll(Database.LIBRARY, Score.class)).thenReturn(List.of());
    when(appSettingsService.appSettings(ErrorAction.READ_ALL, ErrorResource.LIBRARY_CATEGORY))
        .thenReturn(AppSettings.builder().scoreCategories(Map.of()).build());
    when(templateEngine.process(eq("pdf/library/libraryBase"), any(Context.class)))
        .thenReturn("<html>empty library</html>");
    when(pdfGenerator.generatePdf("<html>empty library</html>"))
        .thenReturn(new ByteArrayOutputStream());

    ResponseEntity<StreamingResponseBody> response = libraryService.exportLibraryAsPDF();

    ByteArrayOutputStream responseBody = new ByteArrayOutputStream();
    assertNotNull(response.getBody());
    response.getBody().writeTo(responseBody);

    ArgumentCaptor<Context> contextCaptor = ArgumentCaptor.forClass(Context.class);
    verify(templateEngine).process(eq("pdf/library/libraryBase"), contextCaptor.capture());
    LibraryData data = (LibraryData) contextCaptor.getValue().getVariable("data");

    assertNotNull(data);
    assertEquals(2, data.sections().size());
    assertTrue(data.sections().stream().allMatch(section -> section.subSections().isEmpty()));
  }
}
