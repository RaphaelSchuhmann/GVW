package com.gvw.gvwbackend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.gvw.gvwbackend.exception.InvalidCredentialsException;
import com.gvw.gvwbackend.model.User;
import com.gvw.gvwbackend.model.helper.Database;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TokenVersionServiceTest {

  @Mock private DbService dbService;

  @InjectMocks private TokenVersionService tokenVersionService;

  private User user;

  @BeforeEach
  void setUp() {
    user = new User();
    user.setId("user-1");
    user.setTokenVersion(3);
  }

  @Test
  void getCurrentVersion_LoadsFromDbAndCaches() {
    when(dbService.findById(Database.USERS, "user-1", User.class)).thenReturn(user);

    assertEquals(3, tokenVersionService.getCurrentVersion("user-1"));
    assertEquals(3, tokenVersionService.getCurrentVersion("user-1"));

    verify(dbService, times(1)).findById(Database.USERS, "user-1", User.class);
  }

  @Test
  void getCurrentVersion_NullUserId_ThrowsInvalidCredentials() {
    assertThrows(
        InvalidCredentialsException.class, () -> tokenVersionService.getCurrentVersion(null));
  }

  @Test
  void getCurrentVersion_BlankUserId_ThrowsInvalidCredentials() {
    assertThrows(
        InvalidCredentialsException.class, () -> tokenVersionService.getCurrentVersion("  "));
  }

  @Test
  void getCurrentVersion_UserNotFound_PropagatesException() {
    when(dbService.findById(Database.USERS, "user-1", User.class)).thenReturn(null);

    assertThrows(NullPointerException.class, () -> tokenVersionService.getCurrentVersion("user-1"));
  }

  @Test
  void updateCachedVersion_PrimesCache_NoDbLookup() {
    tokenVersionService.updateCachedVersion("user-1", 7);

    assertEquals(7, tokenVersionService.getCurrentVersion("user-1"));

    verifyNoInteractions(dbService);
  }

  @Test
  void updateCachedVersion_KeepsHighestVersion() {
    tokenVersionService.updateCachedVersion("user-1", 5);
    tokenVersionService.updateCachedVersion("user-1", 3);

    assertEquals(5, tokenVersionService.getCurrentVersion("user-1"));
  }

  @Test
  void updateCachedVersion_NullUserId_ThrowsIllegalArgumentException() {
    assertThrows(
        IllegalArgumentException.class, () -> tokenVersionService.updateCachedVersion(null, 1));
  }

  @Test
  void updateCachedVersion_BlankUserId_ThrowsIllegalArgumentException() {
    assertThrows(
        IllegalArgumentException.class, () -> tokenVersionService.updateCachedVersion("  ", 1));
  }

  @Test
  void updateCachedVersion_NullVersion_ThrowsIllegalArgumentException() {
    assertThrows(
        IllegalArgumentException.class,
        () -> tokenVersionService.updateCachedVersion("user-1", null));
  }
}
