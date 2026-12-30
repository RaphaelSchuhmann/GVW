package com.gvw.gvwbackend.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.gvw.gvwbackend.exception.InvalidCredentialsException;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.AuthCacheState;
import com.gvw.gvwbackend.model.helper.Database;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Caches per-user authentication state (token version and active flag) to avoid a database lookup
 * on every authenticated request.
 *
 * <p>The authoritative values are stored on the user document in CouchDB. A local Caffeine cache
 * (15-minute access expiry, max 1000 entries) serves reads. Cached token versions are only ever
 * increased via {@link Math#max} merging, so concurrent updates cannot regress the version.
 */
@Slf4j
@Service
public class AuthenticationCacheService {
  private final DbService dbService;

  private final Cache<String, AuthCacheState> cache =
      Caffeine.newBuilder().expireAfterAccess(Duration.ofMinutes(15)).maximumSize(1_000).build();

  /**
   * Creates a new authentication cache service.
   *
   * @param dbService service used for user document lookups
   */
  public AuthenticationCacheService(DbService dbService) {
    this.dbService = dbService;
  }

  /**
   * Updates only the cached authentication state for a user without touching the database.
   *
   * <p>The token version is merged with {@link Math#max}, so a lower version never overwrites a
   * higher one, while the active flag is taken from the most recent update. Intended to be called
   * after the database values have already been changed.
   *
   * @param userId CouchDB document identifier of the user
   * @param newState authentication state to cache
   * @throws IllegalArgumentException if {@code userId} is null/blank or {@code newState} or its
   *     token version is null
   */
  public void updateCachedVersion(String userId, AuthCacheState newState) {
    if (userId == null || userId.isBlank() || newState == null || newState.tokenVersion() == null) {
      throw new IllegalArgumentException("UserId or newState cannot be null or blank");
    }

    cache
        .asMap()
        .merge(
            userId,
            newState,
            (existing, incoming) ->
                new AuthCacheState(
                    Math.max(existing.tokenVersion(), incoming.tokenVersion()),
                    incoming.isUserActive()));

    log.debug("Updated cached auth state for user {}", userId);
  }

  /**
   * Convenience overload that builds the cache state from a user entity.
   *
   * @param userId CouchDB document identifier of the user
   * @param user user entity whose token version and active flag should be cached
   */
  public void updateCachedVersion(String userId, User user) {
    updateCachedVersion(userId, new AuthCacheState(user.getTokenVersion(), user.getUserActive()));
  }

  /**
   * Returns the cached authentication state for a user, loading it from the database on cache miss.
   *
   * @param userId CouchDB document identifier of the user
   * @return the current token version and active flag
   * @throws InvalidCredentialsException if {@code userId} is null or blank
   */
  public AuthCacheState getAuthState(String userId) {
    if (userId == null || userId.isBlank()) {
      throw new InvalidCredentialsException("UserId cannot be null or blank");
    }

    return cache.get(userId, this::getAuthStateFromDb);
  }

  /**
   * Removes the cached authentication state for a user, forcing the next {@link #getAuthState} call
   * to reload it from the database. Intended for use when the user document is deleted.
   *
   * @param userId CouchDB document identifier of the user
   * @throws InvalidCredentialsException if {@code userId} is null or blank
   */
  public void removeEntry(String userId) {
    if (userId == null || userId.isBlank()) {
      throw new InvalidCredentialsException("UserId cannot be null or blank");
    }

    cache.invalidate(userId);
  }

  /**
   * Loads the authentication state directly from the user document in CouchDB.
   *
   * <p>A missing token version (legacy user documents) is normalized to 0.
   *
   * @param userId CouchDB document identifier of the user
   * @return the stored token version and active flag
   */
  private AuthCacheState getAuthStateFromDb(String userId) {
    User user = dbService.findById(Database.USERS, userId, User.class);
    return new AuthCacheState(
        user.getTokenVersion() == null ? 0 : user.getTokenVersion(), user.getUserActive());
  }
}
