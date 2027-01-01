package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.dto.request.AddMemberRequestDTO;
import com.gvw.gvwbackend.dto.request.AddUserRequestDTO;
import com.gvw.gvwbackend.dto.request.UpdateUserAdminRequestDTO;
import com.gvw.gvwbackend.dto.response.UserManagerResponseDTO;
import com.gvw.gvwbackend.dto.response.UserResponseDTO;
import com.gvw.gvwbackend.exception.*;
import com.gvw.gvwbackend.mapper.UserMapper;
import com.gvw.gvwbackend.model.Member;
import com.gvw.gvwbackend.model.MemberStatus;
import com.gvw.gvwbackend.model.Role;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.Database;
import com.gvw.gvwbackend.util.HashUtil;
import com.gvw.gvwbackend.util.TokenUtils;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

/**
 * Service responsible for managing application users.
 *
 * <p>Provides operations for retrieving, creating, updating, deleting, and resetting user accounts.
 * Handles user validation, password generation, persistence through {@link DbService}, email
 * notifications, and broadcasting real-time updates through {@link SseService}.
 */
@Slf4j
@Service
public class UserService {
  private final DbService dbService;
  private final MailService mailService;
  private final SseService sseService;
  private final UserMapper userMapper;
  private final HashUtil hashUtil;
  private final AuthenticationCacheService authenticationCacheService;

  /**
   * Creates a new user service instance.
   *
   * @param dbService service used for database operations
   * @param mailService service used for sending user-related emails
   * @param sseService service used for broadcasting user changes
   * @param userMapper mapper used for updating user entities from DTOs
   * @param hashUtil utility used for hashing password reset tokens
   * @param authenticationCacheService service used for keeping cached token versions in sync
   */
  public UserService(
      DbService dbService,
      MailService mailService,
      SseService sseService,
      UserMapper userMapper,
      HashUtil hashUtil,
      AuthenticationCacheService authenticationCacheService) {
    this.dbService = dbService;
    this.mailService = mailService;
    this.sseService = sseService;
    this.userMapper = userMapper;
    this.hashUtil = hashUtil;
    this.authenticationCacheService = authenticationCacheService;
  }

  /**
   * Retrieves a user by their authentication identifier.
   *
   * @param userId authentication identifier of the user
   * @return user information including role, contact details, and revision
   * @throws InvalidCredentialsException if the identifier is missing or invalid
   * @throws NotFoundException if no matching user exists
   */
  public UserResponseDTO getUser(String userId) {
    if (userId == null || userId.isEmpty()) {
      // This is invalid credentials aka invalid token so logout should be handled via 1004401 (Auth
      // Middleware error)
      log.error("getUser: Invalid credentials. Responding with unauthorized to trigger logout.");
      throw new InvalidCredentialsException(
          String.valueOf(ErrorDomain.AUTH.createCode(ErrorAction.AUTH, 401)));
    }

    User user = getUserById(userId, ErrorAction.READ_ONE);

    return new UserResponseDTO(
        user.getEmail(),
        user.getRole().getValue(),
        user.getName(),
        user.getAddress(),
        user.getPhone(),
        user.getRev());
  }

  /**
   * Retrieves all users with additional management information.
   *
   * <p>Checks whether linked member records still exist and marks users without valid member
   * references as orphaned.
   *
   * @return collection of users formatted for administration views
   */
  public List<UserManagerResponseDTO> getUsers() {
    List<User> users = dbService.findAll(Database.USERS, User.class);

    // Collect non-empty memberIds
    Set<String> memberIds =
        users.stream()
            .map(User::getMemberId)
            .filter(id -> id != null && !id.isBlank())
            .collect(Collectors.toSet());

    // One bulk lookup against members
    Set<String> existingMemberIds =
        memberIds.isEmpty()
            ? Set.of()
            : dbService
                .findByQuery(
                    Database.MEMBERS,
                    Map.of("selector", Map.of("_id", Map.of("$in", memberIds))),
                    Member.class)
                .stream()
                .map(Member::getId)
                .collect(Collectors.toSet());

    return users.stream()
        .map(
            m ->
                new UserManagerResponseDTO(
                    m.getId(),
                    m.getRev(),
                    m.getName(),
                    m.getEmail(),
                    m.getPhone(),
                    m.getAddress(),
                    m.getRole().getValue(),
                    m.getMemberId() == null
                        || m.getMemberId().isBlank()
                        || !existingMemberIds.contains(m.getMemberId())))
        .toList();
  }

  /**
   * Checks whether a user with the given identifier exists.
   *
   * @param id database identifier of the user
   * @throws BadRequestException if the identifier is empty
   * @throws NotFoundException if no user exists with the given identifier
   */
  public void checkUser(String id) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.USER.createCode(ErrorAction.CHECK, 400)));
    }

    getUserById(id, ErrorAction.CHECK);
  }

  /**
   * Creates a new user account that is not linked to a member.
   *
   * <p>The account is created as active and receives a password setup link via email.
   *
   * @param request data required to create the user
   * @throws ConflictException if another user already uses the requested email
   */
  public void addOrphanedUser(AddUserRequestDTO request) {
    log.debug("Adding new orphaned user");
    addUser(request, null, true);
  }

  /**
   * Creates a new user account linked to an existing member.
   *
   * <p>The member's name and status determine the user's display name and active state. Active
   * users receive a password setup link via email; inactive users are created without one.
   *
   * @param originalRequest member data used to derive the user account
   * @param memberId identifier of the member the user is linked to
   * @throws IllegalArgumentException if {@code memberId} is null or blank
   * @throws ConflictException if another user already uses the requested email
   */
  public void addLinkedUser(AddMemberRequestDTO originalRequest, String memberId) {
    if (memberId == null || memberId.isBlank()) {
      throw new IllegalArgumentException("memberId must not be blank");
    }
    log.debug("Adding new linked user");

    AddUserRequestDTO request =
        new AddUserRequestDTO(
            originalRequest.name() + " " + originalRequest.surname(),
            originalRequest.email().toLowerCase(Locale.ROOT),
            originalRequest.phone(),
            originalRequest.address(),
            originalRequest.role());

    boolean isActive = MemberStatus.fromString(originalRequest.status()) == MemberStatus.ACTIVE;
    addUser(request, memberId, isActive);
  }

  /**
   * Creates and persists a new user account.
   *
   * <p>Active users receive a password setup token (stored as a hash, valid for 20 minutes) and a
   * corresponding email with a link to set their password. A user refresh event is broadcast after
   * creation.
   *
   * @param request data required to create the user
   * @param memberId identifier of the linked member, or {@code null} for orphaned users
   * @param isActive whether the user account should be created active
   * @throws ConflictException if another user already uses the requested email
   */
  private void addUser(AddUserRequestDTO request, String memberId, boolean isActive) {
    List<User> usersWithRequestMail =
        dbService.findByQuery(
            Database.USERS, Map.of("selector", Map.of("email", request.email())), User.class);

    if (!usersWithRequestMail.isEmpty()) {
      throw new ConflictException(
          String.valueOf(ErrorDomain.USER.createCode(ErrorAction.CREATE, 409)));
    }

    User user = createUserFromRequest(request);

    if (memberId != null) {
      user.setMemberId(memberId);
    }

    user.setUserActive(isActive);

    String urlForActiveUser = "";

    if (isActive) {
      String token = TokenUtils.generateToken(32);
      String tokenHash = hashUtil.createHash(token);

      user.setPasswordResetToken(tokenHash);
      user.setPasswordResetExpiresAt(Instant.now().plus(20, ChronoUnit.MINUTES));

      urlForActiveUser =
          String.format(
              "https://office.weppersdorf.de/#/new-password?token=%s&newAccount=true", token);
    }

    dbService.insert(Database.USERS, user);

    if (isActive) {
      log.debug("Sending new user email");
      mailService.sendMail(
          user.getEmail(),
          "GVW-Office: Benutzer angelegt",
          "mail/newUser",
          Map.of("url", urlForActiveUser));
      log.debug("New user email sent successfully");
    }

    sseService.sendRefresh("USER");
  }

  /**
   * Resets a user's password using the user database identifier.
   *
   * <p>The user is looked up by their database identifier before a password reset link is sent to
   * the user's email address.
   *
   * @param id database identifier of the user
   * @return the new database revision of the updated user
   * @throws BadRequestException if the identifier is invalid
   * @throws NotFoundException if the user does not exist
   */
  public String resetPasswordUsingId(String id) {
    if (id == null || id.isEmpty()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.USER.createCode(ErrorAction.UPDATE, 400)));
    }

    log.info("Starting password reset using user id");

    User user = getUserById(id, ErrorAction.UPDATE);

    log.debug("User retrieved using user id");

    return resetPassword(user);
  }

  /**
   * Resets a user's password using the associated member identifier.
   *
   * <p>The user is looked up through the associated member before a password reset link is sent to
   * the user's email address.
   *
   * @param memberId identifier of the associated member
   * @return the new database revision of the updated user
   * @throws BadRequestException if the identifier is invalid
   * @throws NotFoundException if no user is associated with the member
   */
  public String resetPasswordUsingMemberId(String memberId) {
    if (memberId == null || memberId.isEmpty()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.USER.createCode(ErrorAction.UPDATE, 400)));
    }

    log.info("Starting password reset using member id");

    User user = getUserByMemberId(memberId, ErrorAction.UPDATE);

    log.debug("User retrieved using member id");

    return resetPassword(user);
  }

  /**
   * Sends a password reset link to the given user.
   *
   * <p>A reset token is generated, stored as a hash on the user with a 10 minute expiry, and a link
   * is emailed to the user. All previously issued JWTs are invalidated.
   *
   * @param user user who should receive the reset link
   * @return the new database revision of the updated user
   * @throws RuntimeException if the database update does not return a revision
   */
  private String resetPassword(User user) {
    String token = TokenUtils.generateToken(32);
    String tokenHash = hashUtil.createHash(token);

    user.setPasswordResetToken(tokenHash);
    user.setPasswordResetExpiresAt(Instant.now().plus(10, ChronoUnit.MINUTES));
    user.incrementTokenVersion();

    String rev = dbService.update(Database.USERS, user.getId(), user);
    authenticationCacheService.updateCachedVersion(user.getId(), user);

    String url =
        String.format(
            "https://office.weppersdorf.de/#/new-password?token=%s&newAccount=false", token);

    log.debug("Sending password reset email");
    mailService.sendMail(
        user.getEmail(),
        "GVW-Office: Passwort zurücksetzen",
        "mail/resetPassword",
        Map.of("url", url));
    log.info("Password reset link sent successfully");

    return rev;
  }

  /**
   * Updates an existing user's information.
   *
   * <p>Validates email uniqueness, updates the entity using the provided DTO, persists the changes,
   * and broadcasts a user refresh event.
   *
   * @param request updated user information
   * @return the new database revision of the updated user
   * @throws NotFoundException if the user does not exist
   * @throws ConflictException if the new email is already in use
   * @throws BadRequestException if the user cannot be updated
   */
  public String updateUser(UpdateUserAdminRequestDTO request) {
    request = request.withNormalizedEmail();

    User user = getUserById(request.id(), ErrorAction.UPDATE);

    if (!isOrphan(user.getMemberId())) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.USER.createCode(ErrorAction.UPDATE, 400)));
    }

    if (!user.getEmail().equalsIgnoreCase(request.email())) {
      List<User> conflicts =
          dbService.findByQuery(
              Database.USERS, Map.of("selector", Map.of("email", request.email())), User.class);
      if (conflicts.stream().anyMatch(u -> !u.getId().equals(user.getId()))) {
        throw new ConflictException(
            String.valueOf(ErrorDomain.USER.createCode(ErrorAction.UPDATE, 409)));
      }
    }

    boolean roleChanged = false;

    // Role change -> invalidate users tokens
    if (Role.fromString(request.role()) != user.getRole()) {
      user.incrementTokenVersion();
      roleChanged = true;
    }

    userMapper.updateUserFromDto(request, user);

    user.setRev(request.rev());

    String rev = dbService.update(Database.USERS, user.getId(), user);

    if (roleChanged) {
      authenticationCacheService.updateCachedVersion(user.getId(), user);
    }

    sseService.sendRefresh("USER");

    return rev;
  }

  /**
   * Deletes a user account.
   *
   * <p>A user can only be deleted if it is not linked to an existing member. After deletion, a user
   * refresh event is broadcast.
   *
   * @param id database identifier of the user
   * @throws BadRequestException if the identifier is invalid or the user is linked to an existing
   *     member
   * @throws NotFoundException if the user does not exist
   */
  public void deleteUser(String id) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.USER.createCode(ErrorAction.DELETE, 400)));
    }

    User user = getUserById(id, ErrorAction.DELETE);

    if (!isOrphan(user.getMemberId())) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.USER.createCode(ErrorAction.DELETE, 400)));
    }

    dbService.delete(Database.USERS, user.getId(), user.getRev());
    authenticationCacheService.removeEntry(user.getId());

    sseService.sendRefresh("USER");
  }

  /**
   * Resolves an authentication user identifier to an email address.
   *
   * <p>Returns an empty string when no matching user or email address exists.
   *
   * @param id authentication identifier
   * @return email address of the user or an empty string
   */
  public String resolveUserIdToEmail(String id) {
    if (id == null || id.isBlank()) {
      log.debug("Resolving user ID to email failed: no ID provided");
      return "";
    }

    User user;
    try {
      user = dbService.findById(Database.USERS, id, User.class);
    } catch (HttpClientErrorException.NotFound e) {
      user = null;
    }
    if (user == null) {
      log.debug("Resolving user ID to email failed: no matching user found");
      return "";
    }

    String email = user.getEmail();
    return email == null ? "" : email;
  }

  /**
   * Resolves an email address to its user account.
   *
   * @param email email address to look up
   * @param action action context used for generating error codes
   * @return the matching user entity
   * @throws IllegalArgumentException if the email is null or blank
   * @throws NotFoundException if no user exists with the given email
   */
  public User resolveEmailToUser(String email, ErrorAction action) {
    if (email == null || email.isBlank()) {
      log.debug("Resolving email to user failed: no email provided");
      throw new IllegalArgumentException("No email provided");
    }

    Map<String, Object> query = Map.of("selector", Map.of("email", email), "limit", 1);
    List<User> users = dbService.findByQuery(Database.USERS, query, User.class);
    if (users == null || users.isEmpty()) {
      throw new NotFoundException(String.valueOf(ErrorDomain.USER.createCode(action, 404)));
    }

    return users.getFirst();
  }

  /**
   * Retrieves a user by their linked member identifier.
   *
   * @param memberId linked member identifier
   * @param action action used for generating error codes
   * @return matching user
   */
  private User getUserByMemberId(String memberId, ErrorAction action) {
    Map<String, Object> query = Map.of("selector", Map.of("memberId", memberId), "limit", 1);
    List<User> users = dbService.findByQuery(Database.USERS, query, User.class);

    if (users == null || users.isEmpty())
      throw new NotFoundException(String.valueOf(ErrorDomain.USER.createCode(action, 404)));

    return users.getFirst();
  }

  /**
   * Retrieves a user by their CouchDB document identifier.
   *
   * <p>The identifier is the {@code _id} of the user document, which is also the subject stored in
   * issued JWT tokens.
   *
   * <p>Loads the user directly from the database using its document ID and throws an exception when
   * no matching user exists.
   *
   * @param id CouchDB document identifier of the user
   * @param action action context used for generating the error code
   * @return the matching user entity
   * @throws NotFoundException if no user with the given identifier exists
   */
  public User getUserById(String id, ErrorAction action) {
    log.debug("Looking up user by database ID: {}", id);
    User user;
    try {
      user = dbService.findById(Database.USERS, id, User.class);
    } catch (HttpClientErrorException.NotFound e) {
      user = null;
    }
    log.debug("User lookup returned: {}", user != null ? "user found" : "null");

    if (user == null) {
      throw new NotFoundException(String.valueOf(ErrorDomain.USER.createCode(action, 404)));
    }

    return user;
  }

  /**
   * Checks whether a member reference is orphaned.
   *
   * <p>A user is considered orphaned when no valid member record exists.
   *
   * @param memberId referenced member identifier
   * @return {@code true} if no matching member exists
   */
  private boolean isOrphan(String memberId) {
    if (memberId == null || memberId.isBlank()) return true;

    Map<String, Object> query = Map.of("selector", Map.of("_id", memberId));
    List<Member> members = dbService.findByQuery(Database.MEMBERS, query, Member.class);

    return members == null || members.isEmpty();
  }

  /**
   * Creates a new user entity from an administration request.
   *
   * <p>Copies the email, name, phone, address, and role from the request. Account state such as the
   * password and active flag is initialized by the caller.
   *
   * @param request user creation request
   * @return initialized user entity
   */
  private User createUserFromRequest(AddUserRequestDTO request) {
    User user = new User();
    user.setEmail(request.email());
    user.setName(request.name());
    user.setPhone(request.phone());
    user.setAddress(request.address());
    user.setRole(Role.fromString(request.role()));

    return user;
  }
}
