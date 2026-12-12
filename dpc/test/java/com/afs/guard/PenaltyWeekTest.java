package com.afs.guard;

import java.util.Calendar;

/** 禁忌/打卡追加罚时按周日 00:00 整表清零的离线回归。 */
public final class PenaltyWeekTest {
    private static int checks;

    private static void ok(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError(label);
    }

    private static long at(int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.set(year, month - 1, day, hour, minute, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static void main(String[] args) {
        long weekStart = at(2026, 12, 5, 0, 0);
        String current = "2026-12-05";

        ok(PenaltyStore.weekShouldClear("2026-11-29", current, false,
                        weekStart + 60_000L, weekStart),
                "a new week clears every penalty");
        ok(!PenaltyStore.weekShouldClear(current, current, false,
                        weekStart + 3L * 24 * 3600_000L, weekStart),
                "same week does not clear");
        ok(PenaltyStore.weekShouldClear(current, current, true,
                        weekStart + 30L * 60_000L, weekStart),
                "first run after the buggy build clears within the first day");
        ok(!PenaltyStore.weekShouldClear(current, current, true,
                        weekStart + 2L * 24 * 3600_000L, weekStart),
                "first run mid-week keeps existing penalties");
        ok(!PenaltyStore.weekShouldClear(current, current, true,
                        weekStart - 60_000L, weekStart),
                "before the week start is not the corrective window");
        ok(PenaltyStore.weekShouldClear("", current, false,
                        weekStart + 60_000L, weekStart),
                "missing week key is treated as a new week");
        ok(PenaltyStore.weekShouldClear("2026-12-05", "2026-12-12", false,
                        weekStart + 7L * 24 * 3600_000L, weekStart + 7L * 24 * 3600_000L),
                "next Saturday clears again");

        System.out.println("Penalty week: " + checks + " checks passed");
    }
}
