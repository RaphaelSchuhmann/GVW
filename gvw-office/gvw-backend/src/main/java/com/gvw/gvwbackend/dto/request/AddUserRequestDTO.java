package com.gvw.gvwbackend.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import java.util.Locale;

public record AddUserRequestDTO(
    @NotBlank String name,
    @NotBlank @Email String email,
    @NotBlank String phone,
    @NotBlank String address,
    @NotBlank String role) {
  public AddUserRequestDTO withNormalizedEmail() {
    String normalized = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    return new AddUserRequestDTO(name, normalized, phone, address, role);
  }
}
