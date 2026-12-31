package com.gvw.gvwbackend.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record TriggerPasswordResetRequestDTO(@NotNull @Size(max = 320) String email) {}
