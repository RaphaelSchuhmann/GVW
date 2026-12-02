<script>
    import { viewport } from "../../stores/viewport.svelte";
    import { membersStore } from "../../stores/members.svelte";
    import { fetchAndSetRaw, init } from "../../services/filterService.svelte";
    import { user } from "../../stores/user.svelte";
    import { lastRefresh } from "../../stores/sseStore.svelte.js";
    import { memberExists } from "../../services/membersService.svelte.js";
    import { addToast } from "../../stores/toasts.svelte.js";
    import { route } from "../../services/utils.js";

    import MemberDetailsDesktop from "./MemberDetailsDesktop.svelte";
    import MemberDetailsMobile from "./MemberDetailsMobile.svelte";
    import GlobalLoader from "../../components/GlobalLoader.svelte";
    import { untrack } from "svelte";

    const hash = window.location.hash;
    const queryString = hash.split("?")[1];
    const params = new URLSearchParams(queryString);

    const memberId = params.get("id");

    let isEditing = $state(params.get("editing") === "true");

    const memberData = $derived.by(() => {
        if (!memberId) return null;
        return membersStore.raw.find(item => item.id === memberId) || null;
    });

    let ready = $state(false);

    $effect(() => {
        if (!user.loaded) return;

        if (user.role !== "admin" && user.role !== "board_member") {
            route("/dashboard");
        }

        if (!memberId) {
            route("/members");
        } else if (membersStore.raw.length === 0) {
            init("members");
        } else if (!memberData) {
            route("/members");
        }

        ready = true;
    });

    let isDeleting = $state(false);

    $effect(() => {
        const _trigger = lastRefresh.MEMBERS;

        if (untrack(() => !ready || isDeleting)) return;

        (async () => {
            const exists = await memberExists(memberId);
            if (!exists) {
                addToast({
                    title: "Mitglied nicht mehr verfügbar",
                    subTitle: viewport.isMobile ? "" : "Dieses Mitglied wurde gelöscht und ist nicht mehr verfügbar.",
                    type: "error"
                });

                await fetchAndSetRaw();
                await route("/members");
            }
        })();
    });

    function updateIsEditing(val) { isEditing = val; }

    function updateIsDeleting(val) { isDeleting = val; }

    let isLoading = $derived(!memberData || !ready || !memberId);
</script>

<GlobalLoader loading={isLoading}>
    {#key memberData.rev}
        {#if viewport.isMobile}
            <MemberDetailsMobile {memberData} bind:isEditing bind:isDeleting onChangeIsEditing={updateIsEditing}
                                 onChangeIsDeleting={updateIsDeleting} />
        {:else}
            <MemberDetailsDesktop {memberData} bind:isEditing bind:isDeleting onChangeIsEditing={updateIsEditing}
                                  onChangeIsDeleting={updateIsDeleting} />
        {/if}
    {/key}
</GlobalLoader>