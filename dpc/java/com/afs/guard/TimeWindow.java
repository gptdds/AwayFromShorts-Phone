package com.afs.guard;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * 限额／冻结的「调整时段」：一天里只有这段时间内，每日限额和冻结名单才真正收紧。
 *
 * 断网默认跟随这个时段，也可在 {@link NetWindow} 中切成自定义。方向仍然相反：
 * 这个时段内冻结/限额放开收紧操作，而断网只把它当作暂时放开的例外。
 *
 * 语义只有三条，所有判断都必须走 {@link #contains(long, int, int)}：
 * 1. 左闭右开：[11:00, 12:00) 表示 11:00:00 生效、11:59:59 还在、12:00:00 已经放开。
 * 2. start &gt; end 表示跨午夜（22:00–01:00）。
 * 3. start == end 当成全天生效 —— 唯一能表达「整天都管」的写法，不允许当成空。
 */
public final class TimeWindow {

    static final String SP = "afs_time_window";
    private static final String K_START = "start";
    private static final String K_END = "end";
    private static final String K_CLEARED = "cleared";
    private static final String K_DEFAULT_22_23 = "default_22_23";

    /** 默认 00:00–01:00；用户可在设置中自定义。 */
    public static final int DEFAULT_START = 0;
    public static final int DEFAULT_END = 60;

    private static final int MINUTES = 24 * 60;

    private TimeWindow() {
    }

    private static SharedPreferences sp(Context c) {
        SharedPreferences prefs = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        // 1.71/1.72 开发期曾默认 21:00–22:00；只迁移这一组旧默认值，其他自定义值不动。
        if (!prefs.getBoolean(K_DEFAULT_22_23, false)) {
            int oldStart = prefs.getInt(K_START, DEFAULT_START);
            int oldEnd = prefs.getInt(K_END, DEFAULT_END);
            SharedPreferences.Editor edit = prefs.edit().putBoolean(K_DEFAULT_22_23, true);
            if (oldStart == 21 * 60 && oldEnd == 22 * 60) {
                edit.putInt(K_START, DEFAULT_START).putInt(K_END, DEFAULT_END);
            }
            edit.apply();
        }
        return prefs;
    }

    public static int start(Context c) {
        if (c == null) return DEFAULT_START;
        return effectiveStart(MasterSwitch.enabled(c), cleared(c),
                sane(sp(c).getInt(K_START, DEFAULT_START), DEFAULT_START));
    }

    /**
     * 用户配置的调整时段起点，额度日界跟它走。
     * 总开关关闭时调整时段会清零，这里也就回到 00:00，与设置页显示一致。
     */
    public static int configuredStart(Context c) {
        if (c == null) return DEFAULT_START;
        return sane(sp(c).getInt(K_START, DEFAULT_START), DEFAULT_START);
    }

    public static int end(Context c) {
        if (c == null) return DEFAULT_END;
        return effectiveEnd(MasterSwitch.enabled(c), cleared(c),
                sane(sp(c).getInt(K_END, DEFAULT_END), DEFAULT_END));
    }

    private static int sane(int value, int fallback) {
        return value < 0 || value >= MINUTES ? fallback : value;
    }

    private static boolean cleared(Context c) {
        return c != null && sp(c).getBoolean(K_CLEARED, false);
    }

    static int effectiveStart(boolean masterOn, boolean cleared, int stored) {
        if (!masterOn) return 0;
        return cleared ? DEFAULT_START : stored;
    }

    static int effectiveEnd(boolean masterOn, boolean cleared, int stored) {
        if (!masterOn) return 0;
        return cleared ? DEFAULT_END : stored;
    }

    public static void save(Context c, int start, int end) {
        if (start < 0 || start >= MINUTES || end < 0 || end >= MINUTES) {
            throw new IllegalArgumentException(T.s("时刻只能是 0:00–23:59"));
        }
        if (!canEdit(c)) throw new IllegalStateException(T.f("调整时段只能在 %s 内修改", label(c)));
        if (!sp(c).edit().putInt(K_START, start).putInt(K_END, end)
                .putBoolean(K_CLEARED, false).commit()) {
            throw new IllegalStateException(T.s("调整时段未能保存"));
        }
        // 断网跟随主时段时，改这一处也必须立刻翻隧道。
        NetBlockService.reconcile(c);
    }

    /** 关闭总开关时真正清空，避免旧时段下次开启后悄悄复活。 */
    static void clearForMasterOff(Context c) {
        if (c == null) return;
        if (!sp(c).edit().putInt(K_START, 0).putInt(K_END, 0)
                .putBoolean(K_CLEARED, true).commit()) {
            throw new IllegalStateException(T.s("调整时段未能保存"));
        }
        NetBlockService.reconcile(c);
    }

    /** 清零后重新开启总开关，用默认时段重新建立可编辑窗口；用户已预设则保留。 */
    static void restoreDefaultForMasterOn(Context c) {
        if (c == null) return;
        if (!cleared(c)) {
            NetBlockService.reconcile(c);
            return;
        }
        if (!sp(c).edit().putInt(K_START, DEFAULT_START).putInt(K_END, DEFAULT_END)
                .putBoolean(K_CLEARED, false).commit()) {
            throw new IllegalStateException(T.s("调整时段未能保存"));
        }
        NetBlockService.reconcile(c);
    }

    public static String label(Context c) {
        return clock(start(c)) + "–" + clock(end(c));
    }

    /** 设置页文案：关闭时仍显示清零状态，并附带已预设的时段。 */
    public static String summary(Context c) {
        if (c == null || MasterSwitch.enabled(c)) return label(c);
        String zero = clock(0) + "–" + clock(0);
        if (cleared(c)) return zero;
        int start = presetStart(c);
        int end = presetEnd(c);
        if (start == 0 && end == 0) return zero;
        return zero + T.f(" · 预设 %s–%s", clock(start), clock(end));
    }

    private static int presetStart(Context c) {
        if (cleared(c)) return DEFAULT_START;
        return sane(sp(c).getInt(K_START, DEFAULT_START), DEFAULT_START);
    }

    private static int presetEnd(Context c) {
        if (cleared(c)) return DEFAULT_END;
        return sane(sp(c).getInt(K_END, DEFAULT_END), DEFAULT_END);
    }

    /** 现在在不在时段里。 */
    public static boolean on(Context c) {
        if (c == null) return true;
        if (!MasterSwitch.enabled(c)) return false;
        return contains(GuardClock.now(c).getTimeInMillis(), start(c), end(c));
    }

    /**
     * 调整时段本身能不能改。时段外不允许改时段，否则把时段改成「现在」
     * 就等于绕过了所有只在调整时段开放的收紧操作。首次安装宽限期内放行，
     * 否则刚装完如果不在时段里就连时段都设不了，直接死锁。
     */
    public static boolean canEdit(Context c) {
        if (c == null) return false;
        return editable(MasterSwitch.enabled(c), on(c), Config.inGrace(c));
    }

    /** 总开关关闭时允许先预设；开启后仍只在调整时段内可改。 */
    static boolean editable(boolean masterOn, boolean inWindow, boolean grace) {
        return !masterOn || inWindow || grace;
    }

    public static String clock(int minutes) {
        int value = minutes % MINUTES;
        return String.format(Locale.CHINA, "%02d:%02d", value / 60, value % 60);
    }

    /* ==================== 纯逻辑（离线可测） ==================== */

    static int minuteOf(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
    }

    static boolean contains(long now, int start, int end) {
        if (start == end) return true;
        int minute = minuteOf(now);
        return start < end ? minute >= start && minute < end : minute >= start || minute < end;
    }

    /**
     * 把 [from, to] 和窗口的交集切成若干段，给额度账本按段累计用。
     *
     * 跨午夜的窗口一天最多出现一段，所以从前一天开始扫、最多扫 5 天就够；
     * 中国没有夏令时，{@code 零点 + 分钟数} 就是墙上时间，不用管偏移。
     */
    static List<long[]> segments(long from, long to, int start, int end) {
        List<long[]> out = new ArrayList<long[]>();
        if (to <= from) return out;
        if (start == end) {
            out.add(new long[]{from, to});
            return out;
        }
        Calendar day = Calendar.getInstance();
        day.setTimeInMillis(from);
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.set(Calendar.MILLISECOND, 0);
        day.add(Calendar.DAY_OF_MONTH, -1);          // 跨午夜的窗口可能从前一天开始
        for (int i = 0; i < 5 && day.getTimeInMillis() <= to; i++) {
            long base = day.getTimeInMillis();
            long open = base + start * 60000L;
            long close = start < end ? base + end * 60000L : base + (MINUTES + end) * 60000L;
            long a = Math.max(from, open);
            long b = Math.min(to, close);
            if (b > a) out.add(new long[]{a, b});
            day.add(Calendar.DAY_OF_MONTH, 1);
        }
        return out;
    }

    /* ==================== 选择时段 ==================== */

    /** 存一对起止分钟。调整时段和断网调整时段共用同一套选择器，各自只管怎么落盘。 */
    interface Saver {
        void save(int start, int end) throws RuntimeException;
    }

    /**
     * 调整时段的选择器：改的是限额/冻结闸，与断网无关，所以不用重翻隧道。
     * 非调整时段可以打开选择器查看当前时段，但 {@link #save} 会拒绝写盘 ——
     * 只进不出：能看不能改，想真正修改得等进入调整时段。
     */
    public static void pick(final Activity host, final Runnable after) {
        boolean masterOn = MasterSwitch.enabled(host);
        if (masterOn && !canEdit(host)) {
            android.widget.Toast.makeText(host,T.f("调整时段只能在 %s 内修改",label(host)),android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        pickSlots(host, masterOn ? start(host) : presetStart(host),
                masterOn ? end(host) : presetEnd(host), new Saver() {
            @Override
            public void save(int start, int end) {
                TimeWindow.save(host, start, end);
            }
        }, () -> {
            if (after != null) after.run();
            if (!MasterSwitch.enabled(host)) {
                toast(host, T.s("调整时段已预设，开启总开关后生效"));
            }
        });
    }

    /**
     * 两段式选择：先选开始，再选结束。半小时一档 —— 这个功能调的是「危险的几小时」，
     * 精确到分没有意义，反而让人在 47 个选项里找。
     */
    static void pickSlots(final Activity host, int openAt, int closeAt,
                          final Saver saver, final Runnable after) {
        if (host == null || host.isFinishing()) return;
        final String[] slots = new String[48];
        for (int i = 0; i < slots.length; i++) slots[i] = clock(i * 30);
        ThemeStore.dialog(host)
                .setTitle(T.s("从几点开始"))
                .setSingleChoiceItems(slots, Math.min(openAt / 30, 47), (dialog, which) -> {
                    dialog.dismiss();
                    final int chosenStart = which * 30;
                    ThemeStore.dialog(host)
                            .setTitle(T.s("到几点结束"))
                            .setSingleChoiceItems(slots, Math.min(closeAt / 30, 47), (endDialog, item) -> {
                                endDialog.dismiss();
                                try {
                                    saver.save(chosenStart, item * 30);
                                } catch (RuntimeException error) {
                                    toast(host, error.getMessage());
                                    return;
                                }
                                if (after != null) after.run();
                            })
                            .setNegativeButton(T.s("取消"), null)
                            .show();
                })
                .setNegativeButton(T.s("取消"), null)
                .show();
    }

    static void toast(Activity host, String value) {
        try {
            android.widget.Toast.makeText(host, value == null ? T.s("操作未完成") : value,
                    android.widget.Toast.LENGTH_SHORT).show();
        } catch (RuntimeException ignored) {
        }
    }
}
