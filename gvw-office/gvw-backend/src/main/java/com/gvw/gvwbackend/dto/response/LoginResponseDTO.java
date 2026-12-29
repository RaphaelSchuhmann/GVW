package com.gvw.gvwbackend.dto.response;

import java.time.Instant;

public record LoginResponseDTO(
    String token, Instant lockedUntil) {}
