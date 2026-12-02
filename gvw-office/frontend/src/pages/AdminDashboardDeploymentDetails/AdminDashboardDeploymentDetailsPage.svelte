<script>
    import { viewport } from "../../stores/viewport.svelte";
    import { route } from "../../services/utils.js";
    import { fetchAndSetRaw } from "../../services/filterService.svelte";
    import { user } from "../../stores/user.svelte";
    import { lastRefresh } from "../../stores/sseStore.svelte.js";
    import { addToast } from "../../stores/toasts.svelte.js";
    import {
        deploymentExists,
        getFullDeployment
    } from "../../services/deploymentService.svelte.js";

    import AdminDashboardDeploymentDetailsDesktop from "./AdminDashboardDeploymentDetailsDesktop.svelte";
    import GlobalLoader from "../../components/GlobalLoader.svelte";
    import { untrack } from "svelte";

    const hash = window.location.hash;
    const queryString = hash.split("?")[1];
    const params = new URLSearchParams(queryString);

    const deploymentId = params.get("id");
    let isEditing = $state(params.get("editing") === "true");

    let deploymentData = $state({ rev: "" });
    let ready = $state(false);

    $effect(() => {
        if (!user.loaded || ready) return;

        if (user.role !== "admin") {
            route("/dashboard");
            return;
        }

        if (viewport.isMobile) {
            route("/admin/deployments", { resetFilters: false });
            return;
        }

        async function loadDeployment() {
            if (!deploymentId) {
                await route("/admin/deployments", { resetFilters: false });
                return;
            }

            ready = false;

            const result = await getFullDeployment(deploymentId);

            if (!result) {
                await route("/admin/deployments", { resetFilters: false });
                return;
            }

            deploymentData = result;
            deploymentUpdates = result.updates;
            ready = true;
        }

        loadDeployment();
    });

    let isDeleting = $state(false);

    $effect(() => {
        const _trigger = lastRefresh.DEPLOYMENTS;

        if (!ready || untrack(() => isDeleting)) return;

        (async () => {
            const exists = await deploymentExists(deploymentId);
            if (!exists) {
                addToast({
                    title: "Deployment nicht mehr verfügbar",
                    subTitle: viewport.isMobile ? "" : "Dieses Deployment wurde gelöscht und ist nicht mehr verfügbar.",
                    type: "error"
                });

                await fetchAndSetRaw();
                await route("/admin/deployments", { resetFilters: false });
            } else if (!isEditing) {
                const refreshed = await getFullDeployment(deploymentId);
                if (refreshed) {
                    deploymentData = refreshed;
                    deploymentUpdates = refreshed.updates;
                }
            }
        })();
    });

    function updateIsEditing(val) { isEditing = val; }

    function updateIsDeleting(val) { isDeleting = val; }

    let isLoading = $derived(!deploymentData || !deploymentData.rev || !deploymentId || !ready);

    let deploymentUpdates = $state([]);
</script>

<GlobalLoader loading={isLoading}>
    <AdminDashboardDeploymentDetailsDesktop bind:deploymentData={deploymentData} deploymentUpdates={deploymentUpdates} bind:isEditing bind:isDeleting
                                               onChangeIsEditing={updateIsEditing}
                                               onChangeIsDeleting={updateIsDeleting} />
</GlobalLoader>