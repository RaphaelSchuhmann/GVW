package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.dto.request.AddScoreRequestDTO;
import com.gvw.gvwbackend.dto.request.UpdateScoreRequestDTO;
import com.gvw.gvwbackend.dto.response.FileDTO;
import com.gvw.gvwbackend.dto.response.FullScoreResponseDTO;
import com.gvw.gvwbackend.dto.response.ScoreResponseDTO;
import com.gvw.gvwbackend.exception.*;
import com.gvw.gvwbackend.model.AppSettings;
import com.gvw.gvwbackend.model.File;
import com.gvw.gvwbackend.model.Score;
import com.gvw.gvwbackend.model.helper.Database;
import com.gvw.gvwbackend.model.helper.LibraryData;
import com.gvw.gvwbackend.model.helper.LibrarySection;
import com.gvw.gvwbackend.model.helper.LibrarySubSection;
import com.gvw.gvwbackend.model.helper.ScoreEntry;
import com.gvw.gvwbackend.util.FileUtils;
import com.gvw.gvwbackend.util.PDFGenerator;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Service responsible for managing the score library.
 *
 * <p>Handles score CRUD operations, file storage, ZIP streaming, duplicate detection, and
 * synchronization notifications via SSE.
 */
@Slf4j
@Getter
@Service
public class LibraryService {
  private final DbService dbService;
  private final SseService sseService;
  private final AppSettingsService appSettingsService;
  private final FileUtils fileUtils;
  private final PDFGenerator pdfGenerator;
  private final TemplateEngine templateEngine;
  private final ScoreIdService scoreIdService;

  private static final Collator germanCollator = createGermanCollator();

  @Value("${scores.directory:./api-data/scores}")
  private String scoresDir;

  /**
   * Creates a new library service instance.
   *
   * @param dbService service used for database operations
   * @param sseService service used for broadcasting library changes
   * @param fileUtils utility used for score file operations
   * @param pdfGenerator generator used for PDF exports
   * @param templateEngine template engine used for PDF HTML rendering
   * @param appSettingsService service used for application settings
   */
  public LibraryService(
      DbService dbService,
      SseService sseService,
      FileUtils fileUtils,
      PDFGenerator pdfGenerator,
      TemplateEngine templateEngine,
      AppSettingsService appSettingsService,
      ScoreIdService scoreIdService) {
    this.dbService = dbService;
    this.sseService = sseService;
    this.fileUtils = fileUtils;
    this.templateEngine = templateEngine;
    this.pdfGenerator = pdfGenerator;
    this.appSettingsService = appSettingsService;
    this.scoreIdService = scoreIdService;
  }

  /**
   * Retrieves all scores stored in the library.
   *
   * <p>Loads score documents from the database and converts them into response DTOs containing
   * metadata and attachment names.
   *
   * @return response object containing all available scores
   */
  public List<ScoreResponseDTO> getAllScores() {
    List<Score> scores = dbService.findAll(Database.LIBRARY, Score.class);

    if (scores.isEmpty()) {
      return List.of();
    }

    List<Score> sortedScores =
        scores.stream().sorted(Comparator.comparing(Score::getTitle)).toList();

    return sortedScores.stream()
        .map(
            m ->
                new ScoreResponseDTO(
                    m.getId(),
                    m.getScoreId(),
                    m.getTitle(),
                    m.getArtist(),
                    m.getType(),
                    m.getVoices(),
                    m.getVoiceCount()))
        .toList();
  }

  /**
   * Retrieves a complete score.
   *
   * @param id identifier of the sore
   * @return complete score information
   * @throws BadRequestException if the identifier is invalid
   * @throws NotFoundException if the score does not exist
   */
  public FullScoreResponseDTO getFullScore(String id) {
    Score score = findScoreById(id, ErrorAction.READ_ONE);

    return new FullScoreResponseDTO(
        score.getId(),
        score.getRev(),
        score.getScoreId(),
        score.getTitle(),
        score.getArtist(),
        score.getType(),
        score.getVoices(),
        score.getVoiceCount(),
        score.getFiles() != null
            ? score.getFiles().stream()
                .map(m -> new FileDTO(m.getOriginalName(), m.getId()))
                .toList()
            : List.of());
  }

  /**
   * Checks whether a score exists.
   *
   * <p>This method is intended for validation before performing operations that require an existing
   * score document.
   *
   * @param id identifier of the score to check
   * @throws BadRequestException if the identifier is empty or null
   * @throws NotFoundException if no score exists with the given identifier
   */
  public void checkScore(String id) {
    findScoreById(id, ErrorAction.CHECK);
  }

  /**
   * Creates a new score entry and stores all uploaded files.
   *
   * <p>The operation stores uploaded files first, creates the database entry, and broadcasts a
   * library refresh event after successful creation.
   *
   * <p>If creation fails after files have been stored, all created files are removed to prevent
   * orphaned assets.
   *
   * @param request metadata of the score to create
   * @param files uploaded score files
   * @throws ConflictException if a score with identical metadata already exists
   * @throws RuntimeException if creation fails internally
   */
  public void createScore(AddScoreRequestDTO request, List<MultipartFile> files) {
    if (existsInLibrary(request.title(), request.artist(), request.isMixedChoir())) {
      throw new ConflictException(
          String.valueOf(ErrorDomain.LIBRARY.createCode(ErrorAction.CREATE, 409)));
    }

    List<File> metaList = new ArrayList<>();
    String scoreId = null;
    try {
      log.debug("Generating new score id");
      CompletableFuture<String> future =
          scoreIdService.enqueueScoreIdRequest(request.title(), ErrorAction.CREATE);
      scoreId = future.get(10, TimeUnit.SECONDS);

      log.debug("Storing score files");
      metaList = fileUtils.storeFiles(files, scoresDir, ErrorDomain.LIBRARY, ErrorAction.CREATE);
      log.debug("Score files stored successfully");

      Score score =
          Score.builder()
              .scoreId(scoreId)
              .title(request.title())
              .artist(request.artist())
              .type(request.type())
              .voices(request.voices())
              .voiceCount(request.voiceCount())
              .files(metaList)
              .isMixedChoir(request.isMixedChoir())
              .build();

      dbService.insert(Database.LIBRARY, score);

      sseService.sendRefresh("SCORES");
    } catch (Exception e) {
      if (isScoreCommitted(scoreId)) {
        log.warn(
            "Score {} was committed despite the failed create request; keeping its files", scoreId);
      } else {
        for (File orphan : metaList) {
          fileUtils.deleteFile(orphan.getId() + "." + orphan.getExtension(), scoresDir);
        }
      }

      if (e instanceof ConflictException)
        throw new ConflictException(
            String.valueOf(ErrorDomain.LIBRARY.createCode(ErrorAction.CREATE, 409)));
      if (e instanceof ExecutionException
          && e.getCause() instanceof BadRequestException badRequest) {
        throw badRequest;
      }
      throw new RuntimeException(
          String.valueOf(ErrorDomain.LIBRARY.createCode(ErrorAction.CREATE, 500)), e);
    }
  }

  /**
   * Checks whether a score document with the given score ID was committed to the library.
   *
   * <p>Used to reconcile uncertain insert outcomes (e.g. a timed-out CouchDB request): if the
   * document exists, its files must be preserved. Returns {@code true} when the lookup itself
   * fails, since the commit status is then unknown and deleting files could break a stored score.
   *
   * @param scoreId the generated score identifier
   * @return true if a committed score exists or the commit status cannot be determined
   */
  private boolean isScoreCommitted(String scoreId) {
    if (scoreId == null || scoreId.isBlank()) {
      return false;
    }

    try {
      Map<String, Object> query = Map.of("selector", Map.of("scoreId", scoreId));
      List<Score> result = dbService.findByQuery(Database.LIBRARY, query, Score.class);
      return result != null && !result.isEmpty();
    } catch (Exception ex) {
      log.warn("Failed to verify commit status of score {}", scoreId, ex);
      return true;
    }
  }

  /**
   * Deletes a score and all associated files.
   *
   * <p>Removes the database entry first and then deletes all physical files belonging to the score.
   *
   * @param id identifier of the score to delete
   * @throws BadRequestException if the identifier is invalid
   * @throws NotFoundException if the score does not exist
   */
  public void deleteScore(String id) {
    Score score = findScoreById(id, ErrorAction.DELETE);

    if (score.getFiles() != null) {
      for (File file : score.getFiles()) {
        fileUtils.deleteFile(file.getId() + "." + file.getExtension(), scoresDir);
      }
    }

    dbService.delete(Database.LIBRARY, score.getId(), score.getRev());

    sseService.sendRefresh("SCORES");
  }

  /**
   * Updates an existing score entry.
   *
   * <p>Supports metadata changes, file additions, and file removals. Newly uploaded files are
   * rolled back if the database update fails.
   *
   * @param request updated score information
   * @param newFiles files to add to the score
   * @param requestRemovedFiles ids of files to remove
   * @return new database revision identifier
   * @throws NotFoundException if the score does not exist
   * @throws RuntimeException if updating fails
   */
  public String updateScore(
      UpdateScoreRequestDTO request,
      List<MultipartFile> newFiles,
      List<String> requestRemovedFiles) {
    Score score = findScoreById(request.id(), ErrorAction.UPDATE);

    List<File> newlyStoredFiles = new ArrayList<>();
    List<File> filesToPhysicallyDelete = new ArrayList<>();

    List<File> updatedFileList =
        new ArrayList<>(score.getFiles() != null ? score.getFiles() : List.of());

    try {
      if (!requestRemovedFiles.isEmpty()) {
        Iterator<File> iterator = updatedFileList.iterator();
        while (iterator.hasNext()) {
          File file = iterator.next();
          if (requestRemovedFiles.contains(file.getId())) {
            filesToPhysicallyDelete.add(file);
            iterator.remove();
          }
        }
      }

      if (newFiles != null && !newFiles.isEmpty()) {
        log.debug("Storing new score files");
        newlyStoredFiles =
            fileUtils.storeFiles(newFiles, scoresDir, ErrorDomain.LIBRARY, ErrorAction.UPDATE);
        log.debug("New score files stored successfully");

        updatedFileList.addAll(newlyStoredFiles);
      }

      score.setRev(request.rev());
      score.setFiles(updatedFileList);
      score.setTitle(request.title());
      score.setArtist(request.artist());
      score.setType(request.type());
      score.setVoices(request.voices());
      score.setIsMixedChoir(request.isMixedChoir());
      score.setVoiceCount(request.voiceCount());

      String rev = dbService.update(Database.LIBRARY, score.getId(), score);

      for (File oldFile : filesToPhysicallyDelete) {
        try {
          fileUtils.deleteFile(oldFile.getId() + "." + oldFile.getExtension(), scoresDir);
        } catch (java.nio.file.InvalidPathException | SecurityException e) {
          log.warn(
              "Failed to delete file {} after successful update: {}",
              oldFile.getId(),
              e.getMessage());
        }
      }

      sseService.sendRefresh("SCORES");

      return rev;
    } catch (Exception e) {
      log.error("Update failed. Rolling back new uploads.", e);
      for (File newFile : newlyStoredFiles) {
        fileUtils.deleteFile(newFile.getId() + "." + newFile.getExtension(), scoresDir);
      }

      if (e instanceof ConflictException)
        throw new ConflictException(
            String.valueOf(ErrorDomain.LIBRARY.createCode(ErrorAction.UPDATE, 409)));

      throw new RuntimeException(
          String.valueOf(ErrorDomain.LIBRARY.createCode(ErrorAction.UPDATE, 500)), e);
    }
  }

  /**
   * Exports the complete score library as a PDF document.
   *
   * <p>Builds a German-language HTML template from all scores, grouped into male and mixed choir
   * sections, and streams the rendered PDF as an attachment.
   *
   * @return PDF response containing the library export
   */
  public ResponseEntity<StreamingResponseBody> exportLibraryAsPDF() {
    List<Score> scores = dbService.findAll(Database.LIBRARY, Score.class);

    Context context = new Context(Locale.GERMAN);
    context.setVariable("data", generateLibraryDataForPDF(scores));
    String htmlContent = templateEngine.process("pdf/library/libraryBase", context);

    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_TYPE, "application/pdf")
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"Notenbibliothek.pdf\"")
        .body(out -> pdfGenerator.generatePdf(htmlContent).writeTo(out));
  }

  /**
   * Builds the hierarchical library data used by the PDF template.
   *
   * @param scores scores to include in the export
   * @return library data grouped into choir sections and score ID subsections
   */
  private LibraryData generateLibraryDataForPDF(List<Score> scores) {
    AppSettings appSettings =
        appSettingsService.appSettings(ErrorAction.READ_ALL, ErrorResource.LIBRARY_CATEGORY);
    Map<String, String> categories = appSettings.getScoreCategories();

    Comparator<ScoreEntry> byScoreId =
        Comparator.comparing(ScoreEntry::id, Comparator.nullsLast(germanCollator));

    Map<Boolean, List<ScoreEntry>> partitioned =
        scores.stream()
            .collect(
                Collectors.partitioningBy(
                    Score::getIsMixedChoir,
                    Collectors.mapping(
                        s ->
                            new ScoreEntry(
                                s.getScoreId(),
                                s.getTitle(),
                                categories.getOrDefault(s.getType(), "Unbekannt"),
                                s.getArtist()),
                        Collectors.collectingAndThen(
                            Collectors.toList(),
                            list -> {
                              list.sort(byScoreId);
                              return List.copyOf(list);
                            }))));

    List<ScoreEntry> mixedChoirScoreEntries = partitioned.get(true);
    List<ScoreEntry> maleChoirScoreEntries = partitioned.get(false);

    List<LibrarySubSection> mixedChoirSubSections = toSubSections(mixedChoirScoreEntries);
    List<LibrarySubSection> maleChoirSubSections = toSubSections(maleChoirScoreEntries);

    LibrarySection maleChoirSection = new LibrarySection("Männerchor", maleChoirSubSections);
    LibrarySection mixedChoirSection = new LibrarySection("Gemischterchor", mixedChoirSubSections);

    return new LibraryData(List.of(maleChoirSection, mixedChoirSection));
  }

  /**
   * Retrieves a {@link Score} document by its unique identifier from the library database.
   *
   * @param id the unique identifier of the score; must not be {@code null} or blank
   * @param action the {@link ErrorAction} context used to generate specific error codes if lookup
   *     fails
   * @return the retrieved {@link Score} instance
   * @throws BadRequestException if {@code id} is {@code null} or blank
   * @throws NotFoundException if no {@link Score} document is found matching the provided {@code
   *     id}
   */
  public Score findScoreById(String id, ErrorAction action) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(String.valueOf(ErrorDomain.LIBRARY.createCode(action, 400)));
    }

    Score score = dbService.findById(Database.LIBRARY, id, Score.class);
    if (score == null) {
      throw new NotFoundException(String.valueOf(ErrorDomain.LIBRARY.createCode(action, 404)));
    }

    return score;
  }

  /**
   * Checks whether a score with the given identifying metadata already exists.
   *
   * @param title score title
   * @param artist score artist
   * @param isMixedChoir score flag indicating whether it is for a mixed choir or mens choir
   * @return true if an identical score already exists
   */
  private boolean existsInLibrary(String title, String artist, boolean isMixedChoir) {
    Map<String, Object> query =
        Map.of("selector", Map.of("title", title, "artist", artist, "isMixedChoir", isMixedChoir));
    List<Score> result = dbService.findByQuery(Database.LIBRARY, query, Score.class);

    return result != null && !result.isEmpty();
  }

  /** Creates a German collator used for locale-aware sorting. */
  private static Collator createGermanCollator() {
    Collator collator = Collator.getInstance(Locale.GERMANY);
    collator.setStrength(Collator.SECONDARY);
    return collator;
  }

  /**
   * Derives the PDF subsection key from a score identifier.
   *
   * @param scoreId score identifier
   * @return uppercase first character of the score ID, or {@code "#"} if blank
   */
  private String getPdfSubSectionKey(String scoreId) {
    if (scoreId == null || scoreId.isBlank()) {
      return "#";
    }

    String key = scoreId.trim().substring(0, 1);

    return switch (key) {
      case "Ä", "ä" -> "A";
      case "Ö", "ö" -> "O";
      case "Ü", "ü" -> "U";
      case "ß", "ẞ" -> "S";
      default -> key.toUpperCase(Locale.GERMANY);
    };
  }

  /**
   * Groups sorted score entries into subsections keyed by score ID prefix.
   *
   * @param sortedEntries score entries sorted by score ID
   * @return subsections ordered by German collation
   */
  private List<LibrarySubSection> toSubSections(List<ScoreEntry> sortedEntries) {
    Map<String, List<ScoreEntry>> grouped = new TreeMap<>(germanCollator);

    for (ScoreEntry entry : sortedEntries) {
      String key = getPdfSubSectionKey(entry.id());
      grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(entry);
    }

    return grouped.entrySet().stream()
        .map(e -> new LibrarySubSection(e.getKey(), List.copyOf(e.getValue())))
        .toList();
  }
}
