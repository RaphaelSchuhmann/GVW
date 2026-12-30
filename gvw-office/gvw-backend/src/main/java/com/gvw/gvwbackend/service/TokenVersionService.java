package com.gvw.gvwbackend.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.gvw.gvwbackend.exception.InvalidCredentialsException;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.Database;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Manages per-user token versions used to invalidate previously issued JWTs.
 *
 * <p>The authoritative value is stored on the user document in CouchDB. A local Caffeine cache
 * (15-minute access expiry, max 1000 entries) avoids a database lookup on every authenticated
 * request. Cached values are only ever increased via {@link Math#max} merging, so concurrent
 * updates cannot regress the version.
 */
@Slf4j
@Service
public class TokenVersionService {
  private final DbService dbService;

  private final Cache<String, Integer> cache =
      Caffeine.newBuilder().expireAfterAccess(Duration.ofMinutes(15)).maximumSize(1_000).build();

  /**
   * Creates a new token version service.
   *
   * @param dbService service used for user document lookups
   */
  public TokenVersionService(DbService dbService) {
    this.dbService = dbService;
  }

  /**
   * Updates only the cached token version for a user without touching the database.
   *
   * <p>The cached value is merged with {@link Math#max}, so a lower version never overwrites a
   * higher one. Intended to be called after the database value has already been bumped.
   *
   * @param userId CouchDB document identifier of the user
   * @param newVersion token version to cache
   * @throws IllegalArgumentException if {@code userId} is null/blank or {@code newVersion} is null
   */
  public void updateCachedVersion(String userId, Integer newVersion) {
    if (userId == null || userId.isBlank() || newVersion == null) {
      throw new IllegalArgumentException("UserId or newVersion cannot be null or blank");
    }

    cache.asMap().merge(userId, newVersion, Math::max);

    log.debug("Updated cached token version for user {}", userId);
  }

  /**
   * Returns the current token version for a user, loading it from the database on cache miss.
   *
   * @param userId CouchDB document identifier of the user
   * @return the current token version
   * @throws InvalidCredentialsException if {@code userId} is null or blank
   */
  public Integer getCurrentVersion(String userId) {
    if (userId == null || userId.isBlank()) {
      throw new InvalidCredentialsException("UserId cannot be null or blank");
    }

    return cache.get(userId, this::getCurrentVersionFromDb);
  }

  /**
   * Loads the token version directly from the user document in CouchDB.
   *
   * @param userId CouchDB document identifier of the user
   * @return the stored token version
   */
  private Integer getCurrentVersionFromDb(String userId) {
    User user = dbService.findById(Database.USERS, userId, User.class);
    return user.getTokenVersion();
  }
}
