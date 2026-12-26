package com.afs.guard;

import java.util.Calendar;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public final class TemporaryPardonTest {
    private static int checks;

    private static void check(boolean value, String label) {
        checks++;
        if (!value) throw new AssertionError(label);
    }

    private static long at(int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(year, month, day, hour, minute, 0);
        return c.getTimeInMillis();
    }

    public static void main(String[] args) {
        long monday2300 = at(2026, Calendar.JANUARY, 5, 23, 0);
        long tuesday0100 = at(2026, Calendar.JANUARY, 6, 1, 0);
        TemporaryPardon.Window range =
                new TemporaryPardon.Window("com.example.app", monday2300, tuesday0100);
        Set<String> twoApps = new LinkedHashSet<>(
                Arrays.asList("com.example.one", "com.example.two"));
        TemporaryPardon.Window multi =
                new TemporaryPardon.Window(twoApps, monday2300, tuesday0100);

        check(!TemporaryPardon.active(range, monday2300 - 1),
                "one minute before start is inactive");
        check(TemporaryPardon.active(range, monday2300),
                "start minute is active");
        check(TemporaryPardon.active(range, tuesday0100 - 1),
                "last minute is active");
        check(!TemporaryPardon.active(range, tuesday0100),
                "end minute is inactive");
        check(TemporaryPardon.covers(multi, "com.example.one"),
                "multi-app pardon covers the first app");
        check(TemporaryPardon.covers(multi, "com.example.two"),
                "multi-app pardon covers the second app");
        check(!TemporaryPardon.covers(multi, "com.example.three"),
                "multi-app pardon does not cover another app");
        check(TemporaryPardon.active(multi, monday2300),
                "multi-app pardon shares the same time range");
        check(TemporaryPardon.nextBoundaryOf(range, monday2300 - 1) == monday2300,
                "next boundary is the start");
        check(TemporaryPardon.nextBoundaryOf(range, monday2300 + 60_000L) == tuesday0100,
                "next boundary is the end while active");
        check(TemporaryPardon.nextBoundaryOf(range, tuesday0100) == Long.MAX_VALUE,
                "expired range has no boundary");
        check(TemporaryPardon.nextBoundaryOf(null, monday2300) == Long.MAX_VALUE,
                "missing range has no boundary");
        check(!TemporaryPardon.expired(range, monday2300),
                "range is not expired at its start");
        check(!TemporaryPardon.expired(range, tuesday0100 - 1),
                "range is not expired on its last minute");
        check(TemporaryPardon.expired(range, tuesday0100),
                "range expires at its end");
        check(TemporaryPardon.expired(range, tuesday0100 + 3_600_000L),
                "range stays expired afterwards");
        check(!TemporaryPardon.expired(null, tuesday0100),
                "missing range is never reported as expired");

        check(TemporaryPardon.editable(false, true, false),
                "master off still allows a pardon preset");
        check(TemporaryPardon.editable(false, false, true),
                "master off allows a pardon preset during install grace");
        check(TemporaryPardon.editable(false, false, false),
                "master off allows a pardon preset outside the adjustment window");
        check(!TemporaryPardon.editable(true, false, false),
                "outside the adjustment window blocks pardon edits");
        check(TemporaryPardon.editable(true, true, false),
                "adjustment window allows pardon edits");
        check(TemporaryPardon.editable(true, false, true),
                "install grace still allows initial pardon edits");

        String cross = TemporaryPardon.rangeText(monday2300, tuesday0100);
        check(cross.contains("1月5日 23:00") && cross.contains("次日 01:00"),
                "cross-midnight text keeps the date and next-day clock");
        String sameDay = TemporaryPardon.rangeText(
                at(2026, Calendar.JANUARY, 5, 22, 0), monday2300);
        check(sameDay.contains("1月5日 22:00") && sameDay.contains("23:00"),
                "same-day text keeps both clock times");
        String multiDay = TemporaryPardon.rangeText(
                monday2300, at(2026, Calendar.JANUARY, 7, 1, 0));
        check(multiDay.contains("1月7日 01:00"),
                "multi-day text shows the ending date");

        TemporaryPardon.Window futureDaily = TemporaryPardon.fromDaily(
                "com.example.app", 23 * 60, 60,
                at(2026, Calendar.JANUARY, 5, 10, 0));
        check(futureDaily.start == monday2300, "daily migration uses tonight's start");
        check(futureDaily.end == tuesday0100, "daily migration uses tomorrow's end");

        TemporaryPardon.Window activeDaily = TemporaryPardon.fromDaily(
                "com.example.app", 23 * 60, 60,
                at(2026, Calendar.JANUARY, 6, 0, 30));
        check(activeDaily.start == monday2300 && activeDaily.end == tuesday0100,
                "daily migration keeps a currently active range");

        TemporaryPardon.Window tomorrowDaily = TemporaryPardon.fromDaily(
                "com.example.app", 23 * 60, 60,
                at(2026, Calendar.JANUARY, 6, 2, 0));
        check(tomorrowDaily.start == at(2026, Calendar.JANUARY, 6, 23, 0),
                "daily migration moves an expired range to the next occurrence");
        check(tomorrowDaily.end == at(2026, Calendar.JANUARY, 7, 1, 0),
                "daily migration keeps the next end across midnight");

        check(Guard.pardonAdjustedReason(1, true) == 0, "pardon waives the schedule");
        check(Guard.pardonAdjustedReason(4, true) == 0, "pardon waives app usage quota");
        check(Guard.pardonAdjustedReason(5, true) == 0, "pardon waives daily quota exhaustion");
        check(Guard.pardonAdjustedReason(2, true) == 0, "pardon waives study linkage");
        check(Guard.pardonAdjustedReason(3, true) == 0, "pardon waives punishment");
        check(Guard.pardonAdjustedReason(6, true) == 0, "pardon waives key gates");
        check(Guard.pardonAdjustedReason(1, false) == 1, "expiry restores schedule freeze");
        check(TemporaryPardon.HOUR_DURATION_MS == 4L * 60 * 60 * 1000,
                "hour card lasts four hours");
        check(TemporaryPardon.DEFAULT_DAY_DURATION_MS == 4L * 60 * 60 * 1000,
                "day card defaults to four hours");
        check(TemporaryPardon.MAX_DAY_CARDS == 3, "three day cards per week");
        check(TemporaryPardon.dayRemaining(0) == 3, "three cards available at week start");
        check(TemporaryPardon.dayRemaining(1) == 2, "one use leaves two cards");
        check(TemporaryPardon.dayRemaining(3) == 0, "three uses exhaust the week");
        check(TemporaryPardon.dayRemaining(5) == 0, "over-count clamps at zero");
        check(TemporaryPardon.totalUsed(false, 0, 2) == 2,
                "legacy installs seed total usage from the current week");
        check(TemporaryPardon.totalUsed(true, 7, 2) == 7,
                "stored total usage wins over the weekly count");
        check(TemporaryPardon.totalUsed(true, 0, 2) == 0,
                "stored total usage is authoritative even when zero");
        check(TemporaryPardon.incrementTotal(0) == 1, "first use records one");
        check(TemporaryPardon.incrementTotal(2) == 3, "third use records three");
        check(TemporaryPardon.incrementTotal(Integer.MAX_VALUE) == Integer.MAX_VALUE,
                "total usage does not overflow");
        check("2026-12".equals(TemporaryPardon.monthKey(
                        calendar(2026, Calendar.DECEMBER, 25, 22, 0))),
                "month key renders the current year and month");
        check("2027-01".equals(TemporaryPardon.monthKey(
                        calendar(2027, Calendar.JANUARY, 1, 0, 0))),
                "month key pads a single-digit month");
        check("2027".equals(TemporaryPardon.yearKey(
                        calendar(2027, Calendar.JANUARY, 1, 0, 0))),
                "year key renders the current year");
        check(TemporaryPardon.periodCount(true, 4) == 4,
                "same-period usage is shown");
        check(TemporaryPardon.periodCount(false, 4) == 0,
                "different-period usage resets to zero");
        check(TemporaryPardon.periodCount(true, -3) == 0,
                "negative period usage clamps to zero");
        check(TemporaryPardon.stackedEnd(2000L, 1000L, 500L) == 2500L,
                "stacking extends from the active end, not from now");
        check(TemporaryPardon.stackedEnd(500L, 1000L, 500L) == 1500L,
                "expired window starts a fresh period from now");
        check(TemporaryPardon.stackedEnd(0L, 1000L, 500L) == 1500L,
                "missing window starts from now");
        check(TemporaryPardon.stackedEnd(Long.MAX_VALUE - 10L, 1000L, 500L) == Long.MAX_VALUE,
                "stacked end clamps at Long.MAX_VALUE");
        check(TemporaryPardon.MAX_DAY_DURATION_MS == 24L * 60 * 60 * 1000,
                "day card can be stretched to one day");
        check(TemporaryPardon.MIN_DAY_DURATION_MS == 60_000L,
                "day card can be shortened to one minute");
        check(TemporaryPardon.clampDayDuration(0L) == TemporaryPardon.MIN_DAY_DURATION_MS,
                "invalid short durations clamp to one minute");
        check(TemporaryPardon.clampDayDuration(48L * 60 * 60 * 1000) == TemporaryPardon.MAX_DAY_DURATION_MS,
                "invalid long durations clamp to one day");
        check(TemporaryPardon.durationText(12L * 60 * 60 * 1000).equals("12 小时"),
                "twelve hours renders as hours");
        check(TemporaryPardon.durationText(90L * 60 * 1000).equals("1 小时 30 分钟"),
                "mixed duration renders hours and minutes");
        check(TemporaryPardon.durationText(45L * 60 * 1000).equals("45 分钟"),
                "short duration renders minutes");
        check(TemporaryPardon.MAX_HOUR_APPS == 3, "hour card caps apps at three");
        check(TemporaryPardon.count(true) == 1, "an available weekly pardon card has quantity one");
        check(TemporaryPardon.count(false) == 0, "a used weekly pardon card has quantity zero");
        check("2026-12-06".equals(PenaltyStore.weekKey(
                        calendar(2026, Calendar.DECEMBER, 6, 0, 0))),
                "Sunday midnight starts the shared card week");
        check("2026-12-06".equals(PenaltyStore.weekKey(
                        calendar(2026, Calendar.DECEMBER, 12, 23, 59))),
                "Saturday night remains in the card week");
        check("2026-12-13".equals(PenaltyStore.weekKey(
                        calendar(2026, Calendar.DECEMBER, 13, 0, 0))),
                "next Sunday starts a fresh card week");
        TemporaryPardon.Window allDay = new TemporaryPardon.Window(
                Collections.singleton("*"), monday2300, tuesday0100);
        check(TemporaryPardon.covers(allDay, "com.example.any"), "day card covers any managed app");

        System.out.println("TemporaryPardon: " + checks + " checks passed");
    }

    private static Calendar calendar(int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(year, month, day, hour, minute, 0);
        return c;
    }
}
