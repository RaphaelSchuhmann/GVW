<script>
    import {
        currentMonth,
        currentYear,
        monthNumberToDisplayMap,
        daysInMonth,
        firstWeekdayOfMonth, formatISODateString,
        isISOString,
        isToday
    } from "../services/dateTimeUtils.js";
    import EmptyState from "./EmptyState.svelte";
    import { getDaysWithEventsForMonth, getEntriesForDay } from "../services/calendarService.svelte.js";

    let daysWithEvents = $state([]);
    let eventsForSelectedDay = $state([]);

    let selected = $state("");

    let usedMonth = $state(currentMonth);
    let usedYear = $state(currentYear);
    let todayDay = new Date().getDate();
    let selectedDay = $state(todayDay);

    let calendar = $derived(buildCalendar(usedYear, usedMonth));

    // Fetch data for current month
    $effect(() => {
        if (usedMonth == null) return;

        (async () => {
            const response = await getDaysWithEventsForMonth(usedYear, usedMonth);
            if (response.success) {
                daysWithEvents = response.data;
            }
        })();
    });

    function buildCalendar(year, month) {
        const days = daysInMonth(year, month);
        const startDay = firstWeekdayOfMonth(year, month);
        const calendarGrid = [];
        let week = [];

        for (let i = 0; i < startDay; i++) week.push(null);
        for (let day = 1; day <= days; day++) {
            week.push(day);
            if (week.length === 7) {
                calendarGrid.push(week);
                week = [];
            }
        }
        if (week.length > 0) {
            while (week.length < 7) week.push(null);
            calendarGrid.push(week);
        }
        return calendarGrid;
    }

    function parseSelected() {
        if (!selected) return null;

        let parts;
        if (isISOString(selected)) {
            parts = formatISODateString(selected).split(".").map(Number);
        } else if (selected.includes(".")) {
            parts = selected.split(".").map(Number);
        }

        return parts ? { day: parts[0], month: parts[1] - 1, year: parts[2] } : null;
    }

    function isSelected(day) {
        const current = parseSelected();
        return current &&
            current.day === day &&
            current.month === usedMonth &&
            current.year === usedYear;
    }

    async function toggleSelectDay(event) {
        const day = Number(event.currentTarget.dataset.day);
        const dateStr = `${String(day).padStart(2, "0")}.${String(usedMonth + 1).padStart(2, "0")}.${usedYear}`;

        if (selectedDay === day && selected === dateStr) {
            selectedDay = todayDay;
            selected = "";

            eventsForSelectedDay = [];
        } else {
            selectedDay = day;
            selected = dateStr;

            eventsForSelectedDay = await getEntriesForDay(usedYear, usedMonth, day);
        }
    }

    function goToCurrentMonthAndYear() {
        usedMonth = currentMonth;
        usedYear = currentYear;
    }

    function nextMonth() {
        if (usedMonth === 11) {
            usedMonth = 0;
            usedYear++;
        } else {
            usedMonth++;
        }
    }

    function prevMonth() {
        if (usedMonth === 0) {
            usedMonth = 11;
            usedYear--;
        } else {
            usedMonth--;
        }
    }

    function dayHasEvent(day) {
        const dateStr = `${String(usedYear)}-${String(usedMonth + 1).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
        return daysWithEvents.includes(dateStr);
    }

    function formatEventTime(event) {
        if (event.allDay) {
            return "Ganztägig";
        }

        return `${event.time} Uhr`;
    }
</script>

<div class="flex flex-col w-full h-full min-h-0 items-center justify-start gap-4">
    <!-- Calendar -->
    <div class="flex flex-col w-full shrink-0 items-center justify-end gap-2">
        <!-- Calendar Controls -->
        <div class="flex items-center w-full">
            <p class="min-[768px]:text-dt-5 text-dt-7 text-gv-dark-text">{`${monthNumberToDisplayMap[usedMonth]} ${usedYear}`}</p>
            <div class="flex items-center gap-2 ml-auto">
                <button
                    class="flex items-center justify-center p-1 cursor-pointer hover:bg-gv-hover-effect rounded-2"
                    onclick={goToCurrentMonthAndYear}>
                    <span class="material-symbols-rounded min-[768px]:text-icon-dt-5 text-icon-dt-6">today</span>
                </button>
                <button
                    class="flex items-center justify-center p-1 cursor-pointer hover:bg-gv-hover-effect rounded-2"
                    onclick={prevMonth}>
                    <span class="material-symbols-rounded min-[768px]:text-icon-dt-5 text-icon-dt-6">chevron_left</span>
                </button>
                <button
                    class="flex items-center justify-center p-1 cursor-pointer hover:bg-gv-hover-effect rounded-2"
                    onclick={nextMonth}>
                    <span class="material-symbols-rounded min-[768px]:text-icon-dt-5 text-icon-dt-6">chevron_right</span>
                </button>
            </div>
        </div>

        <!-- Calendar Grid -->
        <table class="w-full border-collapse">
            <thead>
            <tr class="text-gv-light-text min-[768px]:text-dt-5 text-dt-7">
                <th class="font-normal">Mo</th>
                <th class="font-normal">Di</th>
                <th class="font-normal">Mi</th>
                <th class="font-normal">Do</th>
                <th class="font-normal">Fr</th>
                <th class="font-normal">Sa</th>
                <th class="font-normal">So</th>
            </tr>
            </thead>
            <tbody>
            {#each calendar as week, i (i)}
                <tr>
                    {#each week as day, j (j)}
                        <td class="text-center p-0.5">
                            {#if day}
                                <button
                                    type="button"
                                    class="w-8 h-8 md:w-10 md:h-10 rounded-3 min-[768px]:text-dt-6 text-dt-8 cursor-pointer transition-colors"
                                    class:bg-gv-dark-turquoise={isSelected(day)}
                                    class:text-white={isSelected(day) || isToday(day, usedMonth, usedYear)}
                                    class:bg-gv-primary={isToday(day, usedMonth, usedYear) && !isSelected(day)}
                                    class:border-2={dayHasEvent(day)}
                                    class:border-gv-dark-turquoise={dayHasEvent(day)}
                                    class:hover:bg-gv-hover-effect={!isSelected(day)}
                                    data-day={day}
                                    onclick={toggleSelectDay}
                                >
                                    {day}
                                </button>
                            {:else}
                                <div class="w-8 h-8 md:w-10 md:h-10"></div>
                            {/if}
                        </td>
                    {/each}
                </tr>
            {/each}
            </tbody>
        </table>
    </div>

    <div class="w-full h-0.5 shrink-0 bg-gv-input-bg"></div>

    <!-- Day Details -->
    <div class="flex flex-col w-full flex-1 min-h-0 max-h-60 items-start justify-start gap-2 overflow-hidden">
        {#if selected}
            <p class="text-gv-dark-text font-medium min-[768px]:text-dt-5 text-dt-6">Veranstaltungen am {selected}</p>

            <div class="flex flex-col w-full flex-1 min-h-0 overflow-y-auto items-start justify-start gap-2">
                {#if eventsForSelectedDay.length > 0}
                    {#each eventsForSelectedDay as event, i (event.id)}
                        <div class="flex justify-start gap-2 w-full">
                            <span class="self-stretch rounded-full min-[768px]:w-1.5 w-1 bg-gv-primary-hover"></span>
                            <div class="flex flex-col items-start justify-start gap-1">
                                <p class="text-gv-dark-text min-[768px]:text-dt-6 text-dt-7">{event.title}</p>
                                <p class="text-gv-dark-text min-[768px]:text-dt-6 text-dt-7">{formatEventTime(event)}</p>
                            </div>
                        </div>
                    {/each}
                {:else}
                    <EmptyState message="Keine Veranstaltungen gefunden" icon="calendar_today" rounded="2" />
                {/if}
            </div>
        {:else}
            <EmptyState message="Kein Tag ausgewählt" icon="date_range" rounded="2" />
        {/if}
    </div>
</div>