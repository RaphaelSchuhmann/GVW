package com.gvw.gvwbackend.model.helper;

import java.util.Arrays;

public enum MemberDateType {
  BIRTHDAY("birthday"),
  WEDDING("wedding"),
  HONOR("honor"),
  UNKNOWN("unknown");

  private final String value;

  MemberDateType(String value) {
    this.value = value;
  }

  /**
   * Parses a string value case-insensitively into a corresponding {@link MemberDateType}. Returns
   * {@link #UNKNOWN} as a default fallback if the string is null or unrecognized.
   *
   * @param s The string value to parse.
   * @return The matching MemberDateType, or UNKNOWN by default.
   */
  public static MemberDateType fromString(String s) {
    if (s == null) return UNKNOWN;
    return Arrays.stream(values())
        .filter(r -> r.value.equalsIgnoreCase(s))
        .findFirst()
        .orElse(UNKNOWN);
  }
}
