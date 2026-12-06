package com.afs.guard;

import java.util.Calendar;

/** AI 调整计数按自然周累计：周日 00:00 起算，周六结束。 */
public final class AiAdjustmentStoreTest {
    private static int checks;

    private static void eq(Object expected, Object actual, String label) {
        checks++;
        if (!expected.equals(actual)) throw new AssertionError(label + ": " + actual + " != " + expected);
    }

    public static void main(String[] args) {
        Calendar clock = Calendar.getInstance();
        clock.set(2026, Calendar.NOVEMBER, 28, 16, 30, 0);
        clock.set(Calendar.MILLISECOND, 0);
        eq("2026-11-22", AiAdjustmentStore.weekKey(clock), "Saturday belongs to Sunday's week");

        clock.set(2026, Calendar.NOVEMBER, 29, 0, 0, 0);
        eq("2026-11-29", AiAdjustmentStore.weekKey(clock), "Sunday starts a new week");

        clock.set(2026, Calendar.DECEMBER, 5, 23, 59, 59);
        eq("2026-11-29", AiAdjustmentStore.weekKey(clock), "Saturday stays in the same week");

        clock.set(2027, Calendar.JANUARY, 1, 0, 0, 0);
        eq("2026-12-27", AiAdjustmentStore.weekKey(clock), "week crosses the year boundary");

        clock.set(2026, Calendar.NOVEMBER, 23, 0, 0, 0);
        eq("2026-11-22", AiAdjustmentStore.weekKey(clock), "Monday uses the Sunday week key");

        clock.set(2026, Calendar.DECEMBER, 6, 0, 0, 0);
        Calendar start = Calendar.getInstance();
        start.setTimeInMillis(AiAdjustmentStore.weekStartMs(clock));
        eq(2026, start.get(Calendar.YEAR), "Sunday week start year");
        eq(Calendar.DECEMBER, start.get(Calendar.MONTH), "Sunday week start month");
        eq(6, start.get(Calendar.DAY_OF_MONTH), "Sunday is the week start day");
        eq(0, start.get(Calendar.HOUR_OF_DAY), "week starts at midnight");

        clock.set(2026, Calendar.DECEMBER, 5, 23, 59, 59);
        start.setTimeInMillis(AiAdjustmentStore.weekStartMs(clock));
        eq(Calendar.NOVEMBER, start.get(Calendar.MONTH), "Saturday still points at last Sunday");
        eq(29, start.get(Calendar.DAY_OF_MONTH), "Saturday week start is Sunday 29");
        eq(0, start.get(Calendar.HOUR_OF_DAY), "Saturday week start is midnight");

        System.out.println("AI adjustment week: " + checks + " checks passed");
    }
}
