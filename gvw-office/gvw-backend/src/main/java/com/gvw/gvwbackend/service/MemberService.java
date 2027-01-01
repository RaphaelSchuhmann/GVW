package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.dto.request.AddMemberRequestDTO;
import com.gvw.gvwbackend.dto.request.UpdateMemberRequestDTO;
import com.gvw.gvwbackend.dto.response.MemberDateResponseDTO;
import com.gvw.gvwbackend.dto.response.MemberResponseDTO;
import com.gvw.gvwbackend.exception.*;
import com.gvw.gvwbackend.mapper.MemberMapper;
import com.gvw.gvwbackend.model.Member;
import com.gvw.gvwbackend.model.MemberStatus;
import com.gvw.gvwbackend.model.Role;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.Database;
import com.gvw.gvwbackend.model.helper.MemberDateType;
import com.gvw.gvwbackend.util.PDFGenerator;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Service responsible for managing members and their linked user accounts.
 *
 * <p>Provides functionality for retrieving, creating, updating, and deleting members. Member
 * operations may also create or update associated user accounts to keep member and authentication
 * data synchronized.
 *
 * <p>Uses {@link DbService} for persistence, {@link MemberMapper} for DTO mapping, {@link
 * UserService} for linked account operations such as password resets, and {@link SseService} for
 * broadcasting real-time updates.
 */
@Slf4j
@Service
public class MemberService {
  private final DbService dbService;
  private final MemberMapper memberMapper;
  private final SseService sseService;
  private final UserService userService;
  private final PDFGenerator pdfGenerator;
  private final TemplateEngine templateEngine;
  private final AuthenticationCacheService authenticationCacheService;

  private static final DateTimeFormatter germanDateFormatter =
      DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneOffset.UTC);

  private static final Set<Integer> ACTIVE_BIRTHDAY_ANNIVERSARIES = Set.of(50, 60, 65);
  private static final Set<Integer> PASSIVE_BIRTHDAY_ANNIVERSARIES = Set.of();
  private static final Set<Integer> ACTIVE_HONOR_ANNIVERSARIES = Set.of(10, 25, 40, 50, 60);
  private static final Set<Integer> PASSIVE_HONOR_ANNIVERSARIES = Set.of(25, 40, 50, 60);
  private static final Set<Integer> WEDDING_ANNIVERSARIES = Set.of(25, 50, 60);
  private static final int BIRTHDAY_ANNIVERSARIES_FROM = 70;
  private static final int BIRTHDAY_ANNIVERSARIES_INTERVAL = 10;

  private static final Map<String, String> ROLE_MAP_I2D =
      Map.of(
          "admin", "Admin",
          "secretary", "Schriftführer",
          "board_member", "Vorstand",
          "member", "Mitglied",
          "conductor", "Chorleitung",
          "librarian", "Notenwart");

  private static final Map<String, String> STATUS_MAP_I2D =
      Map.of("active", "Aktiv", "inactive", "Passiv");

  /**
   * Creates a new member service instance.
   *
   * @param dbService service used for database operations
   * @param memberMapper mapper used for updating member and user entities
   * @param sseService service used for broadcasting member changes
   * @param userService service used for linked user account operations
   * @param pdfGenerator generator used for PDF exports
   * @param templateEngine template engine used for PDF HTML rendering
   * @param authenticationCacheService service used for keeping cached token versions in sync
   */
  public MemberService(
      DbService dbService,
      MemberMapper memberMapper,
      SseService sseService,
      UserService userService,
      PDFGenerator pdfGenerator,
      TemplateEngine templateEngine,
      AuthenticationCacheService authenticationCacheService) {
    this.dbService = dbService;
    this.memberMapper = memberMapper;
    this.sseService = sseService;
    this.userService = userService;
    this.pdfGenerator = pdfGenerator;
    this.templateEngine = templateEngine;
    this.authenticationCacheService = authenticationCacheService;
  }

  /**
   * Retrieves all members.
   *
   * <p>Loads members from storage and converts them into response DTOs for administration and
   * display purposes.
   *
   * @return list of all members
   */
  public List<MemberResponseDTO> getMembers() {
    List<Member> members = dbService.findAll(Database.MEMBERS, Member.class);

    if (members.isEmpty()) {
      return List.of();
    }

    return members.stream()
        .map(
            m ->
                new MemberResponseDTO(
                    m.getId(),
                    m.getRev(),
                    m.getName(),
                    m.getSurname(),
                    m.getEmail(),
                    m.getPhone(),
                    m.getAddress(),
                    m.getVoice(),
                    m.getStatus().getValue(),
                    m.getRole().getValue(),
                    m.getBirthdate(),
                    m.getJoined(),
                    m.getIsMarried(),
                    m.getMarriedSince()))
        .toList();
  }

  /**
   * Checks whether a member exists.
   *
   * @param id identifier of the member
   * @throws BadRequestException if the identifier is empty
   * @throws NotFoundException if no member exists with the given identifier
   */
  public void checkMember(String id) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.CHECK, 400)));
    }

    Member member = dbService.findById(Database.MEMBERS, id, Member.class);
    if (member == null) {
      throw new NotFoundException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.CHECK, 404)));
    }
  }

  /**
   * Creates a new member and the associated user account.
   *
   * <p>Creates the member record and a linked user account via {@link UserService}. Active users
   * receive a password setup link via email. If user creation fails after the member has been
   * created, the created member and user are removed to prevent orphaned records.
   *
   * @param request member creation data
   * @throws ConflictException if a user with the provided email already exists
   * @throws NotFoundException if the created member cannot be retrieved
   */
  public void addMember(AddMemberRequestDTO request) {
    String email = request.email().toLowerCase(Locale.ROOT);

    if (emailExists(email)) {
      throw new ConflictException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.CREATE, 409)));
    }

    if (request.isMarried()
        && (request.marriedSince() == null || request.marriedSince().isBlank())) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.CREATE, 400)));
    }

    Member member = createMemberFromRequest(request);
    Member savedMember = null;

    try {
      dbService.insert(Database.MEMBERS, member);

      Map<String, Object> query = Map.of("selector", Map.of("email", email), "limit", 1);
      List<Member> members = dbService.findByQuery(Database.MEMBERS, query, Member.class);

      if (members.isEmpty()) {
        throw new NotFoundException(
            String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.CREATE, 404)));
      }

      log.debug("Member retrieved successfully after creation");

      savedMember = members.getFirst();
      userService.addLinkedUser(request, savedMember.getId());

      sseService.sendRefresh("MEMBERS");
    } catch (Exception e) {
      log.error("Failed to create member and linked user. Starting rollback", e);

      // Rollback
      try {
        Map<String, Object> rollbackQuery = Map.of("selector", Map.of("email", email), "limit", 1);
        List<Member> toDeleteList =
            dbService.findByQuery(Database.MEMBERS, rollbackQuery, Member.class);

        if (!toDeleteList.isEmpty()) {
          Member orphan = toDeleteList.getFirst();

          dbService.delete(Database.MEMBERS, orphan.getId(), orphan.getRev());
          log.debug("Rollback: Successfully deleted orphan member {}", orphan.getId());
        }

        // Also delete the created user if it exists
        if (savedMember != null) {
          Map<String, Object> userQuery =
              Map.of("selector", Map.of("memberId", savedMember.getId()), "limit", 1);
          List<User> orphanUsers = dbService.findByQuery(Database.USERS, userQuery, User.class);

          if (!orphanUsers.isEmpty()) {
            User orphanUser = orphanUsers.getFirst();
            dbService.delete(Database.USERS, orphanUser.getId(), orphanUser.getRev());
            log.debug("Rollback: Successfully deleted orphan user {}", orphanUser.getId());
          }
        }
      } catch (Exception rollbackException) {
        log.error(
            "CRITICAL: Manual intervention required. Could not delete orphan member/user for email: {}",
            request.email(),
            rollbackException);
      }

      throw new RuntimeException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.CREATE, 500)), e);
    }
  }

  /**
   * Deletes a member and its linked user account.
   *
   * <p>Removes both the member record and the associated authentication user record, then
   * broadcasts a member refresh event.
   *
   * @param id identifier of the member
   * @throws BadRequestException if the identifier is invalid
   * @throws NotFoundException if the member or linked user does not exist
   */
  public void deleteMember(String id) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.DELETE, 400)));
    }

    Member member = getMemberById(id, ErrorAction.DELETE);
    User user = getUserByMemberId(id, ErrorAction.DELETE);

    dbService.delete(Database.MEMBERS, member.getId(), member.getRev());

    try {
      dbService.delete(Database.USERS, user.getId(), user.getRev());
      authenticationCacheService.removeEntry(user.getId());
    } catch (Exception e) {
      log.warn("User with doc id {} could not be deleted and is now orphaned!", user.getId());
      throw e;
    }

    sseService.sendRefresh("MEMBERS");
  }

  /**
   * Updates member information and the associated user account.
   *
   * <p>Updates both records to keep member data and authentication data synchronized. The member
   * status is mirrored onto the user's {@code userActive} flag, so inactive members cannot log in.
   * A role change invalidates all previously issued JWTs of the user. When the status changes to
   * {@code active}, a password reset link is sent to the user. The cached authentication state is
   * invalidated rather than overwritten so a delayed write cannot restore a stale active flag.
   *
   * <p>If the linked user update fails after the member was persisted, the member update is rolled
   * back.
   *
   * @param request updated member information
   * @return list containing the new revisions of the member and user records, in that order
   * @throws BadRequestException if the member is married but no wedding date is provided
   * @throws NotFoundException if the member or linked user does not exist
   */
  public List<String> updateMember(UpdateMemberRequestDTO request) {
    if (request.isMarried()
        && (request.marriedSince() == null || request.marriedSince().isBlank())) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.CREATE, 400)));
    }

    Member member = getMemberById(request.id(), ErrorAction.UPDATE);
    User user = getUserByMemberId(request.id(), ErrorAction.UPDATE);

    MemberStatus newStatus = MemberStatus.fromString(request.status());
    boolean statusChanged = member.getStatus() != newStatus;

    Member originalMember = member.toBuilder().build();

    request = request.withNormalizedEmail();

    boolean roleChanged = member.getRole() != Role.fromString(request.role());

    memberMapper.updateMemberFromDto(request, member);
    memberMapper.updateUserFromDto(request, user);

    if (roleChanged) {
      user.incrementTokenVersion();
    }

    member.setRev(request.rev());

    Boolean wasUserActive = user.getUserActive();

    if (newStatus == MemberStatus.ACTIVE) {
      user.setUserActive(true);
      member.setStatus(MemberStatus.ACTIVE);
    } else {
      user.setUserActive(false);
      member.setStatus(MemberStatus.INACTIVE);
    }

    String memberRev = dbService.update(Database.MEMBERS, member.getId(), member);

    String userRev;

    try {
      userRev = dbService.update(Database.USERS, user.getId(), user);
      if (roleChanged || !Objects.equals(wasUserActive, user.getUserActive())) {
        authenticationCacheService.removeEntry(user.getId());
      }
    } catch (RuntimeException ex) {
      log.error("Linked user update failed, attempting to roll back member update", ex);
      rollbackMemberUpdate(originalMember, memberRev);
      throw ex;
    }

    if (statusChanged && newStatus == MemberStatus.ACTIVE) {
      userService.resetPasswordUsingId(user.getId());
    }

    sseService.sendRefresh("MEMBERS");

    return List.of(memberRev, userRev);
  }

  /**
   * Toggles the active state of a member.
   *
   * <p>Switches the member status between {@code active} and {@code inactive} and mirrors the state
   * onto the linked user's {@code userActive} flag, so deactivated members can no longer log in.
   * The cached authentication state is invalidated when the active state changes so the next read
   * reloads the committed value from the database. If the linked user update fails after the member
   * was persisted, the member update is rolled back.
   *
   * @param id identifier of the member
   * @param _rev current database revision of the member
   * @return list containing the new revisions of the member and user records, in that order
   * @throws BadRequestException if the identifier is invalid
   * @throws NotFoundException if the member or linked user does not exist
   */
  public List<String> updateMemberStatus(String id, String _rev) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.UPDATE, 400)));
    }

    Member member = getMemberById(id, ErrorAction.UPDATE);
    User user = getUserByMemberId(id, ErrorAction.UPDATE);

    Member originalMember = member.toBuilder().build();

    member.setRev(_rev);
    member.setStatus(
        member.getStatus() == MemberStatus.ACTIVE ? MemberStatus.INACTIVE : MemberStatus.ACTIVE);

    boolean userActive = member.getStatus() == MemberStatus.ACTIVE;
    boolean userActiveChanged = !Objects.equals(user.getUserActive(), userActive);
    user.setUserActive(userActive);

    String memberRev = dbService.update(Database.MEMBERS, member.getId(), member);

    String userRev;
    try {
      userRev = dbService.update(Database.USERS, user.getId(), user);
      if (userActiveChanged) {
        authenticationCacheService.removeEntry(user.getId());
      }
    } catch (RuntimeException ex) {
      log.error("Linked user update failed, attempting to roll back member update", ex);
      rollbackMemberUpdate(originalMember, memberRev);
      throw ex;
    }

    sseService.sendRefresh("MEMBERS");

    return List.of(memberRev, userRev);
  }

  /**
   * Retrieves all notable member dates for a given year.
   *
   * <p>Evaluates each member's birthdate, membership start date ({@code joined}), and wedding date
   * ({@code marriedSince}) against the configured anniversary rules. Depending on the member's
   * {@link MemberStatus}, different milestone sets apply for birthdays and honor anniversaries,
   * while wedding anniversaries are status-independent.
   *
   * @param year the calendar year to evaluate dates for
   * @return list of {@link MemberDateResponseDTO} entries for every matching date
   * @throws BadRequestException if the year is less than 1
   */
  public List<MemberDateResponseDTO> getMemberDates(int year) {
    if (year < 1) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.READ_ALL, 400)));
    }

    Map<String, Object> memberQuery = getMemberQuery(year);
    List<Member> members = dbService.findAllByQuery(Database.MEMBERS, memberQuery, Member.class);

    List<MemberDateResponseDTO> dtos = new ArrayList<>();

    for (Member member : members) {
      String name = member.getName() + " " + member.getSurname();

      Integer birthYear = parseYearSafely(member, "birthdate", member.getBirthdate());
      if (birthYear != null && isBirthdayAnniversary(member.getStatus(), year - birthYear)) {
        dtos.add(
            new MemberDateResponseDTO(
                member.getId(),
                name,
                MemberDateType.BIRTHDAY,
                year - birthYear,
                member.getBirthdate(),
                member.getStatus()));
      }

      Integer joinedYear = parseYearSafely(member, "joined", member.getJoined());
      if (joinedYear != null && isHonorAnniversary(member.getStatus(), year - joinedYear)) {
        dtos.add(
            new MemberDateResponseDTO(
                member.getId(),
                name,
                MemberDateType.HONOR,
                year - joinedYear,
                member.getJoined(),
                member.getStatus()));
      }

      Integer marriedYear =
          Boolean.TRUE.equals(member.getIsMarried())
              ? parseYearSafely(member, "marriedSince", member.getMarriedSince())
              : null;
      if (marriedYear != null && isWeddingAnniversary(year - marriedYear)) {
        dtos.add(
            new MemberDateResponseDTO(
                member.getId(),
                name,
                MemberDateType.WEDDING,
                year - marriedYear,
                member.getMarriedSince(),
                member.getStatus()));
      }
    }

    return dtos;
  }

  /**
   * Builds the CouchDB query used to load members relevant for a given year.
   *
   * <p>Selects members whose birthdate, wedding date, or membership start date is on or before the
   * end of the requested year, and restricts the returned fields to those needed for date
   * evaluation.
   *
   * @param year the calendar year to build the query for
   * @return query map for {@link DbService#findAllByQuery}
   */
  private @NonNull Map<String, Object> getMemberQuery(int year) {
    LocalDate endDate = LocalDate.of(year, 12, 31);

    return Map.of(
        "selector",
        Map.of(
            "$or",
            List.of(
                Map.of("birthdate", Map.of("$lte", endDate.toString())),
                Map.of("isMarried", true, "marriedSince", Map.of("$lte", endDate.toString())),
                Map.of("joined", Map.of("$lte", endDate.toString())))),
        "fields",
        List.of(
            "_id",
            "name",
            "surname",
            "birthdate",
            "marriedSince",
            "isMarried",
            "joined",
            "status"));
  }

  /**
   * Generates a PDF document for a member.
   *
   * @param memberId identifier of the member
   * @return PDF response containing the member document
   * @throws BadRequestException if the identifier is invalid
   * @throws NotFoundException if the member does not exist
   */
  public ResponseEntity<StreamingResponseBody> getMemberPdf(String memberId) {
    if (memberId == null || memberId.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.READ_ONE, 400)));
    }

    Member member = getMemberById(memberId, ErrorAction.READ_ONE);
    String memberName = member.getName() + " " + member.getSurname();

    Context context = getMemberPdfContext(memberName, member);
    String htmlContent = templateEngine.process("pdf/member/memberPdf", context);

    String fileName = memberName + ".pdf";
    String contentDisposition =
        ContentDisposition.attachment()
            .filename(fileName, StandardCharsets.UTF_8)
            .build()
            .toString();

    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_TYPE, "application/pdf")
        .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition)
        .body(out -> pdfGenerator.generatePdf(htmlContent).writeTo(out));
  }

  /**
   * Builds the Thymeleaf context used to render the member PDF template.
   *
   * @param memberName display name of the member
   * @param member member entity containing PDF data
   * @return template context populated with member variables
   */
  private @NonNull Context getMemberPdfContext(String memberName, Member member) {
    Instant birthdateInstant = Instant.parse(member.getBirthdate());
    String birthdate = germanDateFormatter.format(birthdateInstant);

    String marriedSince = "";
    if (member.getIsMarried()) {
      Instant marriedSinceInstant = Instant.parse(member.getMarriedSince());
      marriedSince = germanDateFormatter.format(marriedSinceInstant);
    }

    Integer joinedYear = parseYearSafely(member, "joined", member.getJoined());

    Map<String, Object> variables =
        Map.of(
            "name",
            memberName,
            "address",
            member.getAddress(),
            "birthdate",
            birthdate,
            "married",
            member.getIsMarried() ? "Ja" : "Nein",
            "weddingDate",
            marriedSince,
            "email",
            member.getEmail(),
            "phone",
            member.getPhone(),
            "joined",
            joinedYear != null ? joinedYear : "",
            "status",
            STATUS_MAP_I2D.getOrDefault(
                member.getStatus().getValue(), member.getStatus().getValue()),
            "role",
            ROLE_MAP_I2D.getOrDefault(member.getRole().getValue(), member.getRole().getValue()));

    Context context = new Context();
    context.setVariables(variables);
    return context;
  }

  /**
   * Checks whether an email address is already associated with a user account.
   *
   * @param email email address to check
   * @return {@code true} if a user with the email exists
   */
  private boolean emailExists(String email) {
    Map<String, Object> query = Map.of("selector", Map.of("email", email), "limit", 1);
    List<User> users = dbService.findByQuery(Database.USERS, query, User.class);

    return !users.isEmpty();
  }

  /**
   * Creates a member entity from a creation request.
   *
   * @param request member creation data
   * @return initialized member entity
   */
  private Member createMemberFromRequest(AddMemberRequestDTO request) {
    Member member = new Member();
    member.setName(request.name());
    member.setSurname(request.surname());
    member.setEmail(request.email().toLowerCase(Locale.ROOT));
    member.setPhone(request.phone());
    member.setAddress(request.address());
    member.setVoice(request.voice());
    member.setRole(Role.fromString(request.role()));
    member.setStatus(MemberStatus.fromString(request.status()));
    member.setBirthdate(request.birthdate());
    member.setJoined(request.joined());
    member.setIsMarried(request.isMarried());
    member.setMarriedSince(request.marriedSince());

    return member;
  }

  /**
   * Retrieves a member by database identifier.
   *
   * @param id identifier of the member
   * @param action action context used for generating error codes
   * @return matching member entity
   * @throws NotFoundException if no member exists with the given identifier
   */
  private Member getMemberById(String id, ErrorAction action) {
    Member member = dbService.findById(Database.MEMBERS, id, Member.class);

    if (member == null)
      throw new NotFoundException(String.valueOf(ErrorDomain.MEMBER.createCode(action, 404)));

    return member;
  }

  /**
   * Retrieves the user account linked to a member.
   *
   * @param memberId identifier of the linked member
   * @param action action context used for generating error codes
   * @return linked user entity
   * @throws NotFoundException if no linked user exists
   */
  private User getUserByMemberId(String memberId, ErrorAction action) {
    Map<String, Object> query = Map.of("selector", Map.of("memberId", memberId), "limit", 1);
    List<User> users = dbService.findByQuery(Database.USERS, query, User.class);

    if (users == null || users.isEmpty())
      throw new NotFoundException(String.valueOf(ErrorDomain.MEMBER.createCode(action, 404)));

    return users.getFirst();
  }

  /**
   * Rolls back a previously persisted member update.
   *
   * <p>Restores the original member state using the revision created by the failed update. Rollback
   * failures are logged but do not replace the original exception.
   *
   * @param originalMember original state of the member before the update
   * @param memberRev revision created by the update that is being rolled back
   */
  private void rollbackMemberUpdate(Member originalMember, String memberRev) {
    try {
      originalMember.setRev(memberRev);
      dbService.update(Database.MEMBERS, originalMember.getId(), originalMember);
      log.debug("Member update rolled back successfully");
    } catch (RuntimeException rollbackEx) {
      log.error("Failed to roll back member update", rollbackEx);
    }
  }

  /**
   * Extracts the calendar year from a date string.
   *
   * <p>Supports plain years ({@code "1976"}), ISO-8601 instants ({@code
   * "1976-05-10T00:00:00.000Z"}), and local dates ({@code "1976-05-10"}).
   *
   * @param date the date string to parse
   * @return the four-digit year contained in the date
   */
  private int getYear(String date) {
    String trimmed = date.trim();

    if (trimmed.length() == 4) {
      return Integer.parseInt(trimmed);
    }

    if (trimmed.contains("T")) {
      return Instant.parse(trimmed).atZone(ZoneOffset.UTC).getYear();
    }

    return LocalDate.parse(trimmed).getYear();
  }

  /**
   * Parses the year of a single member date field, isolating malformed values.
   *
   * <p>Returns {@code null} for absent dates without logging, and for unparseable values logs a
   * warning containing the member id and field name so only that field is skipped.
   *
   * @param member the member owning the date field
   * @param field name of the date field, used for logging
   * @param date the raw date string, may be {@code null}
   * @return the parsed year, or {@code null} if the date is absent or malformed
   */
  private Integer parseYearSafely(Member member, String field, String date) {
    if (date == null) {
      return null;
    }

    try {
      return getYear(date);
    } catch (RuntimeException ex) {
      log.warn("Skipping malformed {} value '{}' for member {}", field, date, member.getId());
      return null;
    }
  }

  /**
   * Checks whether a given age is a notable birthday.
   *
   * <p>Active members celebrate the configured milestone ages plus every tenth birthday from age
   * {@value #BIRTHDAY_ANNIVERSARIES_FROM} onwards. Inactive members only celebrate the decade
   * birthdays.
   *
   * @param status the member's status, determining the applicable milestone set
   * @param age the age the member turns in the evaluated year
   * @return {@code true} if the birthday is a notable anniversary
   */
  private boolean isBirthdayAnniversary(MemberStatus status, int age) {
    Set<Integer> anniversaries =
        status == MemberStatus.ACTIVE
            ? ACTIVE_BIRTHDAY_ANNIVERSARIES
            : PASSIVE_BIRTHDAY_ANNIVERSARIES;

    return anniversaries.contains(age)
        || (age >= BIRTHDAY_ANNIVERSARIES_FROM && age % BIRTHDAY_ANNIVERSARIES_INTERVAL == 0);
  }

  /**
   * Checks whether a given number of years is a notable wedding anniversary.
   *
   * <p>Wedding anniversaries are status-independent and follow {@link #WEDDING_ANNIVERSARIES}.
   *
   * @param anniversary the number of years since the wedding
   * @return {@code true} if the wedding anniversary is notable
   */
  private boolean isWeddingAnniversary(int anniversary) {
    return WEDDING_ANNIVERSARIES.contains(anniversary);
  }

  /**
   * Checks whether a given number of years is a notable honor anniversary.
   *
   * <p>Active and inactive members have different milestone sets ({@link
   * #ACTIVE_HONOR_ANNIVERSARIES} and {@link #PASSIVE_HONOR_ANNIVERSARIES}).
   *
   * @param status the member's status, determining the applicable milestone set
   * @param anniversary the number of years since the membership started
   * @return {@code true} if the honor anniversary is notable
   */
  private boolean isHonorAnniversary(MemberStatus status, int anniversary) {
    Set<Integer> anniversaries =
        status == MemberStatus.ACTIVE ? ACTIVE_HONOR_ANNIVERSARIES : PASSIVE_HONOR_ANNIVERSARIES;

    return anniversaries.contains(anniversary);
  }
}
