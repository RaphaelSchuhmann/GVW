<script>
    let {
        value = 0,
        max = 1,
        backgroundColor = "bg-gv-secondary",
        barColor = "bg-gv-primary",
        border = false,
        ...restProps
    } = $props();
</script>

<div class="w-full h-4 rounded-full {backgroundColor} {border ? 'border border-gv-border' : ''} overflow-hidden" {...restProps}>
    <div
            class="h-full {barColor} rounded-full rounded-bl-full transition-all duration-300"
            {...{ style: `width: ${Math.min((value / max) * 100, 100)}%` }}
    ></div>
</div>