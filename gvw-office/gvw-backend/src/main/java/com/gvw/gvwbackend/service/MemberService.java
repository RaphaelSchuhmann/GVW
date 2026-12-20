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
import com.gvw.gvwbackend.model.helper.MemberDateType;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Service responsible for managing members and their linked user accounts.
 *
 * <p>Provides functionality for retrieving, creating, updating, and deleting members. Member
 * operations may also create or update associated user accounts to keep member and authentication
 * data synchronized.
 *
 * <p>Uses {@link DbService} for persistence, {@link MemberMapper} for DTO mapping, {@link
 * MailService} for account notifications, and {@link SseService} for broadcasting real-time
 * updates.
 */
@Service
public class MemberService {
  private final DbService dbService;
  private final MemberMapper memberMapper;
  private final SseService sseService;
  private final UserService userService;
  private static final Logger log = LoggerFactory.getLogger(MemberService.class);

  private static final Set<Integer> ACTIVE_BIRTHDAY_ANNIVERSARIES = Set.of(50, 60, 65);
  private static final Set<Integer> PASSIVE_BIRTHDAY_ANNIVERSARIES = Set.of();
  private static final Set<Integer> ACTIVE_HONOR_ANNIVERSARIES = Set.of(10, 25, 40, 50, 60);
  private static final Set<Integer> PASSIVE_HONOR_ANNIVERSARIES = Set.of(25, 40, 50, 60);
  private static final Set<Integer> WEDDING_ANNIVERSARIES = Set.of(25, 50, 60);
  private static final int BIRTHDAY_ANNIVERSARIES_FROM = 70;
  private static final int BIRTHDAY_ANNIVERSARIES_INTERVAL = 10;

  /**
   * Creates a new member service instance.
   *
   * @param dbService service used for database operations
   * @param memberMapper mapper used for updating member and user entities
   * @param sseService service used for broadcasting member changes
   */
  public MemberService(
      DbService dbService,
      MemberMapper memberMapper,
      SseService sseService,
      UserService userService) {
    this.dbService = dbService;
    this.memberMapper = memberMapper;
    this.sseService = sseService;
    this.userService = userService;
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
    List<Member> members = dbService.findAll("members", Member.class);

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

    Member member = dbService.findById("members", id, Member.class);
    if (member == null) {
      throw new NotFoundException(
          String.valueOf(ErrorDomain.MEMBER.createCode(ErrorAction.CHECK, 404)));
    }
  }

  /**
   * Creates a new member and the associated user account.
   *
   * <p>Creates the member record, generates a linked user account with a temporary password, sends
   * the credentials via email, and broadcasts a member refresh event.
   *
   * <p>If user creation fails after the member has been created, the created member is removed to
   * prevent orphaned records.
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
      dbService.insert("members", member);

      Map<String, Object> query = Map.of("selector", Map.of("email", email), "limit", 1);
      List<Member> members = dbService.findByQuery("members", query, Member.class);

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
        List<Member> toDeleteList = dbService.findByQuery("members", rollbackQuery, Member.class);

        if (!toDeleteList.isEmpty()) {
          Member orphan = toDeleteList.getFirst();

          dbService.delete("members", orphan.getId(), orphan.getRev());
          log.debug("Rollback: Successfully deleted orphan member {}", orphan.getId());
        }

        // Also delete the created user if it exists
        if (savedMember != null) {
          Map<String, Object> userQuery =
              Map.of("selector", Map.of("memberId", savedMember.getId()), "limit", 1);
          List<User> orphanUsers = dbService.findByQuery("users", userQuery, User.class);

          if (!orphanUsers.isEmpty()) {
            User orphanUser = orphanUsers.getFirst();
            dbService.delete("users", orphanUser.getId(), orphanUser.getRev());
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

    dbService.delete("members", member.getId(), member.getRev());

    try {
      dbService.delete("users", user.getId(), user.getRev());
    } catch (Exception e) {
      log.warn("User with doc id {} could not be deleted and is now orphaned!", user.getId());
      throw e;
    }

    sseService.sendRefresh("MEMBERS");
  }

  /**
   * Updates member information and the associated user account.
   *
   * <p>Updates both records to keep member data and authentication data synchronized. After a
   * successful update, a member refresh event is broadcast.
   *
   * @param request updated member information
   * @return list containing the new revisions of the member and user records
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

    memberMapper.updateMemberFromDto(request, member);
    memberMapper.updateUserFromDto(request, user);

    member.setRev(request.rev());

    if (newStatus == MemberStatus.ACTIVE) {
      user.setUserActive(true);
      member.setStatus(MemberStatus.ACTIVE);
    } else {
      user.setUserActive(false);
      member.setStatus(MemberStatus.INACTIVE);
    }

    String memberRev = dbService.update("members", member.getId(), member);

    String userRev;

    try {
      userRev = dbService.update("users", user.getId(), user);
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
   * <p>Switches the member status between {@code active} and {@code inactive} and broadcasts a
   * member refresh event after updating.
   *
   * @param id identifier of the member
   * @param _rev current database revision of the member
   * @return new database revision of the updated member
   * @throws BadRequestException if the identifier is invalid
   * @throws NotFoundException if the member does not exist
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

    if (member.getStatus() == MemberStatus.ACTIVE) {
      user.setUserActive(true);
      user.setChangePassword(true);
    } else {
      user.setUserActive(false);
    }

    String memberRev = dbService.update("members", member.getId(), member);

    String userRev;
    try {
      userRev = dbService.update("users", user.getId(), user);
    } catch (RuntimeException ex) {
      log.error("Linked user update failed, attempting to roll back member update", ex);
      rollbackMemberUpdate(originalMember, memberRev);
      throw ex;
    }

    if (member.getStatus() == MemberStatus.ACTIVE) {
      userService.resetPasswordUsingMemberId(id);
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
    List<Member> members = dbService.findAllByQuery("members", memberQuery, Member.class);

    List<MemberDateResponseDTO> dtos = new ArrayList<>();

    for (Member member : members) {
      String name = member.getName() + " " + member.getSurname();

      if (member.getBirthdate() != null && isBirthdayAnniversary(member, year)) {
        int anniversary = year - getYear(member.getBirthdate());
        dtos.add(
            new MemberDateResponseDTO(
                member.getId(),
                name,
                MemberDateType.BIRTHDAY,
                anniversary,
                member.getBirthdate(),
                member.getStatus()));
      }

      if (member.getJoined() != null && isHonorAnniversary(member, year)) {
        int anniversary = year - getYear(member.getJoined());
        dtos.add(
            new MemberDateResponseDTO(
                member.getId(),
                name,
                MemberDateType.HONOR,
                anniversary,
                member.getJoined(),
                member.getStatus()));
      }

      if (Boolean.TRUE.equals(member.getIsMarried())
          && member.getMarriedSince() != null
          && isWeddingAnniversary(member, year)) {
        int anniversary = year - getYear(member.getMarriedSince());
        dtos.add(
            new MemberDateResponseDTO(
                member.getId(),
                name,
                MemberDateType.WEDDING,
                anniversary,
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
   * Checks whether an email address is already associated with a user account.
   *
   * @param email email address to check
   * @return {@code true} if a user with the email exists
   */
  private boolean emailExists(String email) {
    Map<String, Object> query = Map.of("selector", Map.of("email", email), "limit", 1);
    List<User> users = dbService.findByQuery("users", query, User.class);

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
    Member member = dbService.findById("members", id, Member.class);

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
    List<User> users = dbService.findByQuery("users", query, User.class);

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
      dbService.update("members", originalMember.getId(), originalMember);
      log.debug("Member update rolled back successfully");
    } catch (RuntimeException rollbackEx) {
      log.error("Failed to roll back member update", rollbackEx);
    }
  }

  /**
   * Extracts the calendar year from a date string.
   *
   * <p>Supports plain years ({@code "1976"}), ISO-8601 instants
   * ({@code "1976-05-10T00:00:00.000Z"}), and local dates ({@code "1976-05-10"}).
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
   * Checks whether the member's birthdate is a notable birthday in the given year.
   *
   * <p>Active members celebrate the configured milestone ages plus every tenth birthday from age
   * {@value #BIRTHDAY_ANNIVERSARIES_FROM} onwards. Inactive members only celebrate the decade
   * birthdays.
   *
   * @param member the member to check
   * @param year the calendar year to evaluate
   * @return {@code true} if the birthday is a notable anniversary this year
   */
  private boolean isBirthdayAnniversary(Member member, int year) {
    int age = year - getYear(member.getBirthdate());

    Set<Integer> anniversaries =
        member.getStatus() == MemberStatus.ACTIVE
            ? ACTIVE_BIRTHDAY_ANNIVERSARIES
            : PASSIVE_BIRTHDAY_ANNIVERSARIES;

    return anniversaries.contains(age)
        || (age >= BIRTHDAY_ANNIVERSARIES_FROM && age % BIRTHDAY_ANNIVERSARIES_INTERVAL == 0);
  }

  /**
   * Checks whether the member's wedding date is a notable anniversary in the given year.
   *
   * <p>Wedding anniversaries are status-independent and follow {@link #WEDDING_ANNIVERSARIES}.
   *
   * @param member the member to check
   * @param year the calendar year to evaluate
   * @return {@code true} if the wedding anniversary is notable this year
   */
  private boolean isWeddingAnniversary(Member member, int year) {
    int anniversary = year - getYear(member.getMarriedSince());

    return WEDDING_ANNIVERSARIES.contains(anniversary);
  }

  /**
   * Checks whether the member's membership start date is a notable honor anniversary in the given
   * year.
   *
   * <p>Active and inactive members have different milestone sets ({@link
   * #ACTIVE_HONOR_ANNIVERSARIES} and {@link #PASSIVE_HONOR_ANNIVERSARIES}).
   *
   * @param member the member to check
   * @param year the calendar year to evaluate
   * @return {@code true} if the honor anniversary is notable this year
   */
  private boolean isHonorAnniversary(Member member, int year) {
    int anniversary = year - getYear(member.getJoined());

    Set<Integer> anniversaries =
        member.getStatus() == MemberStatus.ACTIVE
            ? ACTIVE_HONOR_ANNIVERSARIES
            : PASSIVE_HONOR_ANNIVERSARIES;

    return anniversaries.contains(anniversary);
  }
}
