package com.gvw.gvwbackend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.gvw.gvwbackend.exception.InvalidCredentialsException;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.AuthCacheState;
import com.gvw.gvwbackend.model.helper.Database;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AuthenticationCacheServiceTest {

  @Mock private DbService dbService;

  @InjectMocks private AuthenticationCacheService authenticationCacheService;

  private User user;

  @BeforeEach
  void setUp() {
    user = new User();
    user.setId("user-1");
    user.setTokenVersion(3);
    user.setUserActive(true);
  }

  @Test
  void getAuthState_LoadsFromDbAndCaches() {
    when(dbService.findById(Database.USERS, "user-1", User.class)).thenReturn(user);

    AuthCacheState first = authenticationCacheService.getAuthState("user-1");
    AuthCacheState second = authenticationCacheService.getAuthState("user-1");

    assertEquals(new AuthCacheState(3, true), first);
    assertEquals(first, second);
    verify(dbService, times(1)).findById(Database.USERS, "user-1", User.class);
  }

  @Test
  void getAuthState_NullTokenVersion_NormalizedToZero() {
    user.setTokenVersion(null);
    when(dbService.findById(Database.USERS, "user-1", User.class)).thenReturn(user);

    assertEquals(new AuthCacheState(0, true), authenticationCacheService.getAuthState("user-1"));
  }

  @Test
  void getAuthState_NullUserId_ThrowsInvalidCredentials() {
    assertThrows(
        InvalidCredentialsException.class, () -> authenticationCacheService.getAuthState(null));
  }

  @Test
  void getAuthState_BlankUserId_ThrowsInvalidCredentials() {
    assertThrows(
        InvalidCredentialsException.class, () -> authenticationCacheService.getAuthState("  "));
  }

  @Test
  void getAuthState_UserNotFound_PropagatesException() {
    when(dbService.findById(Database.USERS, "user-1", User.class)).thenReturn(null);

    assertThrows(
        NullPointerException.class, () -> authenticationCacheService.getAuthState("user-1"));
  }

  @Test
  void updateCachedVersion_PrimesCache_NoDbLookup() {
    authenticationCacheService.updateCachedVersion("user-1", new AuthCacheState(7, true));

    assertEquals(new AuthCacheState(7, true), authenticationCacheService.getAuthState("user-1"));

    verifyNoInteractions(dbService);
  }

  @Test
  void updateCachedVersion_UserOverload_CachesVersionAndActiveFlag() {
    user.setTokenVersion(4);
    user.setUserActive(false);

    authenticationCacheService.updateCachedVersion("user-1", user);

    assertEquals(new AuthCacheState(4, false), authenticationCacheService.getAuthState("user-1"));
    verifyNoInteractions(dbService);
  }

  @Test
  void updateCachedVersion_KeepsHighestVersion_TakesLatestActiveFlag() {
    authenticationCacheService.updateCachedVersion("user-1", new AuthCacheState(5, true));
    authenticationCacheService.updateCachedVersion("user-1", new AuthCacheState(3, false));

    assertEquals(new AuthCacheState(5, false), authenticationCacheService.getAuthState("user-1"));
  }

  @Test
  void updateCachedVersion_NullUserId_ThrowsIllegalArgumentException() {
    assertThrows(
        IllegalArgumentException.class,
        () -> authenticationCacheService.updateCachedVersion(null, new AuthCacheState(1, true)));
  }

  @Test
  void updateCachedVersion_BlankUserId_ThrowsIllegalArgumentException() {
    assertThrows(
        IllegalArgumentException.class,
        () -> authenticationCacheService.updateCachedVersion("  ", new AuthCacheState(1, true)));
  }

  @Test
  void updateCachedVersion_NullState_ThrowsIllegalArgumentException() {
    assertThrows(
        IllegalArgumentException.class,
        () -> authenticationCacheService.updateCachedVersion("user-1", (AuthCacheState) null));
  }

  @Test
  void updateCachedVersion_NullVersion_ThrowsIllegalArgumentException() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            authenticationCacheService.updateCachedVersion(
                "user-1", new AuthCacheState(null, true)));
  }

  @Test
  void removeEntry_ForcesDbReload() {
    authenticationCacheService.updateCachedVersion("user-1", new AuthCacheState(7, true));
    when(dbService.findById(Database.USERS, "user-1", User.class)).thenReturn(user);

    authenticationCacheService.removeEntry("user-1");

    assertEquals(new AuthCacheState(3, true), authenticationCacheService.getAuthState("user-1"));
    verify(dbService, times(1)).findById(Database.USERS, "user-1", User.class);
  }

  @Test
  void removeEntry_UnknownUser_NoError() {
    assertDoesNotThrow(() -> authenticationCacheService.removeEntry("unknown-user"));
  }

  @Test
  void removeEntry_NullUserId_ThrowsInvalidCredentials() {
    assertThrows(
        InvalidCredentialsException.class, () -> authenticationCacheService.removeEntry(null));
  }

  @Test
  void removeEntry_BlankUserId_ThrowsInvalidCredentials() {
    assertThrows(
        InvalidCredentialsException.class, () -> authenticationCacheService.removeEntry("  "));
  }
}
