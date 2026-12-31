<script>
    import { viewport } from "../../stores/viewport.svelte";

    import TriggerPasswordResetDesktop from "./TriggerPasswordResetDesktop.svelte";
    import TriggerPasswordResetMobile from "./TriggerPasswordResetMobile.svelte";
</script>

{#if viewport.isMobile}
    <TriggerPasswordResetMobile />
{:else}
    <TriggerPasswordResetDesktop />
{/if}