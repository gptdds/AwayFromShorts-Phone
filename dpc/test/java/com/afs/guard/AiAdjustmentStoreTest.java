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

        System.out.println("AI adjustment week: " + checks + " checks passed");
    }
}
