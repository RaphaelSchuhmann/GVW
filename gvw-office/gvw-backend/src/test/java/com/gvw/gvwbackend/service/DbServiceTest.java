package com.gvw.gvwbackend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.gvw.gvwbackend.exception.ConflictException;
import com.gvw.gvwbackend.exception.DatabaseConnectionException;
import com.gvw.gvwbackend.exception.DatabaseMappingException;
import com.gvw.gvwbackend.model.helper.Database;
import java.net.ConnectException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class DbServiceTest {

  @Mock private RestTemplate restTemplate;

  @Mock private ShutdownService shutdownService;

  @Spy private ObjectMapper objectMapper = tools.jackson.databind.json.JsonMapper.builder().build();

  @InjectMocks private DbService dbService;

  private static final String BASE_URL = "http://localhost:5984";

  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(dbService, "baseUrl", BASE_URL);
  }

  @Test
  void insert_Success() {
    Map<String, Object> doc = Map.of("test", "value");
    Map<String, Object> response = Map.of("ok", true, "id", "doc-1", "rev", "1-abc");
    when(restTemplate.postForObject(eq(BASE_URL + "/users"), eq(doc), eq(Map.class)))
        .thenReturn(response);

    assertDoesNotThrow(() -> dbService.insert(Database.USERS, doc));
  }

  @Test
  void insert_ResponseNotOk_ThrowsRuntimeException() {
    Map<String, Object> doc = Map.of("test", "value");
    Map<String, Object> response = Map.of("ok", false);
    when(restTemplate.postForObject(eq(BASE_URL + "/users"), eq(doc), eq(Map.class)))
        .thenReturn(response);

    assertThrows(RuntimeException.class, () -> dbService.insert(Database.USERS, doc));
  }

  @Test
  void insert_ConnectionRefused_ThrowsDatabaseConnectionException() {
    Map<String, Object> doc = Map.of("test", "value");
    ResourceAccessException ex =
        new ResourceAccessException("Connection refused", new ConnectException());
    when(restTemplate.postForObject(eq(BASE_URL + "/users"), eq(doc), eq(Map.class))).thenThrow(ex);

    assertThrows(DatabaseConnectionException.class, () -> dbService.insert(Database.USERS, doc));
  }

  @Test
  void update_Success() {
    Map<String, Object> doc = Map.of("_id", "doc-1", "_rev", "1-abc", "test", "value");
    ResponseEntity<Map> response = ResponseEntity.ok(Map.of("ok", true, "rev", "2-def"));
    when(restTemplate.exchange(
            eq(BASE_URL + "/users/doc-1"),
            eq(HttpMethod.PUT),
            any(HttpEntity.class),
            eq(Map.class)))
        .thenReturn(response);

    String result = dbService.update(Database.USERS, "doc-1", doc);

    assertEquals("2-def", result);
  }

  @Test
  void update_Conflict_ThrowsConflictException() {
    Map<String, Object> doc = Map.of("_id", "doc-1", "_rev", "1-abc", "test", "value");
    when(restTemplate.exchange(
            eq(BASE_URL + "/users/doc-1"),
            eq(HttpMethod.PUT),
            any(HttpEntity.class),
            eq(Map.class)))
        .thenThrow(
            HttpClientErrorException.create(
                HttpStatus.CONFLICT, "Conflict", HttpHeaders.EMPTY, null, null));

    assertThrows(ConflictException.class, () -> dbService.update(Database.USERS, "doc-1", doc));
  }

  @Test
  void update_EmptyBody_ThrowsDatabaseConnectionException() {
    Map<String, Object> doc = Map.of("_id", "doc-1", "_rev", "1-abc", "test", "value");
    ResponseEntity<Map> response = ResponseEntity.ok(null);
    when(restTemplate.exchange(
            eq(BASE_URL + "/users/doc-1"),
            eq(HttpMethod.PUT),
            any(HttpEntity.class),
            eq(Map.class)))
        .thenReturn(response);

    assertThrows(
        DatabaseConnectionException.class, () -> dbService.update(Database.USERS, "doc-1", doc));
  }

  @Test
  void delete_Success() {
    Map<String, Object> response = Map.of("ok", true);
    when(restTemplate.exchange(
            eq(BASE_URL + "/users/doc-1?rev=1-abc"),
            eq(HttpMethod.DELETE),
            isNull(),
            eq(Map.class)))
        .thenReturn(ResponseEntity.ok(response));

    assertDoesNotThrow(() -> dbService.delete(Database.USERS, "doc-1", "1-abc"));
  }

  @Test
  void delete_ResponseNotOk_ThrowsRuntimeException() {
    Map<String, Object> response = Map.of("ok", false);
    when(restTemplate.exchange(
            eq(BASE_URL + "/users/doc-1?rev=1-abc"),
            eq(HttpMethod.DELETE),
            isNull(),
            eq(Map.class)))
        .thenReturn(ResponseEntity.ok(response));

    assertThrows(RuntimeException.class, () -> dbService.delete(Database.USERS, "doc-1", "1-abc"));
  }

  @Test
  void findAll_Success() {
    Map<String, Object> response =
        Map.of(
            "rows",
            List.of(
                Map.of("doc", Map.of("_id", "doc-1", "test", "value1")),
                Map.of("doc", Map.of("_id", "doc-2", "test", "value2"))));
    when(restTemplate.getForObject(
            eq(BASE_URL + "/users/_all_docs?include_docs=true"), eq(Map.class)))
        .thenReturn(response);

    List<Map> result = dbService.findAll(Database.USERS, Map.class);

    assertEquals(2, result.size());
  }

  @Test
  void findAll_EmptyRows_ReturnsEmptyList() {
    Map<String, Object> response = Map.of("rows", List.of());
    when(restTemplate.getForObject(
            eq(BASE_URL + "/users/_all_docs?include_docs=true"), eq(Map.class)))
        .thenReturn(response);

    List<Map> result = dbService.findAll(Database.USERS, Map.class);

    assertTrue(result.isEmpty());
  }

  @Test
  void findById_Success() {
    String json = "{\"_id\":\"doc-1\",\"test\":\"value\"}";
    Map<String, Object> expectedMap = Map.of("_id", "doc-1", "test", "value");
    when(restTemplate.getForObject(eq(BASE_URL + "/users/doc-1"), eq(String.class)))
        .thenReturn(json);
    doReturn(expectedMap).when(objectMapper).readValue(eq(json), eq(Map.class));

    Map<String, Object> result = dbService.findById(Database.USERS, "doc-1", Map.class);

    assertEquals("doc-1", result.get("_id"));
    assertEquals("value", result.get("test"));
  }

  @Test
  void findById_NotFound_ReturnsNull() {
    when(restTemplate.getForObject(eq(BASE_URL + "/users/doc-1"), eq(String.class)))
        .thenReturn(null);

    Map<String, Object> result = dbService.findById(Database.USERS, "doc-1", Map.class);

    assertNull(result);
  }

  @Test
  void findById_InvalidJson_ThrowsDatabaseMappingException() {
    String json = "invalid json";
    when(restTemplate.getForObject(eq(BASE_URL + "/users/doc-1"), eq(String.class)))
        .thenReturn(json);
    doThrow(new RuntimeException("JSON parsing error"))
        .when(objectMapper)
        .readValue(eq(json), eq(Map.class));

    assertThrows(
        DatabaseMappingException.class,
        () -> dbService.findById(Database.USERS, "doc-1", Map.class));
  }

  @Test
  void findByQuery_Success() {
    Map<String, Object> query = Map.of("selector", Map.of("test", "value"));
    String json = "{\"docs\":[{\"_id\":\"doc-1\",\"test\":\"value1\"}]}";
    Map<String, Object> responseMap =
        Map.of("docs", List.of(Map.of("_id", "doc-1", "test", "value1")));
    Map<String, Object> docMap = Map.of("_id", "doc-1", "test", "value1");
    when(restTemplate.postForObject(eq(BASE_URL + "/users/_find"), eq(query), eq(String.class)))
        .thenReturn(json);
    doReturn(responseMap)
        .when(objectMapper)
        .readValue(eq(json), any(tools.jackson.core.type.TypeReference.class));
    doReturn(docMap).when(objectMapper).convertValue(eq(docMap), eq(Map.class));

    List<Map> result = dbService.findByQuery(Database.USERS, query, Map.class);

    assertEquals(1, result.size());
    assertEquals("doc-1", result.get(0).get("_id"));
  }

  @Test
  void findAllByQuery_SetsLimitToDocumentCount() {
    Map<String, Object> query = Map.of("selector", Map.of("test", "value"));
    Map<String, Object> expectedQuery = Map.of("selector", Map.of("test", "value"), "limit", 42L);

    when(restTemplate.getForObject(eq(BASE_URL + "/users"), eq(Map.class)))
        .thenReturn(Map.of("doc_count", 42));

    String json = "{\"docs\":[]}";
    when(restTemplate.postForObject(
            eq(BASE_URL + "/users/_find"), eq(expectedQuery), eq(String.class)))
        .thenReturn(json);
    doReturn(Map.of("docs", List.of()))
        .when(objectMapper)
        .readValue(eq(json), any(tools.jackson.core.type.TypeReference.class));

    List<Map> result = dbService.findAllByQuery(Database.USERS, query, Map.class);

    assertTrue(result.isEmpty());
    verify(restTemplate)
        .postForObject(eq(BASE_URL + "/users/_find"), eq(expectedQuery), eq(String.class));
  }

  @Test
  void findByQuery_EmptyResponse_ReturnsEmptyList() {
    Map<String, Object> query = Map.of("selector", Map.of("test", "value"));
    when(restTemplate.postForObject(eq(BASE_URL + "/users/_find"), eq(query), eq(String.class)))
        .thenReturn(null);

    List<Map> result = dbService.findByQuery(Database.USERS, query, Map.class);

    assertTrue(result.isEmpty());
  }

  @Test
  void findByQuery_InvalidJson_ThrowsDatabaseMappingException() {
    Map<String, Object> query = Map.of("selector", Map.of("test", "value"));
    when(restTemplate.postForObject(eq(BASE_URL + "/users/_find"), eq(query), eq(String.class)))
        .thenReturn("invalid json");

    assertThrows(
        DatabaseMappingException.class,
        () -> dbService.findByQuery(Database.USERS, query, Map.class));
  }

  @Test
  void initialize_AllDatabasesExist_DoesNotCreateAny() {
    when(restTemplate.exchange(anyString(), eq(HttpMethod.HEAD), isNull(), eq(Void.class)))
        .thenReturn(ResponseEntity.ok().build());

    ReflectionTestUtils.invokeMethod(dbService, "initialize");

    verify(restTemplate, times(Database.values().length))
        .exchange(anyString(), eq(HttpMethod.HEAD), isNull(), eq(Void.class));
    verify(restTemplate, never())
        .exchange(anyString(), eq(HttpMethod.PUT), isNull(), eq(Void.class));
    verifyNoInteractions(shutdownService);
  }

  @Test
  void initialize_MissingDatabase_CreatesIt() {
    String missingUrl = BASE_URL + "/" + Database.MEMBERS.getDatabaseName();

    when(restTemplate.exchange(anyString(), eq(HttpMethod.HEAD), isNull(), eq(Void.class)))
        .thenReturn(ResponseEntity.ok().build());
    when(restTemplate.exchange(eq(missingUrl), eq(HttpMethod.HEAD), isNull(), eq(Void.class)))
        .thenThrow(notFound());
    when(restTemplate.exchange(eq(missingUrl), eq(HttpMethod.PUT), isNull(), eq(Void.class)))
        .thenReturn(ResponseEntity.ok().build());

    ReflectionTestUtils.invokeMethod(dbService, "initialize");

    verify(restTemplate).exchange(eq(missingUrl), eq(HttpMethod.PUT), isNull(), eq(Void.class));
    verifyNoInteractions(shutdownService);
  }

  @Test
  void initialize_DatabaseCheckFails_ShutsDownAndStops() {
    when(restTemplate.exchange(anyString(), eq(HttpMethod.HEAD), isNull(), eq(Void.class)))
        .thenThrow(new ResourceAccessException("Connection refused", new ConnectException()));

    ReflectionTestUtils.invokeMethod(dbService, "initialize");

    verify(shutdownService).forceShutdown(1);
    verify(restTemplate, times(1))
        .exchange(anyString(), eq(HttpMethod.HEAD), isNull(), eq(Void.class));
  }

  @Test
  void initialize_CreateDatabaseFails_ShutsDown() {
    String url = BASE_URL + "/" + Database.USERS.getDatabaseName();

    when(restTemplate.exchange(eq(url), eq(HttpMethod.HEAD), isNull(), eq(Void.class)))
        .thenThrow(notFound());
    when(restTemplate.exchange(eq(url), eq(HttpMethod.PUT), isNull(), eq(Void.class)))
        .thenThrow(new ResourceAccessException("Connection refused", new ConnectException()));

    ReflectionTestUtils.invokeMethod(dbService, "initialize");

    verify(shutdownService).forceShutdown(1);
  }

  @Test
  void initialize_CreateDatabaseFailsButExists_DoesNotShutDown() {
    String url = BASE_URL + "/" + Database.USERS.getDatabaseName();

    when(restTemplate.exchange(anyString(), eq(HttpMethod.HEAD), isNull(), eq(Void.class)))
        .thenReturn(ResponseEntity.ok().build());
    when(restTemplate.exchange(eq(url), eq(HttpMethod.HEAD), isNull(), eq(Void.class)))
        .thenThrow(notFound())
        .thenReturn(ResponseEntity.ok().build());
    when(restTemplate.exchange(eq(url), eq(HttpMethod.PUT), isNull(), eq(Void.class)))
        .thenThrow(new ResourceAccessException("Connection refused", new ConnectException()));

    ReflectionTestUtils.invokeMethod(dbService, "initialize");

    verify(restTemplate, times(2))
        .exchange(eq(url), eq(HttpMethod.HEAD), isNull(), eq(Void.class));
    verifyNoInteractions(shutdownService);
  }

  private static HttpClientErrorException.NotFound notFound() {
    return (HttpClientErrorException.NotFound)
        HttpClientErrorException.create(
            HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY, null, null);
  }

  @Test
  void isConnectionRefused_ConnectException_ReturnsTrue() {
    ConnectException ex = new ConnectException("Connection refused");
    DbService dbServiceSpy = spy(dbService);

    boolean result = dbServiceSpy.isConnectionRefused(ex);

    assertTrue(result);
  }

  @Test
  void isConnectionRefused_NoConnectException_ReturnsFalse() {
    RuntimeException ex = new RuntimeException("Other error");
    DbService dbServiceSpy = spy(dbService);

    boolean result = dbServiceSpy.isConnectionRefused(ex);

    assertFalse(result);
  }
}
