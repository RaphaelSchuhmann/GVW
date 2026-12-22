<script>
    import { marginMap, fontColorMap, paddingMap } from "../lib/dynamicStyles";

    let {
        type = "primary",
        position = "center",
        tooltip = "",
        marginTop = "",
        width = "w-full",
        fontColor = "",
        padding = "2",
        disabled = false,
        isSubmit = false,
        isCancel = false,
        onclick,
        children,
        ...restProps
    } = $props();

    let buttonEl = null;

    // Validate type (using a derived-like approach or just local variable)
    const validTypes = ["primary", "secondary", "delete"];
    let activeType = $derived(validTypes.includes(type) ? type : "primary");

    const validPositions = ["start", "center", "end"];
    let activePosition = $derived(validPositions.includes(position) ? position : "center");

    /**
     * Keyboard shortcut logic
     * @param {{ key: string; preventDefault: () => void; }} event
     */
    function handleKeyDown(event) {
        if (!isSubmit && !isCancel) return;
        if (activeType === "contextMenu" || activeType === "delete") return;

        if (isSubmit && event.key === "Enter") {
            event.preventDefault();
            buttonEl?.click();
        } else if (isCancel && event.key === "Escape") {
            event.preventDefault();
            buttonEl?.click();
        }
    }

    $effect(() => {
        if (isSubmit || isCancel) {
            window.addEventListener("keydown", handleKeyDown);
            // Cleanup function replaces onDestroy
            return () => window.removeEventListener("keydown", handleKeyDown);
        }
    });

    const baseClasses = "flex items-center justify-center min-[768px]:text-dt-4 min-[470px]:text-dt-5 text-dt-6 duration-200 disabled:opacity-50 disabled:cursor-not-allowed";

    const typeClasses = {
        primary: `bg-gv-primary text-white hover:bg-gv-primary-hover ${paddingMap[padding]} ${width} ${marginMap[marginTop]}`,
        contextMenu: `bg-transparent w-full pr-4 hover:bg-gv-hover-effect ${fontColorMap[fontColor]}`,
        delete: `bg-gv-semi-transparent-red text-gv-delete hover:bg-gv-semi-transparent-red-hover disabled:hover:bg-gv-semi-transparent-red-hover ${paddingMap[padding]} ${width} ${marginMap[marginTop]}`,
        secondary: `bg-white ring-2 ring-inset ring-gv-border hover:bg-gv-hover-effect ${paddingMap[padding]} ${width} ${marginMap[marginTop]} ${fontColorMap[fontColor]}`
    };

    const positionClasses = {
        start: "rounded-l-1 rounded-r-2",
        center: "rounded-2",
        end: "rounded-r-1 rounded-l-2"
    }
</script>

<button
    title={tooltip}
    bind:this={buttonEl}
    disabled={disabled}
    class="{baseClasses} {typeClasses[activeType] || typeClasses.primary} {positionClasses[activePosition] || positionClasses.center}  cursor-pointer"
    {...restProps}
    {onclick}
    aria-label={tooltip}
>
    {#if children}
        {@render children()}
    {/if}
</button>