package com.afs.guard;

import java.util.Calendar;

/**
 * 打卡日界（默认 23:00）的离线回归：跨时刻归属、自定义时刻、文案。
 */
final class CheckinDayTest {

    private static int checks;

    private static void ok(boolean condition, String what) {
        checks++;
        if (!condition) {
            throw new AssertionError(what);
        }
    }

    private static void eq(Object want, Object got, String what) {
        checks++;
        if (want == null ? got != null : !want.equals(got)) {
            throw new AssertionError(what + ": want " + want + " got " + got);
        }
    }

    private static long at(int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.set(year, month - 1, day, hour, minute, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static void main(String[] args) {
        eq(23, CheckinDay.DEFAULT_HOUR, "默认日界是 23 点");
        eq(0, CheckinDay.DEFAULT_MINUTE, "默认分钟是 0");

        /* 默认 23:00：22:59 还算前一天，23:00 起算新一天 */
        eq("2026-12-01", CheckinDay.key(at(2026, 12, 2, 22, 59), 23, 0), "22:59 属于前一天");
        eq("2026-12-02", CheckinDay.key(at(2026, 12, 2, 23, 0), 23, 0), "23:00 起算新一天");
        eq("2026-12-02", CheckinDay.key(at(2026, 12, 3, 0, 30), 23, 0), "凌晨仍属于前一晚开始的那天");

        /* 自定义 04:30：04:29 归前一天，04:30 归当天 */
        eq("2026-12-01", CheckinDay.key(at(2026, 12, 2, 4, 29), 4, 30), "04:29 属于前一天");
        eq("2026-12-02", CheckinDay.key(at(2026, 12, 2, 4, 30), 4, 30), "04:30 起算新一天");

        /* 零点边界保持旧行为 */
        eq("2026-12-01", CheckinDay.key(at(2026, 12, 1, 23, 59), 0, 0), "零点日界：23:59 仍是当天");
        eq("2026-12-02", CheckinDay.key(at(2026, 12, 2, 0, 0), 0, 0), "零点日界：0:00 翻页");

        /* 下一次翻页时刻 = 第二天日界 */
        eq("2026-12-03", CheckinDay.key(CheckinDay.nextResetMs(at(2026, 12, 2, 23, 30), 23, 0), 23, 0),
                "下一次翻页仍然落在下一天的日界上");

        /* 文案 */
        eq("每日 23:00", CheckinDay.label(23, 0), "整点文案");
        eq("每日 04:30", CheckinDay.label(4, 30), "带分钟文案");
        eq("每日零点", CheckinDay.label(0, 0), "零点文案");

        /* 同一天日期标签会被两个窗口复用：白天 07:29 的记录不能算进 23:00 起的新一天。 */
        long evening = at(2026, 12, 4, 23, 24);
        long from = CheckinDay.startMs(evening, 23, 0);
        long to = CheckinDay.nextResetMs(evening, 23, 0);
        ok(!StudyStore.hitInWindow(at(2026, 12, 4, 7, 29), from, to),
                "07:29 的记录不属于 23:00 起算的新一天");
        ok(StudyStore.hitInWindow(at(2026, 12, 4, 23, 24), from, to),
                "23:24 的记录属于新一天");
        ok(!StudyStore.hitInWindow(at(2026, 12, 5, 23, 0), from, to),
                "下一天 23:00 起已经翻页");

        /* 合并后额度日界与打卡/统计日界使用同一套换算。 */
        long shared = at(2026, 12, 2, 23, 30);
        eq(CheckinDay.startMs(shared, 23, 0), DayBoundary.startMs(shared, 23, 0),
                "额度与打卡共用日界起点");
        eq(CheckinDay.key(shared, 23, 0), DayBoundary.key(shared, 23, 0),
                "额度与打卡共用日界键");

        // App-day helpers (memory/quiz reuse the same 24h window).
        CheckinDay.remember(23, 0);
        long earlyMorning = at(2026, 12, 3, 0, 30);
        eq(CheckinDay.startMs(earlyMorning, 23, 0), CheckinDay.appDayStart(earlyMorning),
                "00:30 app day starts at the previous 23:00");
        eq(CheckinDay.nextResetMs(earlyMorning, 23, 0), CheckinDay.appDayEnd(earlyMorning),
                "00:30 app day ends at the next 23:00");
        eq("2026-12-02", CheckinDay.appDayKey(earlyMorning),
                "app day key stays on the previous date before 23:00");
        CheckinDay.forget();

        // Before the boundary is loaded, keep the historical natural-day fallback.
        eq(CheckinDay.startMs(earlyMorning, 0, 0), CheckinDay.appDayStart(earlyMorning),
                "uninitialised cache falls back to natural midnight");
        eq("2026-12-03", CheckinDay.appDayKey(earlyMorning),
                "uninitialised cache uses the natural date key");

        System.out.println("Check-in day: " + checks + " checks passed");
    }
}
