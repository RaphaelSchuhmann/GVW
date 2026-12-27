package com.gvw.gvwbackend.service;

import com.gvw.gvwbackend.dto.request.AddBugReportRequestDTO;
import com.gvw.gvwbackend.dto.response.BugReportDetailsResponseDTO;
import com.gvw.gvwbackend.dto.response.BugReportResponseDTO;
import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.exception.ErrorDomain;
import com.gvw.gvwbackend.exception.NotFoundException;
import com.gvw.gvwbackend.model.BugReport;
import com.gvw.gvwbackend.model.Role;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.UserReportMetaData;
import com.gvw.gvwbackend.model.helper.Database;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Service responsible for managing user-submitted bug reports.
 *
 * <p>Bug reports are stored in CouchDB and contain additional metadata about the client that
 * submitted the report, such as browser, operating system, application version, and viewport size.
 *
 * <p>Creating or deleting reports broadcasts SSE refresh events so connected clients can update
 * their data automatically.
 */
@Slf4j
@Service
public class BugReportService {
  private final DbService dbService;
  private final SseService sseService;
  private final UserService userService;
  private final MailService mailService;

  public BugReportService(
      DbService dbService,
      SseService sseService,
      UserService userService,
      MailService mailService) {
    this.dbService = dbService;
    this.sseService = sseService;
    this.userService = userService;
    this.mailService = mailService;
  }

  /**
   * Retrieves all bug reports from the database.
   *
   * <p>Only summary information is returned for each report. Detailed information including
   * reproduction steps and client metadata is loaded separately through {@link
   * #getBugReportDetails(String)}.
   *
   * @return list of bug report summaries
   */
  public List<BugReportResponseDTO> getBugReports() {
    List<BugReport> bugReports = dbService.findAll(Database.BUG_REPORTS, BugReport.class);

    if (bugReports.isEmpty()) {
      return List.of();
    }

    return bugReports.stream()
        .map(m -> new BugReportResponseDTO(m.getId(), m.getTitle(), m.getSeverity()))
        .toList();
  }

  /**
   * Retrieves the complete information of a single bug report.
   *
   * <p>The stored user ID is resolved into an email address before returning the response to
   * provide administrators with the reporter information.
   *
   * @param id database ID of the bug report
   * @return detailed bug report information
   */
  public BugReportDetailsResponseDTO getBugReportDetails(String id) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.BUG_REPORT.createCode(ErrorAction.READ_ONE, 400)));
    }

    BugReport bugReport = dbService.findById(Database.BUG_REPORTS, id, BugReport.class);
    if (bugReport == null) {
      throw new NotFoundException(
          String.valueOf(ErrorDomain.BUG_REPORT.createCode(ErrorAction.READ_ONE, 404)));
    }

    return new BugReportDetailsResponseDTO(
        bugReport.getTitle(),
        bugReport.getSeverity(),
        bugReport.getStepsToReproduce(),
        userService.resolveUserIdToEmail(bugReport.getMetaData().getUserId()),
        bugReport.getMetaData().getTimestamp(),
        bugReport.getMetaData().getAppVersion(),
        bugReport.getMetaData().getRoute(),
        bugReport.getMetaData().getOs(),
        bugReport.getMetaData().getBrowser(),
        bugReport.getMetaData().getViewport());
  }

  /**
   * Creates a new bug report.
   *
   * <p>The report is stored together with metadata describing the client environment. After
   * successful creation, all administrators are notified by email and connected clients receive an
   * SSE refresh event.
   *
   * <p>Email failures are intentionally ignored because a failed notification should not prevent a
   * valid bug report from being stored.
   *
   * @param request submitted bug report data
   * @param userId ID of the user creating the report
   */
  public void addBugReport(AddBugReportRequestDTO request, String userId) {
    if (userId == null || userId.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.BUG_REPORT.createCode(ErrorAction.CREATE, 400)));
    }

    BugReport bugReport = new BugReport();
    bugReport.setTitle(request.title());
    bugReport.setSeverity(request.severity());
    bugReport.setStepsToReproduce(request.stepsToReproduce());

    UserReportMetaData metaData = new UserReportMetaData();
    metaData.setUserId(userId);
    metaData.setRoute(request.route());
    metaData.setAppVersion(request.appVersion());
    metaData.setTimestamp(LocalDateTime.now());
    metaData.setOs(request.os());
    metaData.setBrowser(request.browser());
    metaData.setViewport(request.viewport());

    bugReport.setMetaData(metaData);

    dbService.insert(Database.BUG_REPORTS, bugReport);

    try {
      notifyAdmins();
    } catch (Exception e) {
      log.error("Failed to notify admins about the new bug report", e);
    }

    sseService.sendRefresh("BUG");
  }

  /**
   * Permanently deletes a bug report from the database.
   *
   * <p>After deletion, connected clients receive an SSE refresh event.
   *
   * @param id database ID of the bug report to remove
   */
  public void deleteBugReport(String id) {
    if (id == null || id.isBlank()) {
      throw new BadRequestException(
          String.valueOf(ErrorDomain.BUG_REPORT.createCode(ErrorAction.DELETE, 400)));
    }

    BugReport bugReport = dbService.findById(Database.BUG_REPORTS, id, BugReport.class);
    if (bugReport == null) {
      throw new NotFoundException(
          String.valueOf(ErrorDomain.BUG_REPORT.createCode(ErrorAction.DELETE, 404)));
    }

    dbService.delete(Database.BUG_REPORTS, bugReport.getId(), bugReport.getRev());

    sseService.sendRefresh("BUG");
  }

  /**
   * Notifies all administrators about a newly submitted bug report.
   *
   * <p>Looks up every user with the {@link Role#ADMIN} role and sends each one a notification
   * email. Failures for individual admins are logged and do not affect the remaining notifications
   * or the caller.
   */
  private void notifyAdmins() {
    List<User> admins =
        dbService.findByQuery(
            Database.USERS, Map.of("selector", Map.of("role", Role.ADMIN)), User.class);

    if (admins == null || admins.isEmpty()) {
      log.debug("No admins found while adding a bug report");
      return;
    }

    admins.forEach(this::sendEmailToAdmin);
  }

  /**
   * Sends the new-bug-report notification email to a single administrator.
   *
   * <p>Email failures are caught and logged so one unreachable address does not prevent notifying
   * the other admins.
   *
   * @param admin administrator to notify
   */
  private void sendEmailToAdmin(User admin) {
    try {
      mailService.sendMail(
          admin.getEmail(), "GVW-Office: Neuer Bug gemeldet", "mail/newBug", Map.of());
    } catch (Exception e) {
      log.error("Failed to send bug report notification to admin {}", e);
    }
  }
}
