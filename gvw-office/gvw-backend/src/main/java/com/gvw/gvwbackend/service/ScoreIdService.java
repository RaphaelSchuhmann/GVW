package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.exception.ErrorDomain;
import com.gvw.gvwbackend.model.Score;
import com.gvw.gvwbackend.model.ScoreIdCounter;
import com.gvw.gvwbackend.model.helper.Database;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

record ScoreIdRequest(String scoreName, ErrorAction action, CompletableFuture<String> result) {}

/**
 * Generates unique score identifiers of the form {@code <LETTER><NNN>} (e.g. {@code A001}).
 *
 * <p>The leading letter is derived from the first letter of the score title, with German umlauts
 * mapped to their base letters ({@code Ä→A}, {@code Ö→O}, {@code Ü→U}, {@code ß→S}). The numeric
 * suffix is maintained per letter in a {@code score_id_counters} CouchDB collection, where each
 * counter document uses the letter itself as its {@code _id}.
 *
 * <p>Requests are processed asynchronously on a single worker thread fed by a {@link
 * BlockingQueue}, which serializes ID generation and prevents race conditions when multiple scores
 * are created concurrently.
 */
@Slf4j
@Service
public class ScoreIdService {
  private final DbService dbService;
  private final BlockingQueue<ScoreIdRequest> queue = new LinkedBlockingQueue<>();
  private Thread worker;

  public ScoreIdService(DbService dbService) {
    this.dbService = dbService;
  }

  /**
   * Starts the background worker thread that consumes queued score ID requests.
   *
   * <p>Invoked automatically by Spring via {@link PostConstruct}.
   */
  @PostConstruct
  private void initialize() {
    log.debug("Creating and starting worker thread for score id service");
    worker = new Thread(this::processQueue, "score-id-worker");
    worker.start();
  }

  /**
   * Stops the background worker thread.
   *
   * <p>Invoked automatically by Spring via {@link PreDestroy}.
   */
  @PreDestroy
  private void destroy() {
    log.debug("Interrupting worker thread of score id service");
    worker.interrupt();
  }

  /**
   * Enqueues a request to generate a new score ID for the given score title.
   *
   * <p>The returned {@link CompletableFuture} is completed by the worker thread once the ID has
   * been generated. If ID generation fails, the future is completed exceptionally with the
   * underlying error.
   *
   * @param scoreTitle title of the score, used to derive the leading letter of the ID
   * @param action error action context used for error code creation
   * @return future that will contain the generated score ID (e.g. {@code "A001"})
   */
  public CompletableFuture<String> enqueueScoreIdRequest(String scoreTitle, ErrorAction action) {
    log.debug("Enqueuing new score id request with title {}", scoreTitle);

    CompletableFuture<String> future = new CompletableFuture<>();
    queue.add(new ScoreIdRequest(scoreTitle, action, future));

    return future;
  }

  /**
   * Consumes score ID requests from the queue until the thread is interrupted.
   *
   * <p>Runs on the dedicated {@code score-id-worker} thread started by {@link #initialize()}.
   */
  private void processQueue() {
    while (!Thread.currentThread().isInterrupted()) {
      try {
        ScoreIdRequest request = queue.take();
        processRequest(request);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /**
   * Processes a single queued request and completes its result future.
   *
   * @param request the queued score ID request
   */
  private void processRequest(ScoreIdRequest request) {
    try {
      String id = generateId(request.scoreName(), request.action());
      request.result().complete(id);
    } catch (Exception ex) {
      log.error("Failed to generate score ID", ex);
      request.result().completeExceptionally(ex);
    }
  }

  /**
   * Generates the next score ID for the given score name.
   *
   * <p>If a counter document exists for the derived letter, its count is incremented and persisted
   * via {@link DbService#update}. Otherwise a new counter is created via {@link DbService#insert}
   * starting at count 1.
   *
   * @param name score title used to derive the leading letter
   * @param action error action context used for error code creation
   * @return the generated score ID (e.g. {@code "A001"})
   * @throws BadRequestException if the name is blank or contains no valid letter
   */
  private String generateId(String name, ErrorAction action) {
    log.debug("Generating new score id for name {}", name);

    String scoreIdChar = getScoreIdCharacterFromName(name, action);

    ScoreIdCounter counter;
    try {
      counter = dbService.findById(Database.SCORE_ID_COUNTERS, scoreIdChar, ScoreIdCounter.class);
    } catch (HttpClientErrorException.NotFound ex) {
      log.debug("No counter found for char {}. Creating a new counter.", scoreIdChar);
      return createNewScoreIdCounter(scoreIdChar, action);
    }

    if (counter == null) {
      return createNewScoreIdCounter(scoreIdChar, action);
    }

    Integer newCount = counter.getCount() + 1;
    counter.setCount(newCount);

    dbService.update(Database.SCORE_ID_COUNTERS, counter.getId(), counter);

    log.debug("Generated new score id for name {}", name);
    return scoreIdChar + "%03d".formatted(newCount);
  }

  /**
   * Initializes score ID counters from existing library scores.
   *
   * <p>Scans all score IDs in the {@code library} collection, extracts the leading letter and
   * numeric suffix of each valid ID, and creates one counter document per letter initialized to the
   * highest observed count. Does nothing if the library is empty, contains no valid score IDs, or
   * counters already exist in {@code score_id_counters}.
   *
   * @throws IllegalStateException if one or more counter initializations fail
   */
  public void transferAllScoreIds() {
    log.debug("Starting transfer of all score ids");
    List<Score> scores = dbService.findAll(Database.LIBRARY, Score.class);

    if (scores == null || scores.isEmpty()) {
      return;
    }

    List<ScoreIdCounter> existingCounters =
        dbService.findAll(Database.SCORE_ID_COUNTERS, ScoreIdCounter.class);

    if (existingCounters != null && !existingCounters.isEmpty()) {
      log.debug("Transferring score ids: no action required, database is already populated");
      return;
    }

    List<String> scoreIds =
        scores.stream().map(Score::getScoreId).filter(Objects::nonNull).toList();

    Pattern scoreIdPattern = Pattern.compile("^(\\p{L})(\\d+)$");

    Map<String, Integer> maxByPrefix = new HashMap<>();
    if (scoreIds.isEmpty()) {
      log.warn("No score ids found while transferring score ids");
      return;
    }

    for (String id : scoreIds) {
      Matcher matcher = scoreIdPattern.matcher(id.trim());
      if (!matcher.matches()) {
        log.warn("Found invalid score id {}", id.trim());
        continue;
      }

      String prefix = matcher.group(1).toUpperCase(Locale.ROOT);
      int count = Integer.parseInt(matcher.group(2));

      maxByPrefix.merge(prefix, count, Math::max);
    }

    int failures = 0;
    for (Map.Entry<String, Integer> entry : maxByPrefix.entrySet()) {
      try {
        log.debug(
            "Initializing new counter for character {} with count {}",
            entry.getKey(),
            entry.getValue());
        initializeNewScoreIdCounter(entry.getKey(), entry.getValue(), ErrorAction.UTILITY);
      } catch (Exception ex) {
        failures++;
        log.error("Failed to initialize new counter for {}", entry.getKey(), ex);
      }
    }
    if (failures > 0) {
      throw new IllegalStateException("Failed to initialize " + failures + " score ID counters");
    }
  }

  /**
   * Creates a new counter for the given letter with count 1 and returns the first score ID.
   *
   * @param character counter letter / document ID
   * @param action error action context used for error code creation
   * @return the first score ID for this letter (e.g. {@code "A001"})
   */
  private String createNewScoreIdCounter(String character, ErrorAction action) {
    Integer count = 1;
    initializeNewScoreIdCounter(character, count, action);
    return character + "%03d".formatted(count);
  }

  /**
   * Inserts a new counter document into {@code score_id_counters}.
   *
   * <p>The letter itself is used as the CouchDB document {@code _id}, since there is exactly one
   * counter per letter.
   *
   * @param character counter letter / document ID
   * @param count initial counter value
   * @param action error action context used for error code creation
   * @throws BadRequestException if the character is null or blank
   */
  private void initializeNewScoreIdCounter(String character, Integer count, ErrorAction action) {
    if (character == null || character.isBlank()) {
      throw new BadRequestException(String.valueOf(ErrorDomain.LIBRARY.createCode(action, 400)));
    }

    // Note: using the character as the document id here is fine as there should only be
    // one document per character
    ScoreIdCounter counter =
        ScoreIdCounter.builder().id(character).letter(character).count(count).build();

    dbService.insert(Database.SCORE_ID_COUNTERS, counter);
  }

  /**
   * Derives the counter letter from a score name.
   *
   * <p>Uses the first Unicode letter found in the name and maps it through {@link
   * #toSingleCharacterUpperCase(int)}.
   *
   * @param name score title
   * @param action error action context used for error code creation
   * @return single-character uppercase letter used as counter key
   * @throws BadRequestException if the name is blank or contains no letter
   */
  private String getScoreIdCharacterFromName(String name, ErrorAction action) {
    if (name == null || name.isBlank()) {
      throw new BadRequestException(String.valueOf(ErrorDomain.LIBRARY.createCode(action, 400)));
    }

    OptionalInt first = findFirstValidLetter(name);
    if (first.isPresent()) {
      return toSingleCharacterUpperCase(first.getAsInt());
    }

    log.debug("No valid character found in score name {}", name);
    throw new BadRequestException(String.valueOf(ErrorDomain.LIBRARY.createCode(action, 400)));
  }

  /**
   * Finds the first Unicode letter (any script) in the input string.
   *
   * @param input string to scan
   * @return the code point of the first letter, or empty if none exists
   */
  private OptionalInt findFirstValidLetter(String input) {
    return input.codePoints().filter(Character::isLetter).findFirst();
  }

  /**
   * Converts a letter code point to its single-character uppercase counter key.
   *
   * <p>German umlauts and {@code ß} are mapped to their base letters ({@code Ä/ä→A}, {@code Ö/ö→O},
   * {@code Ü/ü→U}, {@code ß/ẞ→S}) because multi-character uppercase expansions (e.g. {@code ß→SS})
   * cannot be used as a single-character key. All other characters are uppercased; if uppercasing
   * would produce multiple characters, the original character is returned unchanged.
   *
   * @param codePoint Unicode code point of the letter
   * @return single-character counter key
   */
  private String toSingleCharacterUpperCase(int codePoint) {
    return switch (codePoint) {
      case 'ä', 'Ä' -> "A";
      case 'ö', 'Ö' -> "O";
      case 'ü', 'Ü' -> "U";
      case 'ß', 'ẞ' -> "S";
      default -> {
        String original = Character.toString(codePoint);
        String upper = original.toUpperCase(Locale.ROOT);
        yield upper.codePointCount(0, upper.length()) == 1 ? upper : original;
      }
    };
  }
}
