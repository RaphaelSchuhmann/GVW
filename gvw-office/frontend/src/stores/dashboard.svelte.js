/**
 * Svelte store for dashboard data
 */
export const dashboardStore = $state({
    members: [],
    totalEvents: 0,
    upcomingEvents: 0,
    totalScores: 0
});