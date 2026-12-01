<script>
    import { viewport } from "../../stores/viewport.svelte";
    import { ensureUserData } from "../../services/userService.svelte";
    import { fetchAndSetRaw, init } from "../../services/filterService.svelte";
    import { auth } from "../../stores/auth.svelte";
    import { lastRefresh } from "../../stores/sseStore.svelte.js";
    import { untrack } from "svelte";
    import { user } from "../../stores/user.svelte.js";
    import { push } from "svelte-spa-router";

    import ReportsDesktop from "./ReportsDesktop.svelte";
    import ReportsMobile from "./ReportsMobile.svelte";
    import GlobalLoader from "../../components/GlobalLoader.svelte";

    let ready = $state(false);

    $effect(() => {
        if (!auth.token) return;

        (async () => {
            if (user.role !== "admin" && user.role !== "board_member" && user.role !== "secretary") {
                await push("/dashboard");
                return;
            }

            await ensureUserData();
            await init("reports");
            ready = true;
        })();
    });

    $effect(() => {
        const _trigger = lastRefresh.REPORTS;

        if (!untrack(() => ready)) return;

        untrack(() => {
            fetchAndSetRaw();
        });
    })
</script>

<GlobalLoader loading={!ready}>
    {#if viewport.width < 800}
        <ReportsMobile />
    {:else}
        <ReportsDesktop />
    {/if}
</GlobalLoader>
