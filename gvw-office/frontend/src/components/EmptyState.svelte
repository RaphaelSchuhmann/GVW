<script>
    import { roundedMap } from "../lib/dynamicStyles.js";

    let {
        message = "Keine Ergebnisse",
        icon = "search_off",
        fillHeight = true,
        rounded = "1",
        isMobile = false,
        ...restProps
    } = $props();
</script>

<div
    class="gap-5 bg-white flex flex-col items-center min-h-0 justify-center {roundedMap[rounded]} border-2 border-gv-border w-full {fillHeight ? 'h-full' : ''} p-3 overflow-hidden border-dashed">
    <div class="flex items-center justify-center gap-4">
        <span class="material-symbols-rounded text-icon-dt-4">{icon}</span>
        <p class="text-gv-dark-text {isMobile ? 'text-dt-5' : 'text-dt-3'} font-medium pt-10 pb-10">{message}</p>
    </div>
</div>