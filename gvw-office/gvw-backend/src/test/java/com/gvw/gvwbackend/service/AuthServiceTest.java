package com.gvw.gvwbackend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.gvw.gvwbackend.dto.request.ChangePasswordRequestDTO;
import com.gvw.gvwbackend.dto.request.LoginRequestDTO;
import com.gvw.gvwbackend.dto.request.TriggerPasswordResetRequestDTO;
import com.gvw.gvwbackend.dto.response.LoginResponseDTO;
import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.exception.ExpiredException;
import com.gvw.gvwbackend.exception.InvalidCredentialsException;
import com.gvw.gvwbackend.exception.NotFoundException;
import com.gvw.gvwbackend.exception.TooManyRequestsException;
import com.gvw.gvwbackend.model.AuthState;
import com.gvw.gvwbackend.model.Role;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.Database;
import com.gvw.gvwbackend.util.HashUtil;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

  @Mock private DbService dbService;

  @Mock private PasswordEncoder passwordEncoder;

  @Mock private JwtService jwtService;

  @Mock private AuthenticationCacheService authenticationCacheService;

  @Mock private UserService userService;

  @Mock private HashUtil hashUtil;

  @Mock private MailService mailService;

  @InjectMocks private AuthService authService;

  private User user;

  @BeforeEach
  void setUp() {
    user = new User();
    user.setId("user-1");
    user.setEmail("test@example.com");
    user.setPassword("encodedPassword");
    user.setRole(Role.MEMBER);
    user.setUserActive(true);
    user.setTokenVersion(0);
  }

  @Test
  void login_Success() {
    LoginRequestDTO request = new LoginRequestDTO("test@example.com", "password");
    AuthState authState =
        AuthState.builder().id("auth-1").userId("user-1").failedLoginAttempts(0).build();
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("email", "test@example.com", "userActive", true), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.findById(Database.AUTH_STATE, "user-1", AuthState.class)).thenReturn(authState);
    when(passwordEncoder.matches("password", "encodedPassword")).thenReturn(true);
    when(jwtService.generateToken("user-1", 0, Map.of("role", "member"))).thenReturn("jwt-token");

    LoginResponseDTO result = authService.login(request);

    assertEquals("jwt-token", result.token());
    assertEquals(0, authState.getFailedLoginAttempts());
    assertNull(authState.getLockUntil());
    verify(dbService).update(Database.AUTH_STATE, "auth-1", authState);
  }

  @Test
  void login_UserNotFound_ThrowsInvalidCredentials() {
    LoginRequestDTO request = new LoginRequestDTO("test@example.com", "password");
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("email", "test@example.com", "userActive", true), "limit", 1),
            User.class))
        .thenReturn(List.of());

    assertThrows(InvalidCredentialsException.class, () -> authService.login(request));
  }

  @Test
  void login_UserWithoutPassword_ThrowsInvalidCredentials() {
    user.setPassword(null);
    LoginRequestDTO request = new LoginRequestDTO("test@example.com", "password");
    AuthState authState =
        AuthState.builder().id("auth-1").userId("user-1").failedLoginAttempts(0).build();
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("email", "test@example.com", "userActive", true), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.findById(Database.AUTH_STATE, "user-1", AuthState.class)).thenReturn(authState);

    assertThrows(InvalidCredentialsException.class, () -> authService.login(request));
    verify(passwordEncoder, never()).matches(anyString(), anyString());
  }

  @Test
  void login_AccountLocked_ThrowsTooManyRequests() {
    AuthState authState =
        AuthState.builder()
            .id("auth-1")
            .userId("user-1")
            .failedLoginAttempts(4)
            .lockUntil(Instant.now().plusSeconds(300))
            .build();
    LoginRequestDTO request = new LoginRequestDTO("test@example.com", "password");
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("email", "test@example.com", "userActive", true), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.findById(Database.AUTH_STATE, "user-1", AuthState.class)).thenReturn(authState);

    assertThrows(TooManyRequestsException.class, () -> authService.login(request));
  }

  @Test
  void login_WrongPassword_IncrementsFailedAttempts() {
    LoginRequestDTO request = new LoginRequestDTO("test@example.com", "wrong");
    AuthState authState =
        AuthState.builder().id("auth-1").userId("user-1").failedLoginAttempts(0).build();
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("email", "test@example.com", "userActive", true), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.findById(Database.AUTH_STATE, "user-1", AuthState.class)).thenReturn(authState);
    when(passwordEncoder.matches("wrong", "encodedPassword")).thenReturn(false);

    assertThrows(InvalidCredentialsException.class, () -> authService.login(request));
    assertEquals(1, authState.getFailedLoginAttempts());
    verify(dbService).update(Database.AUTH_STATE, "auth-1", authState);
  }

  @Test
  void login_FifthFailedAttempt_LocksAccount() {
    LoginRequestDTO request = new LoginRequestDTO("test@example.com", "wrong");
    AuthState authState =
        AuthState.builder().id("auth-1").userId("user-1").failedLoginAttempts(4).build();
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("email", "test@example.com", "userActive", true), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(dbService.findById(Database.AUTH_STATE, "user-1", AuthState.class)).thenReturn(authState);
    when(passwordEncoder.matches("wrong", "encodedPassword")).thenReturn(false);

    assertThrows(TooManyRequestsException.class, () -> authService.login(request));
    assertNotNull(authState.getLockUntil());
    verify(dbService).update(Database.AUTH_STATE, "auth-1", authState);
  }

  @Test
  void autoLogin_Success() {
    when(dbService.findById(Database.USERS, "user-1", User.class)).thenReturn(user);

    String result = authService.autoLogin("user-1");

    assertEquals("test@example.com", result);
  }

  @Test
  void autoLogin_NullId_ThrowsInvalidCredentials() {
    assertThrows(InvalidCredentialsException.class, () -> authService.autoLogin(null));
  }

  @Test
  void autoLogin_BlankId_ThrowsInvalidCredentials() {
    assertThrows(InvalidCredentialsException.class, () -> authService.autoLogin(""));
  }

  @Test
  void autoLogin_UserNotFound_ThrowsInvalidCredentials() {
    assertThrows(InvalidCredentialsException.class, () -> authService.autoLogin("non-existent"));
  }

  @Test
  void logout_Success_IncrementsTokenVersion() {
    when(dbService.findById(Database.USERS, "user-1", User.class)).thenReturn(user);
    when(dbService.update(Database.USERS, "user-1", user)).thenReturn("2-def");

    authService.logout("user-1");

    assertEquals(1, user.getTokenVersion());
    verify(authenticationCacheService).updateCachedVersion("user-1", user);
  }

  @Test
  void logout_NullTokenVersion_TreatedAsZero() {
    user.setTokenVersion(null);
    when(dbService.findById(Database.USERS, "user-1", User.class)).thenReturn(user);
    when(dbService.update(Database.USERS, "user-1", user)).thenReturn("2-def");

    authService.logout("user-1");

    assertEquals(1, user.getTokenVersion());
    verify(authenticationCacheService).updateCachedVersion("user-1", user);
  }

  @Test
  void logout_NullId_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> authService.logout(null));
  }

  @Test
  void logout_BlankId_ThrowsBadRequest() {
    assertThrows(BadRequestException.class, () -> authService.logout("  "));
  }

  @Test
  void triggerPasswordReset_Success() {
    TriggerPasswordResetRequestDTO request = new TriggerPasswordResetRequestDTO("test@example.com");
    AuthState authState =
        AuthState.builder().id("user-1").userId("user-1").passwordResetAttempts(0).build();
    when(userService.resolveEmailToUser("test@example.com", ErrorAction.AUTH)).thenReturn(user);
    when(dbService.findById(Database.AUTH_STATE, "user-1", AuthState.class)).thenReturn(authState);
    when(hashUtil.createHash(anyString())).thenReturn("token-hash");

    authService.triggerPasswordReset(request);

    assertEquals(1, authState.getPasswordResetAttempts());
    assertNotNull(authState.getPasswordResetWindowStart());
    assertEquals("token-hash", user.getPasswordResetToken());
    assertNotNull(user.getPasswordResetExpiresAt());
    verify(dbService).update(Database.AUTH_STATE, "user-1", authState);
    verify(dbService).update(Database.USERS, "user-1", user);
    verify(mailService)
        .sendMail(eq("test@example.com"), anyString(), eq("mail/resetPassword"), anyMap());
  }

  @Test
  void triggerPasswordReset_MixedCaseEmail_LookupUsesLowercase() {
    TriggerPasswordResetRequestDTO request =
        new TriggerPasswordResetRequestDTO("Test@Example.com");
    AuthState authState =
        AuthState.builder().id("user-1").userId("user-1").passwordResetAttempts(0).build();
    when(userService.resolveEmailToUser("test@example.com", ErrorAction.AUTH)).thenReturn(user);
    when(dbService.findById(Database.AUTH_STATE, "user-1", AuthState.class)).thenReturn(authState);
    when(hashUtil.createHash(anyString())).thenReturn("token-hash");

    authService.triggerPasswordReset(request);

    verify(userService).resolveEmailToUser("test@example.com", ErrorAction.AUTH);
    verify(mailService)
        .sendMail(eq("test@example.com"), anyString(), eq("mail/resetPassword"), anyMap());
  }

  @Test
  void triggerPasswordReset_UserNotFound_ReturnsSilentlyWithoutMail() {
    TriggerPasswordResetRequestDTO request =
        new TriggerPasswordResetRequestDTO("unknown@example.com");
    when(userService.resolveEmailToUser("unknown@example.com", ErrorAction.AUTH))
        .thenThrow(new NotFoundException("404"));

    assertDoesNotThrow(() -> authService.triggerPasswordReset(request));
    verify(mailService, never()).sendMail(anyString(), anyString(), anyString(), anyMap());
  }

  @Test
  void triggerPasswordReset_InactiveUser_ReturnsSilentlyWithoutMail() {
    TriggerPasswordResetRequestDTO request = new TriggerPasswordResetRequestDTO("test@example.com");
    user.setUserActive(false);
    when(userService.resolveEmailToUser("test@example.com", ErrorAction.AUTH)).thenReturn(user);

    assertDoesNotThrow(() -> authService.triggerPasswordReset(request));
    verify(mailService, never()).sendMail(anyString(), anyString(), anyString(), anyMap());
    verify(dbService, never()).update(eq(Database.USERS), anyString(), any(User.class));
  }

  @Test
  void triggerPasswordReset_TooManyAttempts_ReturnsSilentlyWithoutMail() {
    TriggerPasswordResetRequestDTO request = new TriggerPasswordResetRequestDTO("test@example.com");
    AuthState authState =
        AuthState.builder()
            .id("user-1")
            .userId("user-1")
            .passwordResetAttempts(3)
            .passwordResetWindowStart(Instant.now())
            .build();
    when(userService.resolveEmailToUser("test@example.com", ErrorAction.AUTH)).thenReturn(user);
    when(dbService.findById(Database.AUTH_STATE, "user-1", AuthState.class)).thenReturn(authState);

    assertDoesNotThrow(() -> authService.triggerPasswordReset(request));
    verify(mailService, never()).sendMail(anyString(), anyString(), anyString(), anyMap());
    verify(dbService, never()).update(eq(Database.USERS), anyString(), any(User.class));
  }

  @Test
  void changePassword_Success() {
    ChangePasswordRequestDTO request = new ChangePasswordRequestDTO("raw-token", "newPassword123");
    AuthState authState =
        AuthState.builder()
            .id("user-1")
            .userId("user-1")
            .failedLoginAttempts(2)
            .lockUntil(Instant.now().plusSeconds(600))
            .passwordResetAttempts(1)
            .passwordResetWindowStart(Instant.now())
            .build();
    user.setPasswordResetToken("token-hash");
    user.setPasswordResetExpiresAt(Instant.now().plusSeconds(600));
    user.setUserActive(true);

    when(hashUtil.createHash("raw-token")).thenReturn("token-hash");
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("passwordResetToken", "token-hash"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));
    when(passwordEncoder.encode("newPassword123")).thenReturn("encoded-new");
    when(dbService.findById(Database.AUTH_STATE, "user-1", AuthState.class)).thenReturn(authState);

    authService.changePassword(request);

    assertNull(user.getPasswordResetToken());
    assertNull(user.getPasswordResetExpiresAt());
    assertEquals("encoded-new", user.getPassword());
    assertEquals(1, user.getTokenVersion());
    verify(dbService).update(Database.USERS, "user-1", user);
    verify(authenticationCacheService).updateCachedVersion("user-1", user);
    assertEquals(0, authState.getFailedLoginAttempts());
    assertNull(authState.getLockUntil());
    assertEquals(0, authState.getPasswordResetAttempts());
    assertNull(authState.getPasswordResetWindowStart());
    verify(dbService).update(Database.AUTH_STATE, "user-1", authState);
  }

  @Test
  void changePassword_UnknownToken_ThrowsNotFound() {
    ChangePasswordRequestDTO request = new ChangePasswordRequestDTO("raw-token", "newPassword123");
    when(hashUtil.createHash("raw-token")).thenReturn("token-hash");
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("passwordResetToken", "token-hash"), "limit", 1),
            User.class))
        .thenReturn(List.of());

    assertThrows(NotFoundException.class, () -> authService.changePassword(request));
  }

  @Test
  void changePassword_ExpiredToken_ThrowsExpired() {
    ChangePasswordRequestDTO request = new ChangePasswordRequestDTO("raw-token", "newPassword123");
    user.setPasswordResetToken("token-hash");
    user.setPasswordResetExpiresAt(Instant.now().minusSeconds(60));

    when(hashUtil.createHash("raw-token")).thenReturn("token-hash");
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("passwordResetToken", "token-hash"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));

    assertThrows(ExpiredException.class, () -> authService.changePassword(request));
  }

  @Test
  void changePassword_InactiveUser_ThrowsExpired() {
    ChangePasswordRequestDTO request = new ChangePasswordRequestDTO("raw-token", "newPassword123");
    user.setPasswordResetToken("token-hash");
    user.setPasswordResetExpiresAt(Instant.now().plusSeconds(600));
    user.setUserActive(false);

    when(hashUtil.createHash("raw-token")).thenReturn("token-hash");
    when(dbService.findByQuery(
            Database.USERS,
            Map.of("selector", Map.of("passwordResetToken", "token-hash"), "limit", 1),
            User.class))
        .thenReturn(List.of(user));

    assertThrows(ExpiredException.class, () -> authService.changePassword(request));
  }

  @Test
  void changePassword_ShortPassword_ThrowsBadRequest() {
    ChangePasswordRequestDTO request = new ChangePasswordRequestDTO("raw-token", "short");

    assertThrows(BadRequestException.class, () -> authService.changePassword(request));
  }
}
