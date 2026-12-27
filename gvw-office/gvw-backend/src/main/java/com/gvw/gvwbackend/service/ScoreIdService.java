package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.exception.ErrorDomain;
import com.gvw.gvwbackend.model.ScoreIdCounter;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.OptionalInt;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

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

    ScoreIdCounter counter = dbService.findById("scoreId", scoreIdChar, ScoreIdCounter.class);

    if (counter == null) {
      Integer count = 1;
      initializeNewScoreIdCounter(scoreIdChar, count, action);
      return scoreIdChar + "%03d".formatted(count);
    }

    Integer newCount = counter.getCount() + 1;
    counter.setCount(newCount);

    dbService.update("scoreId", counter.getId(), counter);

    log.debug("Generated new score id for name {}", name);
    return scoreIdChar + "%03d".formatted(newCount);
  }

  public void transferAllScoreIds() {
    // TODO: Query all library documents and generate new score id counters based on existing score ids.
    //       Use the highest count value as the current count number.
  }

  private void initializeNewScoreIdCounter(String character, Integer count, ErrorAction action) {
    if (character == null || character.isBlank()) {
      throw new BadRequestException(String.valueOf(ErrorDomain.LIBRARY.createCode(action, 400)));
    }

    // Note: using the character as the document id here is fine as there should only be
    // one document per character
    ScoreIdCounter counter =
        ScoreIdCounter.builder().id(character).letter(character).count(count).build();

    dbService.insert("scoreId", counter);
  }

  private String getScoreIdCharacterFromName(String name, ErrorAction action) {
    if (name == null || name.isBlank()) {
      throw new BadRequestException(String.valueOf(ErrorDomain.LIBRARY.createCode(action, 400)));
    }

    OptionalInt first = findFirstValidLetter(name, action);
    if (first.isPresent()) {
      return new String(Character.toChars(first.getAsInt()));
    }

    log.debug("No valid character found in score name {}", name);
    throw new BadRequestException(String.valueOf(ErrorDomain.LIBRARY.createCode(action, 400)));
  }

  private OptionalInt findFirstValidLetter(String input, ErrorAction action) {
    return input.codePoints().filter(Character::isLetter).findFirst();
  }
}
