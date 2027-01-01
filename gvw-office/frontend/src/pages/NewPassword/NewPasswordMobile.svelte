<script>
    import ToastStack from "../../components/ToastStack.svelte";
    import Logo from "../../assets/logo.svg";
    import { changePassword } from "../../services/authService.svelte.js";
    import { route } from "../../services/utils.js";
    import Spinner from "../../components/Spinner.svelte";
    import PasswordStrengthVisualizer from "../../components/PasswordStrengthVisualizer.svelte";
    import Button from "../../components/Button.svelte";
    import Input from "../../components/Input.svelte";

    let {
        token = "",
        isNewAccount = false
    } = $props();

    let inputs = $state({
        password: "",
        repeatPassword: ""
    });

    const isValidPassword = $derived.by(() => {
        if (!inputs.password || !inputs.repeatPassword) return false;

        const passwordsEqual = inputs.password === inputs.repeatPassword;
        const passwordMinLength = inputs.password.length >= 8;

        return passwordsEqual && passwordMinLength;
    });

    let isResettingPassword = $state(false);

    async function resetPassword() {
        isResettingPassword = true;
        try {
            const password = $state.snapshot(inputs.password);
            const success = await changePassword(password, token);

            if (success) {
                await route("/");
            }
        } finally {
            isResettingPassword = false;
        }
    }
</script>

<ToastStack isMobile={true} />

<main class="bg-gv-bg-bar w-dvw h-dvh flex items-center justify-center">
    <div class="p-7 h-full w-full bg-white flex flex-col items-center">
        <img
            src={Logo}
            alt="Logo"
            class="w-1/4 rounded-full border-2 border-gv-border"
        />
        <p class="font-semibold text-dt-1 mt-5 text-center">GVW Office</p>
        <p class="text-gv-light-text text-dt-3 text-center">
            {isNewAccount ? "Passwort festlegen" : "Passwort zurücksetzen"}
        </p>
        <div class="flex flex-col items-start justify-start gap-6 mt-4 w-full">
            <Input title="Neues Passwort" type="password" bind:value={inputs.password} />
            <Input title="Neues Passwort wiederholen" type="password" bind:value={inputs.repeatPassword} />
            <p class="text-gv-light-text text-dt-5">Mindestens 8 Zeichen</p>
            <PasswordStrengthVisualizer bind:password={inputs.password} />
            <Button type="primary" disabled={!isValidPassword || isResettingPassword} onclick={resetPassword}>
                {#if isResettingPassword}
                    <Spinner width="2/6" />
                {:else}
                    <span class="ml-2 text-dt-5">Speichern</span>
                {/if}
            </Button>
        </div>
    </div>
</main>