<script>
    import Modal from "../Modal.svelte";
    import { viewport } from "../../stores/viewport.svelte.js";
    import Dropdown from "../Dropdown.svelte";
    import { currentYear, formatISODateString, getYearFromISOString } from "../../services/dateTimeUtils.js";
    import EmptyState from "../EmptyState.svelte";
    import Chip from "../Chip.svelte";
    import { getMemberDates, statusMapI2D } from "../../services/membersService.svelte.js";

    let {
        isMobile = false
    } = $props();

    let birthdays = $state([]);
    let weddings = $state([]);
    let honors = $state([]);

    let selectedYear = $state(String(currentYear));
    let requestedYear = null;

    /**
     * Reference to the modal.
     * Controls visibility and lifecycle of the member dates dialog.
     * @type {import("../../components/Modal.svelte").default}
     */
    let modalRef = null;

    function generateYears(start, range = 101) {
        return Array.from({ length: range + 1 }, (_, i) => String(start + i));
    }

    const yearOptions = generateYears(currentYear);

    async function onYearChange(year) {
        if (year === selectedYear || year === requestedYear) return;

        await queryDates(year);
    }

    async function queryDates(year) {
        requestedYear = year;

        const resp = await getMemberDates(year);
        if (resp.success && requestedYear === year) {
            birthdays = resp.data.filter(e => e.type === "BIRTHDAY");
            weddings = resp.data.filter(e => e.type === "WEDDING");
            honors = resp.data.filter(e => e.type === "HONOR");

            selectedYear = year;
        }
    }

    export function show() {
        modalRef.showModal();

        queryDates(String(currentYear));
    }

    export function hide() {
        modalRef.hideModal();
    }
</script>

<Modal bind:this={modalRef} title="Mitglieder Termine" subTitle="Geburtstage, Hochzeitstage und Ehrungen"
       width={viewport.width > 1300 ? "2/5" : "3/5"}
       isMobile={isMobile}>
    <div class="flex flex-col items-start justify-start gap-8 w-full overflow-y-auto">
        <div class="flex items-center gap-2 w-full">
            <Dropdown selected={selectedYear} options={yearOptions} fillWidth={false} onChange={onYearChange} />
        </div>
        <div class="flex flex-col items-start gap-4 w-full">
            <div class="flex items-center gap-2 w-full">
                <span class="material-symbols-rounded {isMobile ? 'text-icon-dt-4' : 'text-icon-dt-3'}">cake</span>
                <p class="font-medium {isMobile ? 'text-dt-5' : 'text-dt-3'}">Geburtstage</p>
            </div>
            <div class="flex flex-col items-start gap-2 w-full">
                {#if birthdays.length > 0}
                    {#each birthdays as birthday (birthday.id)}
                        <div class="flex max-[1500px]:flex-col min-[1500px]:items-center gap-2 w-full">
                            <p class="text-dt-5">{birthday.anniversary}. Geburtstag: {birthday.name}</p>
                            <div class="min-[1500px]:ml-auto flex min-[1500px]:items-center justify-start gap-2">
                                <p class="text-dt-5 tabular-nums">{formatISODateString(birthday.date)}</p>
                                <Chip text={statusMapI2D[birthday.status] ?? birthday.status} />
                            </div>
                        </div>
                    {/each}
                {:else}
                    <EmptyState message="Keine runden Geburtstage gefunden." icon="cake" isMobile={isMobile} />
                {/if}
            </div>
        </div>
        <div class="flex flex-col items-start gap-4 w-full">
            <div class="flex items-center gap-2 w-full">
                <span class="material-symbols-rounded {isMobile ? 'text-icon-dt-4' : 'text-icon-dt-3'}">military_tech</span>
                <p class="font-medium {isMobile ? 'text-dt-5' : 'text-dt-3'}">Ehrungen</p>
            </div>
            <div class="flex flex-col items-start gap-2 w-full">
                {#if honors.length > 0}
                    {#each honors as honor (honor.id)}
                        <div class="flex max-[1500px]:flex-col min-[1500px]:items-center gap-2 w-full">
                            <p class="text-dt-5">{honor.anniversary}. Jahre: {honor.name}</p>
                            <div class="min-[1500px]:ml-auto flex min-[1500px]:items-center justify-start gap-2">
                                <p class="text-dt-5 tabular-nums">{getYearFromISOString(honor.date)}</p>
                                <Chip text={statusMapI2D[honor.status] ?? honor.status} />
                            </div>
                        </div>
                    {/each}
                {:else}
                    <EmptyState message="Keine runden Ehrungen gefunden." icon="military_tech" isMobile={isMobile} />
                {/if}
            </div>
        </div>
        <div class="flex flex-col items-start gap-4 w-full">
            <div class="flex items-center gap-2 w-full">
                <span class="material-symbols-rounded {isMobile ? 'text-icon-dt-4' : 'text-icon-dt-3'}">diamond</span>
                <p class="font-medium {isMobile ? 'text-dt-5' : 'text-dt-3'}">Hochzeitstage</p>
            </div>
            <div class="flex flex-col items-start gap-2 w-full">
                {#if weddings.length > 0}
                    {#each weddings as wedding (wedding.id)}
                        <div class="flex max-[1500px]:flex-col min-[1500px]:items-center gap-2 w-full">
                            <p class="text-dt-5">{wedding.anniversary}. Hochzeitstag: {wedding.name}</p>
                            <p class="min-[1500px]:ml-auto text-dt-5 tabular-nums">{formatISODateString(wedding.date)}</p>
                        </div>
                    {/each}
                {:else}
                    <EmptyState message="Keine runden Hochzeitstage gefunden." icon="diamond" isMobile={isMobile} />
                {/if}
            </div>
        </div>
    </div>
</Modal>