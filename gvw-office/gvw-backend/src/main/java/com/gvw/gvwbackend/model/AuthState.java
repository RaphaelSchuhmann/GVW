package com.gvw.gvwbackend.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AuthState {
  @JsonProperty("_id")
  private String id;

  @JsonProperty("_rev")
  private String rev;

  private String userId;

  @Builder.Default  private Integer failedLoginAttempts = 0;
  private Instant lockUntil;

  @Builder.Default private Integer passwordResetAttempts = 0;
  private Instant passwordResetWindowStart;

  @Builder.Default
  @JsonProperty("doc_type")
  private final String docType = "authState";
}
