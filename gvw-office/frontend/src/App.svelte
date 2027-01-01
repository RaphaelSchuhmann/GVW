<script>
    import "./app.css";
    import Router from "svelte-spa-router";

    import Login from "./pages/Login/LoginPage.svelte";
    import TriggerPasswordReset from "./pages/TriggerPasswordReset/TriggerPasswordResetPage.svelte";
    import NewPassword from "./pages/NewPassword/NewPasswordPage.svelte";
    import Dashboard from "./pages/Dashboard/DashboardPage.svelte";
    import Members from "./pages/Members/MembersPage.svelte";
    import MemberDetails from "./pages/MemberDetails/MemberDetailsPage.svelte";
    import Events from "./pages/Events/EventsPage.svelte";
    import EventDetails from "./pages/EventDetails/EventDetailsPage.svelte";
    import Library from "./pages/Library/LibraryPage.svelte";
    import LibraryDetails from "./pages/LibraryDetails/LibraryDetailsPage.svelte";
    import Reports from "./pages/Reports/ReportsPage.svelte";
    import ReportDetails from "./pages/ReportDetails/ReportDetailsPage.svelte";
    import AdminDashboard from "./pages/AdminDashboard/AdminDashboardPage.svelte";
    import AdminDashboardReportHub from "./pages/AdminDashboardReportHub/AdminDashboardReportHubPage.svelte";
    import AdminDashboardUserManagement from "./pages/AdminDashboardUserManager/AdminDashboardUserManagerPage.svelte";
    import AdminDashboardUserManagerDetails from "./pages/AdminDashboardUserManagerDetails/AdminDashboardUserManagerDetailsPage.svelte";
    import AdminDashboardDeployments from "./pages/AdminDashboardDeployments/AdminDashboardDeploymentsPage.svelte";
    import AdminDashboardDeploymentDetails from "./pages/AdminDashboardDeploymentDetails/AdminDashboardDeploymentDetailsPage.svelte";
    import HelpCenter from "./pages/HelpCenter/HelpCenterPage.svelte";
    import NotFound from "./pages/NotFound/NotFoundPage.svelte";

    import DowntimeModal from "./components/Modals/DowntimeModal.svelte";

    import { user } from "./stores/user.svelte";
    import { getValue } from "./services/store";
    import { ensureUserData } from "./services/userService.svelte";
    import { initFontLoader } from "./stores/appLoading.svelte.js";
    import { initSettingsSync } from "./services/appSettingsSyncService.svelte.js";
    import { initSSE } from "./services/sse-handler.js";

    const routes = {
        "/": Login,
        "/reset/password": TriggerPasswordReset,
        "/new-password": NewPassword,
        "/dashboard": Dashboard,
        "/members": Members,
        "/members/details": MemberDetails,
        "/events": Events,
        "/events/details": EventDetails,
        "/reports": Reports,
        "/reports/details": ReportDetails,
        "/library": Library,
        "/library/details": LibraryDetails,
        "/admin/overview": AdminDashboard,
        "/admin/reportHub": AdminDashboardReportHub,
        "/admin/userManagement": AdminDashboardUserManagement,
        "/admin/userManagement/details": AdminDashboardUserManagerDetails,
        "/admin/deployments": AdminDashboardDeployments,
        "/admin/deployment/details": AdminDashboardDeploymentDetails,
        "/help": HelpCenter,
        "*": NotFound
    };

    $effect(() => {
        initFontLoader();
        initSettingsSync();

        if (!user.loaded && getValue("authToken")) {
            ensureUserData();
        }

        if (user.loaded) {
            initSSE();
        }
    });
</script>

<DowntimeModal />

<Router {routes} />