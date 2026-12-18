package com.gvw.gvwbackend.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import java.util.Locale;

public record UpdateUserAdminRequestDTO(
    @NotBlank String id,
    @NotBlank String rev,
    @NotBlank String name,
    @NotBlank @Email String email,
    @NotBlank String phone,
    @NotBlank String address,
    @NotBlank String role) {
  public UpdateUserAdminRequestDTO withNormalizedEmail() {
    String normalized = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    return new UpdateUserAdminRequestDTO(id, rev, name, normalized, phone, address, role);
  }
}
