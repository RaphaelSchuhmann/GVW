package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.dto.response.AdminDashboardResponseDTO;
import com.gvw.gvwbackend.dto.response.DashboardMemberSummaryDTO;
import com.gvw.gvwbackend.dto.response.DashboardResponseDTO;
import com.gvw.gvwbackend.model.*;
import com.gvw.gvwbackend.model.helper.Database;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Service responsible for preparing dashboard data.
 *
 * <p>The dashboard does not store its own data. Instead, it aggregates information from multiple
 * CouchDB collections and creates lightweight summary DTOs used by the frontend dashboard.
 *
 * <p>Currently aggregated data:
 *
 * <ul>
 *   <li>Member status and voice distribution
 *   <li>Upcoming events
 *   <li>Total number of scores in the library
 * </ul>
 */
@Service
public class DashboardService {
  private final DbService dbService;

  public DashboardService(DbService dbService) {
    this.dbService = dbService;
  }

  /**
   * Loads and aggregates all data required for the dashboard view.
   *
   * <p>This method intentionally returns summary information instead of full documents to avoid
   * sending unnecessary data to the frontend.
   *
   * <p>Upcoming events are filtered by status and sorted by date so that the dashboard always
   * displays the nearest events first.
   *
   * @return aggregated dashboard data
   */
  public DashboardResponseDTO getUserDashboardData() {
    List<Member> members = dbService.findAll(Database.MEMBERS, Member.class);
    List<DashboardMemberSummaryDTO> responseMemberData =
        members.stream()
            .map(m -> new DashboardMemberSummaryDTO(m.getStatus().getValue(), m.getVoice()))
            .toList();

    List<Event> events = dbService.findAll(Database.EVENTS, Event.class);
    List<Score> scores = dbService.findAll(Database.LIBRARY, Score.class);

    return new DashboardResponseDTO(
        responseMemberData,
        events.size(),
        events.stream().filter(event -> "upcoming".equals(event.getStatus())).count(),
        scores.size());
  }

  /**
   * Loads and aggregates all data required for the admin dashboard view.
   *
   * <p>This method intentionally returns summary information instead of full documents to avoid
   * sending unnecessary data to the frontend.
   *
   * @return aggregated admin dashboard data
   */
  public AdminDashboardResponseDTO getAdminDashboardData() {
    List<UserFeedback> feedbacks = dbService.findAll(Database.FEEDBACKS, UserFeedback.class);

    double averageSentiment =
        feedbacks.stream().mapToInt(UserFeedback::getSentiment).average().orElse(0.0);

    List<BugReport> bugReports = dbService.findAll(Database.BUG_REPORTS, BugReport.class);

    Optional<String> mostUsedHashOptional =
        bugReports.stream()
            .map(BugReport::getMetaData)
            .filter(Objects::nonNull)
            .map(UserReportMetaData::getRoute)
            .filter(Objects::nonNull)
            .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
            .entrySet()
            .stream()
            .max(Map.Entry.comparingByValue())
            .map(Map.Entry::getKey);

    String mostUsedHash = "";
    if (mostUsedHashOptional.isPresent()) {
      mostUsedHash = mostUsedHashOptional.get();
    }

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

    long totalOrphaned =
        users.stream()
            .map(User::getMemberId)
            .filter(m -> m == null || m.isBlank() || !existingMemberIds.contains(m))
            .count();

    List<Deployment> deployments = dbService.findAll(Database.DEPLOYMENTS, Deployment.class);
    List<Deployment> sortedDeployments =
        deployments.stream().sorted(DeploymentService::compareDeployments).toList();

    List<Map<String, String>> deploymentResponse =
        sortedDeployments.stream()
            .map(
                m ->
                    Map.of(
                        "title",
                        Objects.toString(m.getTitle(), ""),
                        "type",
                        m.getStatus() == null ? "" : m.getStatus().name(),
                        "id",
                        Objects.toString(m.getId(), "")))
            .toList();

    return new AdminDashboardResponseDTO(
        feedbacks.size(),
        bugReports.size(),
        averageSentiment,
        mostUsedHash,
        users.size(),
        totalOrphaned,
        deploymentResponse);
  }

  private List<Member> sortMembersByUpcomingBirthday(List<Member> members) {
    LocalDate today = LocalDate.now();

    return members.stream()
        .sorted(
            Comparator.comparingLong(
                member -> {
                  LocalDate birthdate = parseToLocalDate(member.getBirthdate());
                  LocalDate nextBirthday = birthdate.withYear(today.getYear());

                  if (nextBirthday.isBefore(today)) {
                    nextBirthday = nextBirthday.plusYears(1);
                  }

                  return ChronoUnit.DAYS.between(today, nextBirthday);
                }))
        .toList();
  }

  private LocalDate parseToLocalDate(String birthdateStr) {
    return Instant.parse(birthdateStr).atZone(ZoneOffset.UTC).toLocalDate();
  }
}
