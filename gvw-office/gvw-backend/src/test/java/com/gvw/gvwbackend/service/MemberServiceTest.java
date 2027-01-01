package com.gvw.gvwbackend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.gvw.gvwbackend.dto.request.AddMemberRequestDTO;
import com.gvw.gvwbackend.dto.request.UpdateMemberRequestDTO;
import com.gvw.gvwbackend.dto.response.MemberDateResponseDTO;
import com.gvw.gvwbackend.dto.response.MemberResponseDTO;
import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ConflictException;
import com.gvw.gvwbackend.exception.NotFoundException;
import com.gvw.gvwbackend.mapper.MemberMapper;
import com.gvw.gvwbackend.model.Member;
import com.gvw.gvwbackend.model.MemberStatus;
import com.gvw.gvwbackend.model.Role;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.Database;
import com.gvw.gvwbackend.model.helper.MemberDateType;
import com.gvw.gvwbackend.util.PDFGenerator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

@ExtendWith(MockitoExtension.class)
class MemberServiceTest {

  @Mock private DbService dbService;

  @Mock private MemberMapper memberMapper;

  @Mock private SseService sseService;

  @Mock private UserService userService;

  @Mock private PDFGenerator pdfGenerator;

  @Mock private TemplateEngine templateEngine;

  @Mock private AuthenticationCacheService authenticationCacheService;

  @InjectMocks private MemberService memberService;

  private Member member;
  private User user;
  private final int year = LocalDate.now().getYear();

  @BeforeEach
  void setUp() {
    member = new Member();
    member.setId("member-1");
    member.setRev("1-abc");
    member.setName("John");
    member.setSurname("Doe");
    member.setEmail("john@example.com");
    member.setPhone("123456789");
    member.setAddress("123 Street");
    member.setVoice("Soprano");
    member.setStatus(MemberStatus.ACTIVE);
    member.setRole(Role.MEMBER);
    member.setBirthdate("1990-01-01");
    member.setJoined("2020-01-01");

    user = new User();
    user.setId("user-1");
    user.setEmail("john@example.com");
    user.setPassword("encodedPassword");
    user.setRole(Role.MEMBER);
    user.setUserActive(true);
    user.setMemberId("member-1");
    user.setTokenVersion(0);
  }

  @Test
  void getMembers_Success() {
    when(dbService.findAll(Database.MEMBERS, Member.class)).thenReturn(List.of(member));

    List<MemberResponseDTO> result = memberService.getMembers();

    assertEquals(1, result.size());
    assertEquals("member-1", result.getFirst().id());
    assertEquals("John", result.getFirst().name());
  }

  @Test
  void getMembers_Empty_ReturnsEmptyList() {
    when(dbService.findAll(Database.MEMBERS, Member.class)).thenReturn(List.of());

    List<MemberResponseDTO> result = memberService.getMembers();

    assertTrue(result.isEmpty());
  }

  @Test
  void addMember_Success() {
    AddMemberRequestDTO request =
        new AddMemberRequestDTO(
            "Jane",
            "Doe",
            "jane@example.com",
            "987654321",
            "456 Avenue",
            "Alto",
            "active",
            "MEMBER",
            "1995-01-01",
            "2021-01-01",
            false,
            "");
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("email", "jane@example.com"), "limit", 1),
            User.class))
        .thenReturn(List.of());
    when(dbService.findByQuery(
            Database.MEMBERS,
            Map.of("selector", Map.of("email", "jane@example.com"), "limit", 1),
            Member.class))
        .thenReturn(List.of(member));

    memberService.addMember(request);

    verify(dbService).insert(eq(Database.MEMBERS), any(Member.class));
    verify(userService).addLinkedUser(eq(request), eq("member-1"));
    verify(sseService).sendRefresh("MEMBERS");
  }

  @Test
  void addMember_EmailExists_ThrowsConflict() {
    AddMemberRequestDTO request =
        new AddMemberRequestDTO(
            "Jane",
            "Doe",
            "john@example.com",
            "987654321",
            "456 Avenue",
            "Alto",
            "active",
            "MEMBER",
            "1995-01-01",
            "2021-01-01",
            false,
            "");
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("email", "john@example.com"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));

    assertThrows(ConflictException.class, () -> memberService.addMember(request));
  }

  @Test
  void deleteMember_Success() {
    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("memberId", "member-1"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));

    memberService.deleteMember("member-1");

    verify(dbService).delete(Database.MEMBERS, "member-1", "1-abc");
    verify(dbService).delete(Database.USERS, "user-1", user.getRev());
    verify(authenticationCacheService).removeEntry("user-1");
    verify(sseService).sendRefresh("MEMBERS");
  }

  @Test
  void deleteMember_NullId_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> memberService.deleteMember(null));
  }

  @Test
  void deleteMember_NotFound_ThrowsNotFound() {
    when(dbService.findById(Database.MEMBERS, "non-existent", Member.class)).thenReturn(null);

    assertThrows(NotFoundException.class, () -> memberService.deleteMember("non-existent"));
  }

  @Test
  void updateMember_Success() {
    UpdateMemberRequestDTO request =
        new UpdateMemberRequestDTO(
            "member-1",
            "John Updated",
            "Doe",
            "john@example.com",
            "123456789",
            "123 Street",
            "Soprano",
            "active",
            "MEMBER",
            "1990-01-01",
            "2020-01-01",
            false,
            "",
            "1-abc");
    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("memberId", "member-1"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.update(Database.MEMBERS, "member-1", member)).thenReturn("2-def");
    when(dbService.update(Database.USERS, "user-1", user)).thenReturn("2-ghi");

    List<String> result = memberService.updateMember(request);

    assertEquals(2, result.size());
    assertEquals("2-def", result.get(0));
    assertEquals("2-ghi", result.get(1));
    assertEquals(0, user.getTokenVersion());
    verify(authenticationCacheService, never()).updateCachedVersion(anyString(), any(User.class));
    verify(sseService).sendRefresh("MEMBERS");
  }

  @Test
  void updateMember_RoleChanged_IncrementsTokenVersion() {
    UpdateMemberRequestDTO request =
        new UpdateMemberRequestDTO(
            "member-1",
            "John Updated",
            "Doe",
            "john@example.com",
            "123456789",
            "123 Street",
            "Soprano",
            "active",
            "ADMIN",
            "1990-01-01",
            "2020-01-01",
            false,
            "",
            "1-abc");
    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("memberId", "member-1"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.update(Database.MEMBERS, "member-1", member)).thenReturn("2-def");
    when(dbService.update(Database.USERS, "user-1", user)).thenReturn("2-ghi");

    memberService.updateMember(request);

    assertEquals(1, user.getTokenVersion());
    verify(authenticationCacheService).updateCachedVersion("user-1", user);
  }

  @Test
  void updateMember_StatusChangedOnly_UpdatesCache() {
    UpdateMemberRequestDTO request =
        new UpdateMemberRequestDTO(
            "member-1",
            "John Updated",
            "Doe",
            "john@example.com",
            "123456789",
            "123 Street",
            "Soprano",
            "inactive",
            "MEMBER",
            "1990-01-01",
            "2020-01-01",
            false,
            "",
            "1-abc");
    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("memberId", "member-1"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.update(Database.MEMBERS, "member-1", member)).thenReturn("2-def");
    when(dbService.update(Database.USERS, "user-1", user)).thenReturn("2-ghi");

    memberService.updateMember(request);

    assertEquals(MemberStatus.INACTIVE, member.getStatus());
    assertFalse(user.getUserActive());
    assertEquals(0, user.getTokenVersion());
    verify(authenticationCacheService).updateCachedVersion("user-1", user);
  }

  @Test
  void updateMember_Reactivated_SendsPasswordResetLink() {
    member.setStatus(MemberStatus.INACTIVE);
    user.setUserActive(false);
    UpdateMemberRequestDTO request =
        new UpdateMemberRequestDTO(
            "member-1",
            "John Updated",
            "Doe",
            "john@example.com",
            "123456789",
            "123 Street",
            "Soprano",
            "active",
            "MEMBER",
            "1990-01-01",
            "2020-01-01",
            false,
            "",
            "1-abc");
    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("memberId", "member-1"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.update(Database.MEMBERS, "member-1", member)).thenReturn("2-def");
    when(dbService.update(Database.USERS, "user-1", user)).thenReturn("2-ghi");

    memberService.updateMember(request);

    assertEquals(MemberStatus.ACTIVE, member.getStatus());
    assertTrue(user.getUserActive());
    verify(userService).resetPasswordUsingId("user-1");
  }

  @Test
  void updateMember_StillActive_DoesNotSendPasswordResetLink() {
    UpdateMemberRequestDTO request =
        new UpdateMemberRequestDTO(
            "member-1",
            "John Updated",
            "Doe",
            "john@example.com",
            "123456789",
            "123 Street",
            "Soprano",
            "active",
            "MEMBER",
            "1990-01-01",
            "2020-01-01",
            false,
            "",
            "1-abc");
    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("memberId", "member-1"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.update(Database.MEMBERS, "member-1", member)).thenReturn("2-def");
    when(dbService.update(Database.USERS, "user-1", user)).thenReturn("2-ghi");

    memberService.updateMember(request);

    verify(userService, never()).resetPasswordUsingId(anyString());
  }

  @Test
  void updateMember_NotFound_ThrowsNotFound() {
    UpdateMemberRequestDTO request =
        new UpdateMemberRequestDTO(
            "non-existent",
            "John",
            "Doe",
            "john@example.com",
            "123456789",
            "123 Street",
            "Soprano",
            "active",
            "MEMBER",
            "1990-01-01",
            "2020-01-01",
            false,
            "",
            "1-abc");
    when(dbService.findById(Database.MEMBERS, "non-existent", Member.class)).thenReturn(null);

    assertThrows(NotFoundException.class, () -> memberService.updateMember(request));
  }

  @Test
  void updateMemberStatus_Success() {
    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("memberId", "member-1"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.update(Database.MEMBERS, "member-1", member)).thenReturn("2-def");
    when(dbService.update(Database.USERS, "user-1", user)).thenReturn("2-ghi");

    List<String> result = memberService.updateMemberStatus("member-1", "1-abc");

    assertEquals(2, result.size());
    assertEquals(MemberStatus.INACTIVE, member.getStatus());
    assertFalse(user.getUserActive());
    verify(authenticationCacheService).updateCachedVersion("user-1", user);
    verify(sseService).sendRefresh("MEMBERS");
  }

  @Test
  void updateMemberStatus_UserAlreadyInactive_NoCacheUpdate() {
    user.setUserActive(false);
    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("memberId", "member-1"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.update(Database.MEMBERS, "member-1", member)).thenReturn("2-def");
    when(dbService.update(Database.USERS, "user-1", user)).thenReturn("2-ghi");

    memberService.updateMemberStatus("member-1", "1-abc");

    verify(authenticationCacheService, never()).updateCachedVersion(anyString(), any(User.class));
  }

  @Test
  void updateMemberStatus_NullId_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> memberService.updateMemberStatus(null, "1-abc"));
  }

  @Test
  void updateMemberStatus_NotFound_ThrowsNotFound() {
    when(dbService.findById(Database.MEMBERS, "non-existent", Member.class)).thenReturn(null);

    assertThrows(
        NotFoundException.class, () -> memberService.updateMemberStatus("non-existent", "1-abc"));
  }

  @Test
  void getMemberDates_InvalidYear_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> memberService.getMemberDates(0));
    assertThrows(BadRequestException.class, () -> memberService.getMemberDates(-1));
  }

  @Test
  void getMemberDates_NoMembers_ReturnsEmptyList() {
    when(dbService.findAllByQuery(eq(Database.MEMBERS), anyMap(), eq(Member.class)))
        .thenReturn(List.of());

    assertTrue(memberService.getMemberDates(year).isEmpty());
  }

  @Test
  void getMemberDates_ActiveMemberMilestoneBirthday_ReturnsBirthday() {
    String birthdate = (year - 50) + "-05-10"; // turns 50 this year
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setBirthdate(birthdate);

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(1, result.size());
    MemberDateResponseDTO dto = result.getFirst();
    assertEquals("m1", dto.id());
    assertEquals("John Doe", dto.name());
    assertEquals(MemberDateType.BIRTHDAY, dto.type());
    assertEquals(50, dto.anniversary());
    assertEquals(birthdate, dto.date());
    assertEquals(MemberStatus.ACTIVE, dto.status());
  }

  @Test
  void getMemberDates_ActiveMemberDecadeBirthday_ReturnsBirthday() {
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setBirthdate((year - 70) + "-01-01T00:00:00.000Z"); // turns 70 this year

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(1, result.size());
    assertEquals(MemberDateType.BIRTHDAY, result.getFirst().type());
    assertEquals(70, result.getFirst().anniversary());
  }

  @Test
  void getMemberDates_PassiveMemberNonMilestoneBirthday_ReturnsEmpty() {
    Member m = dateMember(MemberStatus.INACTIVE);
    m.setBirthdate((year - 50) + "-05-10"); // turns 50, not a passive milestone

    mockMemberDates(m);

    assertTrue(memberService.getMemberDates(year).isEmpty());
  }

  @Test
  void getMemberDates_PassiveMemberDecadeBirthday_ReturnsBirthday() {
    Member m = dateMember(MemberStatus.INACTIVE);
    m.setBirthdate((year - 80) + "-01-01"); // turns 80 this year

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(1, result.size());
    assertEquals(MemberDateType.BIRTHDAY, result.getFirst().type());
    assertEquals(80, result.getFirst().anniversary());
    assertEquals(MemberStatus.INACTIVE, result.getFirst().status());
  }

  @Test
  void getMemberDates_NonAnniversaryBirthday_ReturnsEmpty() {
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setBirthdate((year - 36) + "-01-01"); // turns 36 this year

    mockMemberDates(m);

    assertTrue(memberService.getMemberDates(year).isEmpty());
  }

  @Test
  void getMemberDates_ActiveMemberHonorAnniversary_ReturnsHonor() {
    String joined = (year - 25) + "-03-15"; // 25 years this year
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setJoined(joined);

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(1, result.size());
    MemberDateResponseDTO dto = result.getFirst();
    assertEquals(MemberDateType.HONOR, dto.type());
    assertEquals(25, dto.anniversary());
    assertEquals(joined, dto.date());
  }

  @Test
  void getMemberDates_PassiveMemberNonMilestoneHonor_ReturnsEmpty() {
    Member m = dateMember(MemberStatus.INACTIVE);
    m.setJoined((year - 10) + "-01-01"); // 10 years, not a passive milestone

    mockMemberDates(m);

    assertTrue(memberService.getMemberDates(year).isEmpty());
  }

  @Test
  void getMemberDates_PassiveMemberMilestoneHonor_ReturnsHonor() {
    Member m = dateMember(MemberStatus.INACTIVE);
    m.setJoined((year - 25) + "-01-01"); // 25 years this year

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(1, result.size());
    assertEquals(MemberDateType.HONOR, result.getFirst().type());
    assertEquals(25, result.getFirst().anniversary());
  }

  @Test
  void getMemberDates_MarriedMemberWeddingAnniversary_ReturnsWedding() {
    String marriedSince = (year - 25) + "-06-01"; // 25 years this year
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setIsMarried(true);
    m.setMarriedSince(marriedSince);

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(1, result.size());
    MemberDateResponseDTO dto = result.getFirst();
    assertEquals(MemberDateType.WEDDING, dto.type());
    assertEquals(25, dto.anniversary());
    assertEquals(marriedSince, dto.date());
  }

  @Test
  void getMemberDates_UnmarriedMemberWithMarriedSince_ReturnsEmpty() {
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setIsMarried(false);
    m.setMarriedSince((year - 25) + "-06-01");

    mockMemberDates(m);

    assertTrue(memberService.getMemberDates(year).isEmpty());
  }

  @Test
  void getMemberDates_MarriedMemberWithoutMarriedSince_ReturnsEmpty() {
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setIsMarried(true);
    m.setMarriedSince(null);

    mockMemberDates(m);

    assertTrue(memberService.getMemberDates(year).isEmpty());
  }

  @Test
  void getMemberDates_MemberWithMultipleDates_ReturnsAll() {
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setBirthdate((year - 50) + "-05-10"); // 50
    m.setJoined((year - 25) + "-03-15"); // 25
    m.setIsMarried(true);
    m.setMarriedSince((year - 25) + "-06-01"); // 25

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(3, result.size());
    assertEquals(
        List.of(MemberDateType.BIRTHDAY, MemberDateType.HONOR, MemberDateType.WEDDING),
        result.stream().map(MemberDateResponseDTO::type).toList());
  }

  @Test
  void getMemberDates_PlainYearDateFormat_ParsesYear() {
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setBirthdate(String.valueOf(year - 50)); // turns 50 this year

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(1, result.size());
    assertEquals(50, result.getFirst().anniversary());
  }

  @Test
  void getMemberDates_MalformedJoined_SkipsOnlyHonor() {
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setBirthdate((year - 50) + "-05-10"); // valid 50th birthday
    m.setJoined("2001-13-01T00:00:00.000Z"); // malformed month

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(1, result.size());
    assertEquals(MemberDateType.BIRTHDAY, result.getFirst().type());
  }

  @Test
  void getMemberDates_MalformedBirthdate_SkipsOnlyBirthday() {
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setBirthdate("1976-13-10"); // malformed month
    m.setJoined((year - 25) + "-03-15"); // valid 25-year honor

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(1, result.size());
    assertEquals(MemberDateType.HONOR, result.getFirst().type());
  }

  @Test
  void getMemberDates_MalformedMarriedSince_SkipsOnlyWedding() {
    Member m = dateMember(MemberStatus.ACTIVE);
    m.setIsMarried(true);
    m.setMarriedSince("not-a-date");
    m.setJoined((year - 25) + "-03-15"); // valid 25-year honor

    mockMemberDates(m);

    List<MemberDateResponseDTO> result = memberService.getMemberDates(year);

    assertEquals(1, result.size());
    assertEquals(MemberDateType.HONOR, result.getFirst().type());
  }

  @Test
  void getMemberPdf_Success_ReturnsPdfAndBuildsContext() throws IOException {
    member.setBirthdate("1990-01-01T00:00:00.000Z");
    member.setJoined("2020");
    member.setIsMarried(true);
    member.setMarriedSince("2000-06-15T00:00:00.000Z");
    member.setRole(Role.SECRETARY);

    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(templateEngine.process(eq("pdf/member/memberPdf"), any(Context.class)))
        .thenReturn("<html>member</html>");

    ByteArrayOutputStream pdfOutput = new ByteArrayOutputStream();
    pdfOutput.write(new byte[] {'%', 'P', 'D', 'F'});
    when(pdfGenerator.generatePdf("<html>member</html>")).thenReturn(pdfOutput);

    ResponseEntity<StreamingResponseBody> response = memberService.getMemberPdf("member-1");

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertEquals("application/pdf", response.getHeaders().getFirst("Content-Type"));
    assertEquals(
        "attachment; filename=\"=?UTF-8?Q?John_Doe.pdf?=\"; filename*=UTF-8''John%20Doe.pdf",
        response.getHeaders().getFirst("Content-Disposition"));

    ByteArrayOutputStream responseBody = new ByteArrayOutputStream();
    response.getBody().writeTo(responseBody);
    assertArrayEquals(pdfOutput.toByteArray(), responseBody.toByteArray());
    verify(pdfGenerator).generatePdf("<html>member</html>");

    ArgumentCaptor<Context> contextCaptor = ArgumentCaptor.forClass(Context.class);
    verify(templateEngine).process(eq("pdf/member/memberPdf"), contextCaptor.capture());

    Context context = contextCaptor.getValue();
    assertEquals("John Doe", context.getVariable("name"));
    assertEquals("123 Street", context.getVariable("address"));
    assertEquals("01.01.1990", context.getVariable("birthdate"));
    assertEquals("Ja", context.getVariable("married"));
    assertEquals("15.06.2000", context.getVariable("weddingDate"));
    assertEquals("john@example.com", context.getVariable("email"));
    assertEquals("123456789", context.getVariable("phone"));
    assertEquals(2020, context.getVariable("joined"));
    assertEquals("Aktiv", context.getVariable("status"));
    assertEquals("Schriftführer", context.getVariable("role"));
  }

  @Test
  void getMemberPdf_UnmarriedMember_ReturnsNeinAndEmptyWeddingDate() throws IOException {
    member.setBirthdate("1990-01-01T00:00:00.000Z");
    member.setIsMarried(false);
    member.setMarriedSince(null);

    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(templateEngine.process(eq("pdf/member/memberPdf"), any(Context.class)))
        .thenReturn("<html>member</html>");
    when(pdfGenerator.generatePdf("<html>member</html>")).thenReturn(new ByteArrayOutputStream());

    ResponseEntity<StreamingResponseBody> response = memberService.getMemberPdf("member-1");
    assertNotNull(response.getBody());
    response.getBody().writeTo(new ByteArrayOutputStream());

    ArgumentCaptor<Context> contextCaptor = ArgumentCaptor.forClass(Context.class);
    verify(templateEngine).process(eq("pdf/member/memberPdf"), contextCaptor.capture());

    Context context = contextCaptor.getValue();
    assertEquals("Nein", context.getVariable("married"));
    assertEquals("", context.getVariable("weddingDate"));
  }

  @Test
  void getMemberPdf_NullJoined_UsesEmptyJoinedValue() throws IOException {
    member.setBirthdate("1990-01-01T00:00:00.000Z");
    member.setJoined(null);
    member.setIsMarried(false);

    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(templateEngine.process(eq("pdf/member/memberPdf"), any(Context.class)))
        .thenReturn("<html>member</html>");
    when(pdfGenerator.generatePdf("<html>member</html>")).thenReturn(new ByteArrayOutputStream());

    ResponseEntity<StreamingResponseBody> response = memberService.getMemberPdf("member-1");
    assertNotNull(response.getBody());
    response.getBody().writeTo(new ByteArrayOutputStream());

    ArgumentCaptor<Context> contextCaptor = ArgumentCaptor.forClass(Context.class);
    verify(templateEngine).process(eq("pdf/member/memberPdf"), contextCaptor.capture());

    assertEquals("", contextCaptor.getValue().getVariable("joined"));
  }

  @Test
  void getMemberPdf_NullOrBlankId_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> memberService.getMemberPdf(null));
    assertThrows(BadRequestException.class, () -> memberService.getMemberPdf(" "));
  }

  @Test
  void getMemberPdf_NotFound_ThrowsNotFound() {
    when(dbService.findById(Database.MEMBERS, "missing", Member.class)).thenReturn(null);

    assertThrows(NotFoundException.class, () -> memberService.getMemberPdf("missing"));
  }

  @Test
  void getMemberPdf_PdfGenerationFailure_PropagatesIOException() throws IOException {
    member.setBirthdate("1990-01-01T00:00:00.000Z");
    member.setIsMarried(false);

    when(dbService.findById(Database.MEMBERS, "member-1", Member.class)).thenReturn(member);
    when(templateEngine.process(eq("pdf/member/memberPdf"), any(Context.class)))
        .thenReturn("<html>member</html>");
    when(pdfGenerator.generatePdf("<html>member</html>"))
        .thenThrow(new IOException("PDF generation failed"));

    ResponseEntity<StreamingResponseBody> response = memberService.getMemberPdf("member-1");

    assertThrows(IOException.class, () -> response.getBody().writeTo(new ByteArrayOutputStream()));
  }

  private Member dateMember(MemberStatus status) {
    Member m = new Member();
    m.setId("m1");
    m.setName("John");
    m.setSurname("Doe");
    m.setStatus(status);
    return m;
  }

  private void mockMemberDates(Member... members) {
    when(dbService.findAllByQuery(eq(Database.MEMBERS), anyMap(), eq(Member.class)))
        .thenReturn(List.of(members));
  }
}
