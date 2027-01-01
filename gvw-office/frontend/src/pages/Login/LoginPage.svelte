<script>
    import { onMount } from "svelte";
    import { automaticallyAuthenticate } from "../../services/authService.svelte.js";
    import { viewport } from "../../stores/viewport.svelte";
    import { route } from "../../services/utils.js";

    import LoginDesktop from "./LoginDesktop.svelte";
    import LoginMobile from "./LoginMobile.svelte";

    onMount(() => {
        let destroyed = false;
        (async () => {
            const result = await automaticallyAuthenticate();
            if (!destroyed && result) await route("/dashboard");
        })();
        return () => { destroyed = true; };
    });
</script>

{#if viewport.isMobile}
    <LoginMobile/>
{:else}
    <LoginDesktop/>
{/if}