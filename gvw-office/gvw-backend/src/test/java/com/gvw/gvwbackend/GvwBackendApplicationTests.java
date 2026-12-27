package com.gvw.gvwbackend;

import com.gvw.gvwbackend.service.DbService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(
    properties = {
      "ALLOWED_ORIGINS=http://localhost:5173",
      "GVW_MAIL_USERNAME=test@example.com",
      "GVW_MAIL_PASSWORD=123test",
      "GVW_PORT=3500",
      "GVW_DB_USERNAME=test",
      "GVW_DB_PASSWORD=test",
      "GVW_JWT_SECRET=12345678901234567890123456789012",
      "GVW_INTERNAL_API_TOKEN=test-token",
      "GVW_DEPLOYMENT_BRANCH=main"
    })
class GvwBackendApplicationTests {

  // DbService's @PostConstruct verifies/creates CouchDB databases and shuts down the JVM on
  // failure, which must not run in tests.
  @MockitoBean private DbService dbService;

  @Test
  void contextLoads() {}
}
