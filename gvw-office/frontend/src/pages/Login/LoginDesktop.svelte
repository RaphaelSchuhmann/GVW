<script>
    import { route } from "../../services/utils.js";

    import ToastStack from "../../components/ToastStack.svelte";
    import Card from "../../components/Card.svelte";
    import Logo from "../../assets/logo.svg";
    import Input from "../../components/Input.svelte";
    import Button from "../../components/Button.svelte";
    import Spinner from "../../components/Spinner.svelte";
    import { login } from "../../services/authService.svelte.js";

    let inputs = $state({
        email: "",
        password: ""
    });

    let isLoggingIn = $state(false);

    const canSubmit = $derived(!!inputs.email && !!inputs.password);

    async function submitLogin() {
        isLoggingIn = true;

        try {
            const result = await login(inputs.email, inputs.password);
            if (result) {
                await route("/dashboard");
            }
        } finally {
            isLoggingIn = false;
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
                Gesangverein Weppersdorf
            </p>
            <div class="flex flex-col w-full items-start justify-start gap-6 mt-4">
                <Input title="E-Mail" placeholder="ihre.email@beispiel.com" bind:value={inputs.email} />
                <Input title="Passwort" type="password" bind:value={inputs.password} />
                <button
                    class="underline underline-offset-2 cursor-pointer text-gv-dark-text hover:text-gv-light-text duration-75"
                    onclick={() => route("/reset/password")} disabled={isLoggingIn}>
                    Passwort zurücksetzen
                </button>
                <Button disabled={isLoggingIn || !canSubmit} onclick={submitLogin} isSubmit={true}>
                    {#if isLoggingIn}
                        <Spinner width="2/6" />
                    {:else}
                        <span class="material-symbols-rounded">login</span>
                        <span class="text-dt-4 ml-4">Anmelden</span>
                    {/if}
                </Button>
            </div>
        </Card>
    </div>
</main>