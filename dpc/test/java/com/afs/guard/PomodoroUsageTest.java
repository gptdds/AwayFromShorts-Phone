package com.afs.guard;

import java.util.LinkedHashMap;
import java.util.Map;

/** 日/月/年/累计聚合必须按自然日历切分。 */
final class PomodoroUsageTest {
    private static int checks;

    private static void eq(long want, long got, String what) {
        checks++;
        if (want != got) throw new AssertionError(what + ": want " + want + " got " + got);
    }

    public static void main(String[] args) {
        Map<String, Long> days = new LinkedHashMap<>();
        days.put("2026-11-28", 25L * 60_000L);
        days.put("2026-11-27", 50L * 60_000L);
        days.put("2026-11-01", 10L * 60_000L);
        days.put("2026-10-31", 30L * 60_000L);
        days.put("2025-12-31", 5L * 60_000L);

        eq(25L * 60_000L, PomodoroUsage.onDay(days, "2026-11-28"), "today");
        eq(0L, PomodoroUsage.onDay(days, "2026-11-26"), "missing day is zero");
        eq(85L * 60_000L, PomodoroUsage.inMonth(days, "2026-11"),
                "month only counts that month");
        eq(115L * 60_000L, PomodoroUsage.inYear(days, "2026"),
                "year only counts that year");
        eq(120L * 60_000L, PomodoroUsage.total(days), "total counts everything");

        Map<String, Long> empty = new LinkedHashMap<>();
        eq(0L, PomodoroUsage.onDay(empty, "2026-11-28"), "empty day");
        eq(0L, PomodoroUsage.inMonth(empty, "2026-11"), "empty month");
        eq(0L, PomodoroUsage.total(empty), "empty total");
        eq(0L, PomodoroUsage.total(null), "null total");

        Map<String, Long> negative = new LinkedHashMap<>();
        negative.put("2026-11-28", -1000L);
        eq(0L, PomodoroUsage.total(negative), "negative values are ignored");

        System.out.println("Pomodoro usage: " + checks + " checks passed");
    }
}
