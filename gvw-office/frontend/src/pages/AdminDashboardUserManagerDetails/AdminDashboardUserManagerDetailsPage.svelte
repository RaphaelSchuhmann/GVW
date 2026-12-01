<script>
    import { viewport } from "../../stores/viewport.svelte";
    import { membersStore } from "../../stores/members.svelte";
    import { route } from "../../services/utils.js";
    import { fetchAndSetRaw, init } from "../../services/filterService.svelte";
    import { user } from "../../stores/user.svelte";
    import { userManagerStore } from "../../stores/userManager.svelte.js";
    import { lastRefresh } from "../../stores/sseStore.svelte.js";
    import { addToast } from "../../stores/toasts.svelte.js";
    import { userExists } from "../../services/userService.svelte.js";

    import AdminDashboardUserManagerDetailsDesktop from "./AdminDashboardUserManagerDetailsDesktop.svelte";
    import AdminDashboardUserManagerDetailsMobile from "./AdminDashboardUserManagerDetailsMobile.svelte";
    import GlobalLoader from "../../components/GlobalLoader.svelte";
    import { untrack } from "svelte";

    const hash = window.location.hash;
    const queryString = hash.split("?")[1];
    const params = new URLSearchParams(queryString);

    const userId = params.get("id");

    let isEditing = $state(params.get("editing") === "true");

    const userData = $derived.by(() => {
        if (!userId) return null;
        return userManagerStore.raw.find(item => item.id === userId) || null;
    });

    let ready = $state(false);

    $effect(() => {
        if (!user.loaded) return;

        if (user.role !== "admin") {
            route("/dashboard");
        }

        if (!userId) {
            route("/admin/userManagement", { resetFilters: false });
            return;
        } else if (membersStore.raw.length === 0) {
            init("userManager");
        } else if (!userData) {
            route("/admin/userManagement", { resetFilters: false });
            return;
        }

        if (userData && !userData.isOrphan) {
            route("/admin/userManagement", { resetFilters: false });
            return;
        }

        ready = true;
    });

    let isDeleting = $state(false);

    $effect(() => {
        const _trigger = lastRefresh.USER;

        if (!untrack(() => ready || isDeleting)) return;

        (async () => {
            const exists = await userExists(userId);
            if (!exists) {
                addToast({
                    title: "Benutzer nicht mehr verfügbar",
                    subTitle: viewport.isMobile ? "" : "Dieser Benutzer wurde gelöscht und ist nicht mehr verfügbar.",
                    type: "error"
                });

                await fetchAndSetRaw();
                await route("/admin/userManagement", { resetFilters: false });
            }
        })();
    });

    function updateIsEditing(val) { isEditing = val; }

    function updateIsDeleting(val) { isDeleting = val; }

    let isLoading = $derived(!userData || !userData.rev || !userId || !ready);
</script>

<GlobalLoader loading={isLoading}>
    {#key userData.rev}
        {#if viewport.isMobile}
            <AdminDashboardUserManagerDetailsMobile {userData} bind:isEditing bind:isDeleting
                                                    onChangeIsEditing={updateIsEditing}
                                                    onChangeIsDeleting={updateIsDeleting} />
        {:else}
            <AdminDashboardUserManagerDetailsDesktop {userData} bind:isEditing bind:isDeleting
                                                     onChangeIsEditing={updateIsEditing}
                                                     onChangeIsDeleting={updateIsDeleting} />
        {/if}
    {/key}
</GlobalLoader>