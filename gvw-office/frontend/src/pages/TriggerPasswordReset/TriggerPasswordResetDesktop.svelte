<script>
    import ToastStack from "../../components/ToastStack.svelte";
    import Card from "../../components/Card.svelte";
    import Logo from "../../assets/logo.svg";
    import Input from "../../components/Input.svelte";
    import Button from "../../components/Button.svelte";
    import Spinner from "../../components/Spinner.svelte";
    import { triggerPasswordReset } from "../../services/authService.svelte.js";

    let inputs = $state({
        email: ""
    });

    let submittingReset = $state(false);
    let resetSuccessful = $state(false);

    async function submitReset() {
        submittingReset = true;

        try {
            resetSuccessful = await triggerPasswordReset(inputs.email, inputs.password);
        } finally {
            submittingReset = false;
        }
    }
</script>

<ToastStack />

<main class="bg-gv-bg-bar w-dvw h-dvh flex items-center justify-center">
    <div class="h-auto min-[1400px]:w-1/3 w-2/3">
        <Card width="w-full" padding="7">
            <img
                src={Logo}
                alt="Logo"
                class="w-1/6 rounded-full border-2 border-gv-border"
            />
            <p class="font-semibold text-dt-1 mt-5 text-center">GVW Office</p>
            <p class="text-gv-light-text text-dt-3 text-center">
                Passwort zurücksetzen
            </p>
            {#if resetSuccessful}
                <div class="flex flex-col w-full items-center justify-start gap-4 mt-4">
                    <p class="text-gv-dark-text text-dt-5 text-center">Ein Link zum Zurücksetzen Ihres Passworts wurde an
                        Ihre <span class="whitespace-nowrap">E-Mail Adresse</span> gesendet.</p>
                    <Button onclick={() => resetSuccessful = false}>
                        Erneut zurücksetzen
                    </Button>
                </div>
            {:else}
                <div class="flex flex-col w-full items-start justify-start gap-6 mt-4">
                    <Input title="E-Mail" placeholder="ihre.email@beispiel.com" bind:value={inputs.email} />
                    <Button disabled={submittingReset} onclick={submitReset}>
                        {#if submittingReset}
                            <Spinner width="2/6" />
                        {:else}
                            <span class="material-symbols-rounded">lock_reset</span>
                            <span class="text-dt-4 ml-4">Zurücksetzen</span>
                        {/if}
                    </Button>
                </div>
            {/if}
        </Card>
    </div>
</main>