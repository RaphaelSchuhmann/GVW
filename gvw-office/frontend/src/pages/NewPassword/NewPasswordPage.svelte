<script>
    import { viewport } from "../../stores/viewport.svelte";
    import { route } from "../../services/utils.js";

    import NewPasswordDesktop from "./NewPasswordDesktop.svelte";
    import NewPasswordMobile from "./NewPasswordMobile.svelte";

    const hash = window.location.hash;
    const queryString = hash.split("?")[1];
    const params = new URLSearchParams(queryString);

    const token = params.get("token");

    let isNewAccount = $state(params.get("newAccount") === "true");

    if (!token) {
        route("/");
    }
</script>

{#if viewport.isMobile}
    <NewPasswordMobile token={token} isNewAccount={isNewAccount} />
{:else}
    <NewPasswordDesktop token={token} isNewAccount={isNewAccount} />
{/if}