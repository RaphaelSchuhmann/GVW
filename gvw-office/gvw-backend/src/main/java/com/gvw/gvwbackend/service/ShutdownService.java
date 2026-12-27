package com.gvw.gvwbackend.service;

import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

/**
 * Forces the application to shut down with a specific exit code.
 *
 * <p>Used for fatal startup errors where the application cannot continue running, for example when
 * required databases cannot be initialized.
 */
@Service
public class ShutdownService {
  private final ApplicationContext context;

  public ShutdownService(ApplicationContext context) {
    this.context = context;
  }

  /**
   * Shuts down the application asynchronously and terminates the JVM with the given exit code.
   *
   * <p>The shutdown runs on a separate thread so callers (for example {@code @PostConstruct}
   * methods) are not blocked while the Spring context closes. If graceful shutdown fails, the JVM
   * is terminated directly with the requested exit code.
   *
   * @param exitCode process exit code passed to {@link System#exit(int)}
   */
  public void forceShutdown(int exitCode) {
    Thread shutdownThread =
        new Thread(
            () -> {
              try {
                int code = SpringApplication.exit(context, () -> exitCode);
                System.exit(code);
              } catch (Exception e) {
                System.exit(exitCode); // fallback
              }
            },
            "spring-force-shutdown");
    shutdownThread.setDaemon(false);
    shutdownThread.start();
  }
}
