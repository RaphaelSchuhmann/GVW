package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.dto.request.ChangePasswordRequestDTO;
import com.gvw.gvwbackend.dto.request.LoginRequestDTO;
import com.gvw.gvwbackend.dto.request.TriggerPasswordResetRequestDTO;
import com.gvw.gvwbackend.dto.response.LoginResponseDTO;
import com.gvw.gvwbackend.exception.*;
import com.gvw.gvwbackend.model.AuthState;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.Database;
import com.gvw.gvwbackend.util.HashUtil;
import com.gvw.gvwbackend.util.TokenUtils;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

/**
 * Handles authentication-related operations.
 *
 * <p>This service is responsible for:
 *
 * <ul>
 *   <li>User login and JWT generation
 *   <li>Failed login attempt tracking and temporary account locking
 *   <li>Password changes
 *   <li>Automatic login validation for existing sessions
 *   <li>Generation of temporary passwords for recovery flows
 * </ul>
 *
 * <p>User data is stored in CouchDB through {@link DbService}.
 */
@Slf4j
@Service
public class AuthService {
  private final DbService dbService;
  private final PasswordEncoder passwordEncoder;
  private final JwtService jwtService;
  private final AuthenticationCacheService authenticationCacheService;
  private final UserService userService;
  private final HashUtil hashUtil;
  private final MailService mailService;
  private static final int MAX_PASSWORD_RESET_ATTEMPTS = 3;
  private static final Duration PASSWORD_RESET_WINDOW = Duration.ofDays(1);

  public AuthService(
      DbService dbService,
      PasswordEncoder passwordEncoder,
      JwtService jwtService,
      AuthenticationCacheService authenticationCacheService,
      UserService userService,
      HashUtil hashUtil,
      MailService mailService) {
    this.dbService = dbService;
    this.passwordEncoder = passwordEncoder;
    this.jwtService = jwtService;
    this.authenticationCacheService = authenticationCacheService;
    this.userService = userService;
    this.hashUtil = hashUtil;
    this.mailService = mailService;
  }

  /**
   * Authenticates a user and creates a JWT token.
   *
   * <p>The login flow:
   *
   * <ol>
   *   <li>Loads the user by email.
   *   <li>Checks whether the account is currently locked.
   *   <li>Validates the supplied password.
   *   <li>Tracks failed login attempts and locks the account after repeated failures.
   *   <li>Resets failed attempts after a successful login.
   *   <li>Creates a JWT containing the user's ID and role.
   * </ol>
   *
   * <p>Failed login attempts are stored persistently so that restarting the backend does not reset
   * the protection mechanism.
   *
   * @param requestDTO login credentials
   * @return JWT token and additional login state information
   * @throws InvalidCredentialsException if credentials are invalid
   * @throws TooManyRequestsException if the account is temporarily locked
   */
  public LoginResponseDTO login(LoginRequestDTO requestDTO) {
    Map<String, Object> query =
        Map.of(
            "selector",
            Map.of("email", requestDTO.email().toLowerCase(Locale.ROOT), "userActive", true),
            "limit",
            1);
    List<User> users = dbService.findByQuery(Database.USERS, query, User.class);

    if (users.isEmpty()) {
      throw new InvalidCredentialsException(
          String.valueOf(ErrorDomain.AUTH.createCode(ErrorAction.AUTH, 401)));
    }

    User user = users.getFirst();
    Instant now = Instant.now();

    AuthState userAuthState = getAuthStateForUserId(user.getId());

    if (userAuthState != null
        && userAuthState.getLockUntil() != null
        && now.isBefore(userAuthState.getLockUntil())) {
      throw new TooManyRequestsException(
          String.valueOf(ErrorDomain.AUTH.createCode(ErrorAction.AUTH, 429)),
          userAuthState.getLockUntil().toEpochMilli());
    }

    if (userAuthState == null) {
      userAuthState = createNewAuthStateForUserId(user.getId());
    }

    // Users who have not set a password yet (e.g. new accounts) cannot log in
    if (user.getPassword() == null || user.getPassword().isBlank()) {
      throw new InvalidCredentialsException(
          String.valueOf(ErrorDomain.AUTH.createCode(ErrorAction.AUTH, 401)));
    }

    if (!passwordEncoder.matches(requestDTO.password(), user.getPassword())) {
      int failedAttempts = Optional.ofNullable(userAuthState.getFailedLoginAttempts()).orElse(0);

      // Rate limit user
      if (failedAttempts >= 3) {
        userAuthState.setLockUntil(Instant.now().plus(Duration.ofMinutes(15)));
        dbService.update(Database.AUTH_STATE, userAuthState.getId(), userAuthState);

        log.warn("User got locked out");

        throw new TooManyRequestsException(
            String.valueOf(ErrorDomain.AUTH.createCode(ErrorAction.AUTH, 429)),
            userAuthState.getLockUntil().toEpochMilli());
      }

      userAuthState.setFailedLoginAttempts(failedAttempts + 1);
      dbService.update(Database.AUTH_STATE, userAuthState.getId(), userAuthState);

      throw new InvalidCredentialsException(
          String.valueOf(ErrorDomain.AUTH.createCode(ErrorAction.AUTH, 401)));
    }

    // Valid login data reset lock until and failed login attempts
    userAuthState.setFailedLoginAttempts(0);
    userAuthState.setLockUntil(null);
    dbService.update(Database.AUTH_STATE, userAuthState.getId(), userAuthState);

    String token =
        jwtService.generateToken(
            user.getId(), user.getTokenVersion(), Map.of("role", user.getRole().getValue()));

    return new LoginResponseDTO(token, userAuthState.getLockUntil());
  }

  /**
   * Retrieves user information required for automatic login.
   *
   * <p>This does not authenticate a user or create a token. It only validates that the user still
   * exists and is active, and returns the email address required by the frontend.
   *
   * @param id internal user identifier
   * @return email address of the user
   * @throws InvalidCredentialsException if the identifier is invalid, the user does not exist, or
   *     the account is inactive
   */
  public String autoLogin(String id) {
    if (id == null || id.isBlank()) {
      throw new InvalidCredentialsException(
          String.valueOf(ErrorDomain.AUTH.createCode(ErrorAction.AUTO_AUTH, 401)));
    }

    User user;
    try {
      user = dbService.findById(Database.USERS, id, User.class);
    } catch (HttpClientErrorException.NotFound e) {
      user = null;
    }
    if (user == null || !Boolean.TRUE.equals(user.getUserActive())) {
      throw new InvalidCredentialsException(
          String.valueOf(ErrorDomain.AUTH.createCode(ErrorAction.AUTO_AUTH, 401)));
    }

    return user.getEmail();
  }

  /**
   * Logs out a user by invalidating all previously issued JWTs.
   *
   * <p>Increments the user's token version in CouchDB and updates the cached version so that any
   * token issued before this call is rejected on its next use.
   *
   * @param userId CouchDB document identifier of the user
   * @throws BadRequestException if {@code userId} is null or blank
   */
  public void logout(String userId) {
    if (userId == null || userId.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.AUTH.createCode(ErrorAction.UTILITY, 400)));
    }

    User user = dbService.findById(Database.USERS, userId, User.class);

    user.incrementTokenVersion();

    dbService.update(Database.USERS, user.getId(), user);
    authenticationCacheService.updateCachedVersion(user.getId(), user);
  }

  /**
   * Triggers a password reset for the user with the given email address.
   *
   * <p>Generates a random reset token, stores only its hash on the user with a 10-minute expiry,
   * and emails a link that allows setting a new password. The method always returns the same
   * response whether the account exists, is active, or is rate limited; whether an email is
   * actually sent is an internal decision that is never exposed to the caller.
   *
   * <p>Reset requests are rate limited to {@value #MAX_PASSWORD_RESET_ATTEMPTS} per {@value
   * #PASSWORD_RESET_WINDOW} window, tracked in the user's {@link AuthState}.
   *
   * @param request contains the email address to reset the password for
   */
  public void triggerPasswordReset(TriggerPasswordResetRequestDTO request) {
    User user;
    try {
      user =
          userService.resolveEmailToUser(
              request.email().toLowerCase(Locale.ROOT), ErrorAction.AUTH);
    } catch (Exception ex) {
      // Respond identically whether or not the account exists
      log.debug("Password reset requested for unknown email");
      return;
    }

    if (!Boolean.TRUE.equals(user.getUserActive())) {
      log.debug("Password reset requested for inactive user {}", user.getId());
      return;
    }

    AuthState userAuthState = getAuthStateForUserId(user.getId());

    if (userAuthState == null) {
      userAuthState = createNewAuthStateForUserId(user.getId());
    }

    Instant now = Instant.now();
    Instant windowStart = userAuthState.getPasswordResetWindowStart();

    // Window missing or expired -> start a fresh window
    if (windowStart == null || !now.isBefore(windowStart.plus(PASSWORD_RESET_WINDOW))) {
      windowStart = now;
      userAuthState.setPasswordResetWindowStart(now);
      userAuthState.setPasswordResetAttempts(0);
    }

    int attempts = Optional.ofNullable(userAuthState.getPasswordResetAttempts()).orElse(0);
    if (attempts >= MAX_PASSWORD_RESET_ATTEMPTS) {
      // Silently skip sending so the response does not reveal the account exists
      log.debug("Password reset rate limit reached for user {}", user.getId());
      return;
    }

    userAuthState.setPasswordResetAttempts(attempts + 1);
    dbService.update(Database.AUTH_STATE, userAuthState.getId(), userAuthState);

    String token = TokenUtils.generateToken(32);
    String tokenHash = hashUtil.createHash(token);

    user.setPasswordResetToken(tokenHash);
    user.setPasswordResetExpiresAt(Instant.now().plus(10, ChronoUnit.MINUTES));

    dbService.update(Database.USERS, user.getId(), user);

    String url =
        String.format(
            "https://office.weppersdorf.de/#/new-password?token=%s&newAccount=false", token);

    log.debug("Sending password reset email");

    mailService.sendMail(
        user.getEmail(),
        "GVW-Office: Passwort zurücksetzen",
        "mail/resetPassword",
        Map.of("url", url));

    log.debug("Password reset email sent successfully");
  }

  /**
   * Sets a new password using a password reset token.
   *
   * <p>The token is looked up by its hash, must be unexpired, and the account must be active. On
   * success the reset token is cleared, the new password is encoded and stored, all previously
   * issued JWTs are invalidated via the token version, and the user's auth state (failed login
   * attempts, lock, and reset counters) is reset.
   *
   * @param request contains the reset token and the new password
   * @throws BadRequestException if the password is missing or shorter than 8 characters
   * @throws NotFoundException if no user matches the reset token
   * @throws ExpiredException if the token is expired, has no expiry, or the account is inactive
   */
  public void changePassword(ChangePasswordRequestDTO request) {
    String password = request.password();
    if (password == null || password.isBlank() || password.length() < 8) {
      throw new BadRequestException(
          String.valueOf(
              ErrorDomain.AUTH.createCode(ErrorAction.UPDATE, 400, ErrorResource.PASSWORD)));
    }

    String tokenHash = hashUtil.createHash(request.resetToken());

    Map<String, Object> query =
        Map.of("selector", Map.of("passwordResetToken", tokenHash), "limit", 1);
    List<User> users = dbService.findByQuery(Database.USERS, query, User.class);

    if (users == null || users.isEmpty()) {
      // Use user domain here for accurate frontend error
      throw new NotFoundException(
          String.valueOf(ErrorDomain.USER.createCode(ErrorAction.UPDATE, 404)));
    }

    User user = users.getFirst();

    Instant now = Instant.now();
    Instant expiresAt = user.getPasswordResetExpiresAt();
    if (expiresAt == null
        || !now.isBefore(expiresAt)
        || !Boolean.TRUE.equals(user.getUserActive())) {
      throw new ExpiredException(
          String.valueOf(ErrorDomain.AUTH.createCode(ErrorAction.UPDATE, 410)));
    }

    user.setPasswordResetExpiresAt(null);
    user.setPasswordResetToken(null);
    user.setPassword(passwordEncoder.encode(password));
    user.incrementTokenVersion();

    // Reset auth state before consuming the token so a failure here leaves the
    // reset token valid and the operation retryable
    AuthState userAuthState = getAuthStateForUserId(user.getId());
    if (userAuthState != null) {
      userAuthState.setFailedLoginAttempts(0);
      userAuthState.setLockUntil(null);
      userAuthState.setPasswordResetAttempts(0);
      userAuthState.setPasswordResetWindowStart(null);
      dbService.update(Database.AUTH_STATE, userAuthState.getId(), userAuthState);
    }

    dbService.update(Database.USERS, user.getId(), user);
    authenticationCacheService.updateCachedVersion(user.getId(), user);
  }

  /**
   * Creates and persists a new {@link AuthState} document for the given user.
   *
   * @param userId identifier of the user the auth state belongs to
   * @return the newly created auth state
   * @throws RuntimeException if the created state cannot be retrieved afterwards
   */
  private AuthState createNewAuthStateForUserId(String userId) {
    AuthState newAuthState = AuthState.builder().id(userId).userId(userId).build();
    dbService.insert(Database.AUTH_STATE, newAuthState);

    AuthState created = getAuthStateForUserId(userId);

    if (created == null) {
      log.error("Unable to create new auth state for user {}", userId);
      throw new RuntimeException("Error while creating new auth state");
    }

    return created;
  }

  /**
   * Loads the {@link AuthState} document for the given user.
   *
   * @param userId identifier of the user
   * @return the auth state, or {@code null} if none exists yet
   */
  private AuthState getAuthStateForUserId(String userId) {
    try {
      return dbService.findById(Database.AUTH_STATE, userId, AuthState.class);
    } catch (HttpClientErrorException.NotFound e) {
      return null;
    }
  }
}
