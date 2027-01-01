<script>
    import ProgressBarVisualizer from "./ProgressBarVisualizer.svelte";
    import { calculatePasswordStrength } from "../services/passwordStrengthService.svelte.js";
    import CollapsableViewer from "./CollapsableViewer.svelte";

    let {
        password = $bindable("")
    } = $props();

    const levels = {
        weak: { textColor: "text-gv-toast-error", barColor: "bg-gv-toast-error", text: "schwach", barValue: 20 },
        average: {
            textColor: "text-gv-toast-warning",
            barColor: "bg-gv-toast-warning",
            text: "durchschnittlich",
            barValue: 60
        },
        strong: { textColor: "text-gv-toast-success", barColor: "bg-gv-toast-success", text: "stark", barValue: 90 }
    };

    let level = $state(levels["weak"]);
    let feedback = $state([]);

    $effect(() => {
        determineLevel(password);
    });

    function determineLevel(pw) {
        const result = calculatePasswordStrength(pw);

        feedback = result.feedback.suggestions;
        const score = result.score;

        if (score <= 1) {
            level = levels["weak"];
            return;
        }

        if (score === 2) {
            level = levels["average"];
            return;
        }

        level = levels["strong"];
    }
</script>

<div class="flex flex-col w-full items-start justify-start gap-2">
    <div class="flex items-center w-full">
        <p class="text-gv-dark-text font-medium text-dt-5">Passwort stärke</p>
        <p class="{level.textColor} font-medium text-dt-5 ml-auto">{level.text}</p>
    </div>
    <ProgressBarVisualizer value={level.barValue} max={100} backgroundColor="#ffffff" barColor={level.barColor}
                           border={true} />
    {#if feedback.length > 0}
        <div class="w-full mt-2">
            <CollapsableViewer title="Verbesserungsvorschläge">
                <div class="flex flex-col gap-2">
                    {#each feedback as item}
                        <div class="flex items-start justify-start gap-2 w-full">
                            <span class="material-symbols-rounded text-gv-dark-text text-icon-dt-6">lightbulb_2</span>
                            <p class="text-left text-gv-light-text text-dt-6">{item}</p>
                        </div>
                    {/each}
                </div>
            </CollapsableViewer>
        </div>
    {/if}
</div>