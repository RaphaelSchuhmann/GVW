package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.dto.request.LoginRequestDTO;
import com.gvw.gvwbackend.dto.request.TriggerPasswordResetRequestDTO;
import com.gvw.gvwbackend.dto.response.LoginResponseDTO;
import com.gvw.gvwbackend.exception.*;
import com.gvw.gvwbackend.model.AuthState;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.Database;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.gvw.gvwbackend.util.HashUtil;
import com.gvw.gvwbackend.util.TokenUtils;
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
  private static final SecureRandom random = new SecureRandom();
  private static final List<String> words = loadWords();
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
   * exists and returns account state information required by the frontend.
   *
   * @param id internal user identifier
   * @return user information required for automatic login handling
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

  public void triggerPasswordReset(TriggerPasswordResetRequestDTO request) {
    User user = userService.resolveEmailToUser(request.email(), ErrorAction.AUTH);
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
      Instant retryAfter = windowStart.plus(PASSWORD_RESET_WINDOW);
      dbService.update(Database.AUTH_STATE, userAuthState.getId(), userAuthState);
      throw new TooManyRequestsException(
          String.valueOf(
              ErrorDomain.AUTH.createCode(ErrorAction.AUTH, 429, ErrorResource.PASSWORD_RESET)),
          retryAfter.toEpochMilli());
    }

    userAuthState.setPasswordResetAttempts(attempts + 1);
    dbService.update(Database.AUTH_STATE, userAuthState.getId(), userAuthState);

    String token = TokenUtils.generateToken(32);
    String tokenHash = hashUtil.createHash(token);

    user.setPasswordResetToken(tokenHash);
    user.setPasswordResetExpiresAt(Instant.now().plus(10, ChronoUnit.MINUTES));

    dbService.update(Database.USERS, user.getId(), user);

    // TODO: Replace url with live system url
    String url = String.format("http://localhost:5173/#/new-password?token=%s&newAccount=false", token);

    log.debug("Sending password reset email");

    mailService.sendMail(
            user.getEmail(),
            "GVW-Office: Passwort zurücksetzen",
            "mail/resetPassword",
            Map.of("url", url));

    log.debug("Password reset email sent successfully");
  }

  /**
   * Generates a temporary human-readable password.
   *
   * <p>The generated password consists of randomly selected words combined with random digits.
   * Words are capitalized and all generated parts are shuffled before being combined.
   *
   * <p>This method uses {@link java.security.SecureRandom} to avoid predictable password
   * generation.
   *
   * @param wordCount number of random words to include
   * @param numberCount number of random digits to include
   * @return generated temporary password
   */
  public static String generatePassword(int wordCount, int numberCount) {
    if (wordCount > words.size() || numberCount > 10)
      throw new IndexOutOfBoundsException("Invalid word or number count");

    List<String> shuffledWords = new ArrayList<>(words);
    Collections.shuffle(shuffledWords, random);

    List<String> combined = new ArrayList<>();

    for (int i = 0; i < wordCount; i++) {
      String word = shuffledWords.get(i);
      String capitalizedWord = word.substring(0, 1).toUpperCase() + word.substring(1);
      combined.add(capitalizedWord);
    }

    List<String> digits =
        IntStream.range(0, 10)
            .mapToObj(String::valueOf)
            .collect(Collectors.toCollection(ArrayList::new));

    Collections.shuffle(digits, random);

    for (int i = 0; i < numberCount; i++) {
      combined.add(digits.get(i));
    }

    Collections.shuffle(combined, random);

    StringBuilder result = new StringBuilder();
    for (String s : combined) {
      result.append(s);
    }

    return result.toString();
  }

  private static List<String> loadWords() {
    try (InputStream input =
        AuthService.class.getClassLoader().getResourceAsStream("tempPassword-words.txt")) {

      if (input == null) {
        throw new IllegalStateException("tempPassword-words.txt could not be found");
      }

      try (BufferedReader reader =
          new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {

        return reader.lines().map(String::trim).filter(line -> !line.isEmpty()).toList();
      }

    } catch (IOException e) {
      throw new IllegalStateException("Failed to load password word list", e);
    }
  }

  private AuthState createNewAuthStateForUserId(String userId) {
    AuthState newAuthState =
        AuthState.builder().id(userId).userId(userId).build();
    dbService.insert(Database.AUTH_STATE, newAuthState);

    AuthState created = getAuthStateForUserId(userId);

    if (created == null) {
      log.error("Unable to create new auth state for user {}", userId);
      throw new RuntimeException("Error while creating new auth state");
    }

    return created;
  }

  private AuthState getAuthStateForUserId(String userId) {
    try {
      return dbService.findById(Database.AUTH_STATE, userId, AuthState.class);
    } catch (HttpClientErrorException.NotFound e) {
      return null;
    }
  }
}
