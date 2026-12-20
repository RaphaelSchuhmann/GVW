package com.gvw.gvwbackend.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

public enum MemberStatus {
  ACTIVE("active"),
  INACTIVE("inactive");

  private final String value;

  MemberStatus(String value) {
    this.value = value;
  }

  @JsonValue
  public String getValue() {
    return value;
  }

  /**
   * Parses a string value case-insensitively into a corresponding {@link MemberStatus}. Returns
   * {@link #INACTIVE} as a default fallback if the string is null or unrecognized.
   *
   * @param s The string value to parse.
   * @return The matching MemberStatus, or INACTIVE by default.
   */
  @JsonCreator
  public static MemberStatus fromString(String s) {
    if (s == null) return INACTIVE;
    return Arrays.stream(values())
        .filter(r -> r.value.equalsIgnoreCase(s))
        .findFirst()
        .orElse(INACTIVE);
  }
}
