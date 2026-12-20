package com.gvw.gvwbackend.dto.response;

import com.gvw.gvwbackend.model.MemberStatus;
import com.gvw.gvwbackend.model.helper.MemberDateType;

public record MemberDateResponseDTO(
    String id,
    String name,
    MemberDateType type,
    int anniversary,
    String date,
    MemberStatus status) {}
