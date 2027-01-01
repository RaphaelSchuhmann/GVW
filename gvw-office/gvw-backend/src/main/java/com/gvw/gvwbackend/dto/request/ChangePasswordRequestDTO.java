package com.gvw.gvwbackend.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record ChangePasswordRequestDTO(
    @NotNull @NotBlank String resetToken, @NotNull @NotBlank String password) {}
