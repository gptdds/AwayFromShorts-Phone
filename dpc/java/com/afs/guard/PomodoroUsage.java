package com.afs.guard;

import java.util.Map;

/** Pure aggregation of pomodoro focus time, keyed by local date (yyyy-MM-dd). */
final class PomodoroUsage {
    private PomodoroUsage() {
    }

    static long onDay(Map<String, Long> days, String date) {
        if (days == null || date == null) return 0L;
        Long value = days.get(date);
        return value == null ? 0L : Math.max(0L, value);
    }

    static long inMonth(Map<String, Long> days, String month) {
        return sumPrefix(days, month == null ? null : month + "-");
    }

    static long inYear(Map<String, Long> days, String year) {
        return sumPrefix(days, year == null ? null : year + "-");
    }

    static long total(Map<String, Long> days) {
        return sumPrefix(days, "");
    }

    private static long sumPrefix(Map<String, Long> days, String prefix) {
        if (days == null || prefix == null) return 0L;
        long sum = 0L;
        for (Map.Entry<String, Long> entry : days.entrySet()) {
            String key = entry.getKey();
            if (key == null || !key.startsWith(prefix) || entry.getValue() == null) continue;
            sum += Math.max(0L, entry.getValue());
        }
        return sum;
    }
}
