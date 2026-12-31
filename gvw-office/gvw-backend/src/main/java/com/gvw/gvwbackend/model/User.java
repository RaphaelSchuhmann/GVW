package com.gvw.gvwbackend.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "password")
@EqualsAndHashCode(exclude = "password")
@JsonInclude(JsonInclude.Include.NON_NULL)
public class User {
  @JsonProperty("_id")
  private String id;

  @JsonProperty("_rev")
  private String rev;

  private String email;
  private String name;
  private String password;
  private String phone;
  private String address;

  private Role role;
  private String memberId;

  private Boolean userActive;

  @Builder.Default private Integer tokenVersion = 0;

  private String passwordResetToken;
  private Instant passwordResetExpiresAt;

  @Builder.Default private final String type = "user";

  /**
   * Increments the token version, treating a missing (legacy) version as 0.
   *
   * <p>Used to invalidate all previously issued JWTs for this user.
   */
  public void incrementTokenVersion() {
    this.tokenVersion = (this.tokenVersion == null ? 0 : this.tokenVersion) + 1;
  }
}
