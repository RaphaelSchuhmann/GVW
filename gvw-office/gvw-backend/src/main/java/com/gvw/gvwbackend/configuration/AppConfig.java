package com.gvw.gvwbackend.configuration;

import com.gvw.gvwbackend.service.JwtService;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.client.support.BasicAuthenticationInterceptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.client.RestTemplate;

/**
 * General Spring application bean configuration.
 *
 * <p>Provides shared application components such as:
 *
 * <ul>
 *   <li>Database HTTP client
 *   <li>Password hashing implementation
 *   <li>JWT service
 * </ul>
 */
@Configuration
public class AppConfig {

  /**
   * Creates the RestTemplate used for CouchDB communication.
   *
   * <p>The client automatically adds HTTP Basic Authentication credentials required by CouchDB.
   */
  @Bean
  @Qualifier("dbRestTemplate")
  public RestTemplate dbRestTemplate(
      @Value("${couchdb.user}") String user, @Value("${couchdb.password}") String password) {
    SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
    requestFactory.setConnectTimeout(Duration.ofSeconds(5));
    requestFactory.setReadTimeout(Duration.ofSeconds(10));

    RestTemplate restTemplate = new RestTemplate(requestFactory);
    restTemplate.getInterceptors().add(new BasicAuthenticationInterceptor(user, password));
    return restTemplate;
  }

  @Bean
  public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
  }

  @Bean
  public JwtService jwtService() {
    return new JwtService();
  }

  @Bean
  public HttpClient httpclient() {
    return HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(5)).build();
  }
}
