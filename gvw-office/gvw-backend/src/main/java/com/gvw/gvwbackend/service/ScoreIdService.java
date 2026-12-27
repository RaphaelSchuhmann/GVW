package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.exception.ErrorDomain;
import com.gvw.gvwbackend.model.Score;
import com.gvw.gvwbackend.model.ScoreIdCounter;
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

@Slf4j
@Service
public class ScoreIdService {
  private final DbService dbService;
  private final BlockingQueue<ScoreIdRequest> queue = new LinkedBlockingQueue<>();
  private Thread worker;

  public ScoreIdService(DbService dbService) {
    this.dbService = dbService;
  }

  @PostConstruct
  private void initialize() {
    log.debug("Creating and starting worker thread for score id service");
    worker = new Thread(this::processQueue, "score-id-worker");
    worker.start();
  }

  @PreDestroy
  private void destroy() {
    log.debug("Interrupting worker thread of score id service");
    worker.interrupt();
  }

  public CompletableFuture<String> enqueueScoreIdRequest(String scoreTitle, ErrorAction action) {
    log.debug("Enqueuing new score id request with title {}", scoreTitle);

    CompletableFuture<String> future = new CompletableFuture<>();
    queue.add(new ScoreIdRequest(scoreTitle, action, future));

    return future;
  }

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

  private void processRequest(ScoreIdRequest request) {
    try {
      String id = generateId(request.scoreName(), request.action());
      request.result().complete(id);
    } catch (Exception ex) {
      log.error("Failed to generate score ID", ex);
      request.result().completeExceptionally(ex);
    }
  }

  private String generateId(String name, ErrorAction action) {
    log.debug("Generating new score id for name {}", name);

    String scoreIdChar = getScoreIdCharacterFromName(name, action);

    ScoreIdCounter counter;
    try {
      counter = dbService.findById("score_id_counters", scoreIdChar, ScoreIdCounter.class);
    } catch (HttpClientErrorException.NotFound ex) {
      log.debug("No counter found for char {}. Creating a new counter.", scoreIdChar);
      return createNewScoreIdCounter(scoreIdChar, action);
    }

    if (counter == null) {
      return createNewScoreIdCounter(scoreIdChar, action);
    }

    Integer newCount = counter.getCount() + 1;
    counter.setCount(newCount);

    dbService.update("score_id_counters", counter.getId(), counter);

    log.debug("Generated new score id for name {}", name);
    return scoreIdChar + "%03d".formatted(newCount);
  }

  public void transferAllScoreIds() {
    log.debug("Starting transfer of all score ids");
    List<Score> scores = dbService.findAll("library", Score.class);

    if (scores == null || scores.isEmpty()) {
      return;
    }

    List<ScoreIdCounter> existingCounters =
        dbService.findAll("score_id_counters", ScoreIdCounter.class);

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

  private String createNewScoreIdCounter(String character, ErrorAction action) {
    Integer count = 1;
    initializeNewScoreIdCounter(character, count, action);
    return character + "%03d".formatted(count);
  }

  private void initializeNewScoreIdCounter(String character, Integer count, ErrorAction action) {
    if (character == null || character.isBlank()) {
      throw new BadRequestException(String.valueOf(ErrorDomain.LIBRARY.createCode(action, 400)));
    }

    // Note: using the character as the document id here is fine as there should only be
    // one document per character
    ScoreIdCounter counter =
        ScoreIdCounter.builder().id(character).letter(character).count(count).build();

    dbService.insert("score_id_counters", counter);
  }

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

  private OptionalInt findFirstValidLetter(String input) {
    return input.codePoints().filter(Character::isLetter).findFirst();
  }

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
