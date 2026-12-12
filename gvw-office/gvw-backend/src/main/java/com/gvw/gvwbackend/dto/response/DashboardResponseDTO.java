package com.gvw.gvwbackend.dto.response;

import java.util.List;
import java.util.Map;

public record DashboardResponseDTO(
    List<DashboardMemberSummaryDTO> members,
    int totalEvents,
    long upcomingEvents,
    int totalScores) {}
