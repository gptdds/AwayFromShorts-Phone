package com.afs.guard;

import java.util.Calendar;

/**
 * 定时专注的纯计算回归：下一次/上一次触发、星期掩码、容差和文案。
 * 不碰 SharedPreferences 和闹钟 —— 这两层只能在设备上验收。
 */
final class FocusScheduleTest {

    private static int checks;

    private static void eq(Object want, Object got, String what) {
        checks++;
        if (want == null ? got != null : !want.equals(got)) {
            throw new AssertionError(what + ": want " + want + " got " + got);
        }
    }

    private static void ok(boolean condition, String what) {
        checks++;
        if (!condition) throw new AssertionError(what);
    }

    /** 月份沿用 Calendar 的 0 起（和 DayBoundaryTest 一致）。 */
    private static long at(int year, int monthZero, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.set(year, monthZero, day, hour, minute, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private static int bit(int mondayZero) {
        return 1 << mondayZero;
    }

    public static void main(String[] args) {
        /* 参数兜底 */
        eq(21, FocusSchedule.saneHour(99), "hour falls back");
        eq(FocusSchedule.DEFAULT_HOUR, FocusSchedule.saneHour(-1), "negative hour falls back");
        eq(0, FocusSchedule.saneMinute(-5), "minute falls back");
        eq(59, FocusSchedule.saneMinute(59), "minute kept");
        eq(FocusSchedule.DEFAULT_MINUTES, FocusSchedule.saneMinutes(0), "0 minutes falls back");
        eq(FocusSchedule.DEFAULT_MINUTES, FocusSchedule.saneMinutes(181), "181 minutes falls back");
        eq(90, FocusSchedule.saneMinutes(90), "custom minutes kept");
        eq(FocusSchedule.ALL_DAYS, FocusSchedule.saneDays(0), "no day means every day");
        eq(FocusSchedule.ALL_DAYS, FocusSchedule.saneDays(0x80), "out-of-range bits collapse to every day");
        eq(bit(0) | bit(2), FocusSchedule.saneDays(bit(0) | bit(2)), "valid mask kept");

        /* 2026-12-14 是周一 */
        Calendar monday = Calendar.getInstance();
        monday.setTimeInMillis(at(2026, 11, 14, 9, 0));
        eq(Calendar.MONDAY, monday.get(Calendar.DAY_OF_WEEK), "fixture is Monday");
        ok(FocusSchedule.daySelected(monday, bit(0)), "Monday selected");
        ok(!FocusSchedule.daySelected(monday, bit(1)), "Tuesday not selected");

        /* 下一次：还没到 = 今天；正好到点 = 明天；过了 = 明天 */
        long morning = at(2026, 11, 14, 8, 0);
        eq(at(2026, 11, 14, 21, 0),
                FocusSchedule.nextAt(morning, 21, 0, FocusSchedule.ALL_DAYS), "today later today");
        eq(at(2026, 11, 15, 21, 0),
                FocusSchedule.nextAt(at(2026, 11, 14, 21, 0), 21, 0, FocusSchedule.ALL_DAYS),
                "exact instant rolls to tomorrow");
        eq(at(2026, 11, 15, 21, 0),
                FocusSchedule.nextAt(at(2026, 11, 14, 21, 1), 21, 0, FocusSchedule.ALL_DAYS),
                "after the time rolls to tomorrow");

        /* 跨月：10 月 31 日 22:00 的下一次是 11 月 1 日 07:00 */
        eq(at(2026, 10, 1, 7, 0),
                FocusSchedule.nextAt(at(2026, 9, 31, 22, 0), 7, 0, FocusSchedule.ALL_DAYS), "cross month");

        /* 只选周一：周二问下一次是下周一 */
        eq(at(2026, 11, 21, 7, 0),
                FocusSchedule.nextAt(at(2026, 11, 15, 8, 0), 7, 0, bit(0)), "weekly skip to Monday");

        /* 只选周六：周一问下一次是本周六（2026-12-19） */
        eq(at(2026, 11, 19, 7, 0),
                FocusSchedule.nextAt(at(2026, 11, 14, 8, 0), 7, 0, bit(5)), "weekly forward to Saturday");

        /* 上一次：当天已过 = 今天；还没到 = 昨天；按星期回溯 */
        eq(at(2026, 11, 14, 21, 0),
                FocusSchedule.previousAt(at(2026, 11, 14, 22, 0), 21, 0, FocusSchedule.ALL_DAYS),
                "previous is today when past");
        eq(at(2026, 11, 13, 21, 0),
                FocusSchedule.previousAt(at(2026, 11, 14, 8, 0), 21, 0, FocusSchedule.ALL_DAYS),
                "previous is yesterday before time");
        eq(at(2026, 11, 14, 7, 0),
                FocusSchedule.previousAt(at(2026, 11, 15, 8, 0), 7, 0, bit(0)),
                "previous weekly lands on Monday");

        /* 容差：到点后 5 分钟内算数，超过就不补启动 */
        long dueAt = at(2026, 11, 14, 21, 0);
        ok(FocusSchedule.due(dueAt, dueAt), "due at the instant");
        ok(FocusSchedule.due(dueAt + FocusSchedule.GRACE_MS, dueAt), "due at the grace edge");
        ok(!FocusSchedule.due(dueAt + FocusSchedule.GRACE_MS + 1L, dueAt), "not due past grace");
        ok(!FocusSchedule.due(dueAt - 1L, dueAt), "not due before");
        ok(!FocusSchedule.due(dueAt, 0L), "no scheduled time never due");

        /* 文案 */
        eq("未开启", FocusSchedule.summary(false, 21, 0, FocusSchedule.ALL_DAYS, 25),
                "disabled summary");
        eq("每天 21:00 · 25 分钟",
                FocusSchedule.summary(true, 21, 0, FocusSchedule.ALL_DAYS, 25), "daily summary");
        eq("周一、周三 07:30 · 45 分钟",
                FocusSchedule.summary(true, 7, 30, bit(0) | bit(2), 45), "weekly summary");
        eq("每天", FocusSchedule.dayLabel(0), "empty mask reads every day");
        eq("每天 21:00 · 25 分钟",
                FocusSchedule.summary(true, 21, 0, FocusSchedule.ALL_DAYS, 999), "invalid minutes in summary");

        /* 今天/其他日子 */
        long now = at(2026, 11, 14, 12, 0);
        eq("今天 21:00", FocusSchedule.whenLabel(at(2026, 11, 14, 21, 0), now), "today label");
        eq("12 月 15 日 07:30", FocusSchedule.whenLabel(at(2026, 11, 15, 7, 30), now), "other day label");

        System.out.println("Focus schedule: " + checks + " checks passed");
    }
}
