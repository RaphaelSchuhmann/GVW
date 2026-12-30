package com.gvw.gvwbackend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.gvw.gvwbackend.dto.request.LoginRequestDTO;
import com.gvw.gvwbackend.dto.response.LoginResponseDTO;
import com.gvw.gvwbackend.exception.BadRequestException;
import com.gvw.gvwbackend.exception.InvalidCredentialsException;
import com.gvw.gvwbackend.exception.TooManyRequestsException;
import com.gvw.gvwbackend.model.AuthState;
import com.gvw.gvwbackend.model.Role;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.Database;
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
  void generatePassword_Success() {
    String password = AuthService.generatePassword(3, 2);

    assertNotNull(password);
    assertFalse(password.isEmpty());
  }

  @Test
  void generatePassword_TooManyWords_ThrowsIndexOutOfBounds() {
    assertThrows(IndexOutOfBoundsException.class, () -> AuthService.generatePassword(10000, 2));
  }

  @Test
  void generatePassword_TooManyNumbers_ThrowsIndexOutOfBounds() {
    assertThrows(IndexOutOfBoundsException.class, () -> AuthService.generatePassword(3, 20));
  }
}
