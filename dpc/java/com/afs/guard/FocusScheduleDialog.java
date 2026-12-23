package com.afs.guard;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.DialogInterface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * 「定时专注」设置框：番茄钟页和禁忌卡设置页共用这一份。
 *
 * <p>写进 {@link FocusSchedule}，保存后立刻重排闹钟。开启后到点自动打开番茄钟，
 * 并按「专注模式」开始一轮 —— 设备所有者下会锁定，倒计时结束才解锁。</p>
 */
final class FocusScheduleDialog {

    private FocusScheduleDialog() {
    }

    static void show(final Activity host, final Ui look, final Runnable after) {
        if (host == null || host.isFinishing()) return;

        final boolean[] on = {FocusSchedule.enabled(host)};
        final int[] hour = {FocusSchedule.hour(host)};
        final int[] minute = {FocusSchedule.minute(host)};
        final int[] minutes = {FocusSchedule.minutes(host)};
        final int[] days = {FocusSchedule.days(host)};

        LinearLayout sheet = new LinearLayout(host);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(look.dp(18), look.dp(4), look.dp(18), look.dp(4));

        TextView note = text(host, look,
                T.s("到点自动打开番茄钟，并开始一轮专注。设备所有者下会锁定在本页，倒计时结束才解锁；没有设备所有者权限时只能拦住返回键，还需要允许悬浮窗，否则系统可能拦掉后台自动打开。与番茄钟页的定时专注是同一份设置。"),
                12, look.text2());
        note.setLineSpacing(look.dp(2), 1f);
        note.setPadding(look.dp(12), look.dp(10), look.dp(12), look.dp(10));
        note.setBackground(look.round(look.surface2(), 13));
        sheet.addView(note, gap(look, 10));

        final CheckBox enable = new CheckBox(host);
        enable.setText(T.s("启用定时专注"));
        enable.setTextSize(15);
        enable.setTextColor(look.text());
        enable.setChecked(on[0]);
        enable.setMinHeight(look.dp(48));
        sheet.addView(enable);

        final TextView timeValue = text(host, look, "", 15, look.text());
        final LinearLayout timeRow = row(host);
        timeRow.addView(text(host, look, T.s("开始时间"), 15, look.text()),
                new LinearLayout.LayoutParams(0, -2, 1f));
        timeRow.addView(timeValue);
        timeRow.addView(text(host, look, "›", 20, look.text3()));
        timeRow.setMinimumHeight(look.dp(48));
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        sheet.addView(timeRow, gap(look, 2));

        final TextView lengthValue = text(host, look, "", 15, look.text());
        final LinearLayout lengthRow = row(host);
        lengthRow.addView(text(host, look, T.s("专注时长"), 15, look.text()),
                new LinearLayout.LayoutParams(0, -2, 1f));
        lengthRow.addView(lengthValue);
        lengthRow.addView(text(host, look, "›", 20, look.text3()));
        lengthRow.setMinimumHeight(look.dp(48));
        lengthRow.setGravity(Gravity.CENTER_VERTICAL);
        sheet.addView(lengthRow, gap(look, 2));

        TextView daysTitle = text(host, look, T.s("重复"), 15, look.text());
        daysTitle.setPadding(0, look.dp(10), 0, look.dp(6));
        sheet.addView(daysTitle);

        final LinearLayout daysRow = row(host);
        daysRow.setGravity(Gravity.CENTER_VERTICAL);
        sheet.addView(daysRow, gap(look, 6));

        final TextView preview = text(host, look, "", 12, look.text3());
        preview.setLineSpacing(look.dp(2), 1f);
        preview.setPadding(look.dp(12), look.dp(10), look.dp(12), look.dp(10));
        preview.setBackground(look.round(look.surface2(), 13));
        sheet.addView(preview, gap(look, 4));

        final Runnable refresh = () -> {
            boolean onNow = enable.isChecked();
            on[0] = onNow;
            timeValue.setText(String.format(Locale.US, "%02d:%02d", hour[0], minute[0]));
            lengthValue.setText(T.f("%d 分钟", minutes[0]));
            timeRow.setAlpha(onNow ? 1f : .55f);
            lengthRow.setAlpha(onNow ? 1f : .55f);
            daysRow.setAlpha(onNow ? 1f : .55f);
            long now = System.currentTimeMillis();
            if (onNow) {
                long at = FocusSchedule.nextAt(now, hour[0], minute[0], days[0]);
                preview.setText(T.f("下次 %s · %s后开始",
                        FocusSchedule.whenLabel(at, now), FocusPlan.human(at - now)));
            } else {
                preview.setText(T.s("未开启：番茄钟不会自动开始，仍可随时手动计时。"));
            }
        };

        final Runnable[] paintDays = new Runnable[1];
        paintDays[0] = () -> {
            daysRow.removeAllViews();
            for (int i = 0; i < 7; i++) {
                final int bit = 1 << i;
                boolean picked = (days[0] & bit) != 0;
                String label = T.s(Rule.DAY_NAMES[i]);
                TextView chip = picked
                        ? look.chipSolid(label, look.onAccent(), look.accent())
                        : look.chip(label, look.text(), look.surface2());
                chip.setGravity(Gravity.CENTER);
                chip.setOnClickListener(v -> {
                    if ((days[0] & bit) != 0 && Integer.bitCount(days[0]) == 1) {
                        toast(host, T.s("至少保留一天"));
                        return;
                    }
                    days[0] = FocusSchedule.saneDays(days[0] ^ bit);
                    paintDays[0].run();
                    refresh.run();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, look.dp(38), 1f);
                if (i > 0) lp.leftMargin = look.dp(4);
                daysRow.addView(chip, lp);
            }
        };

        enable.setOnCheckedChangeListener((button, checked) -> refresh.run());
        timeRow.setOnClickListener(v -> {
            int h = hour[0], m = minute[0];
            TimePickerDialog picker = new TimePickerDialog(host, (view, hourOfDay, minuteOfHour) -> {
                hour[0] = hourOfDay;
                minute[0] = minuteOfHour;
                refresh.run();
            }, h, m, true);
            picker.setTitle(T.s("定时专注开始时间"));
            picker.show();
        });
        lengthRow.setOnClickListener(v -> editLength(host, look, minutes, refresh));

        paintDays[0].run();
        refresh.run();

        ScrollView scroll = new ScrollView(host);
        scroll.addView(sheet);
        AlertDialog dialog = ThemeStore.dialog(host)
                .setTitle(T.s("定时专注"))
                .setView(scroll)
                .setNegativeButton(T.s("取消"), null)
                .setPositiveButton(T.s("保存"), null)
                .create();
        dialog.setOnShowListener(shown -> dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    if (!FocusSchedule.save(host, on[0], hour[0], minute[0], minutes[0], days[0])) {
                        toast(host, T.s("定时专注未能保存，请重试"));
                        return;
                    }
                    dialog.dismiss();
                    if (after != null) after.run();
                    toast(host, on[0]
                            ? T.f("定时专注已保存 · %s", FocusSchedule.summary(host))
                            : T.s("定时专注已关闭"));
                }));
        dialog.show();
    }

    private static void editLength(Activity host, Ui look, final int[] minutes, Runnable refresh) {
        final EditText input = new EditText(host);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(minutes[0]));
        ThemeStore.dialog(host)
                .setTitle(T.s("专注时长（分钟）"))
                .setMessage(T.f("可填 %d–%d 分钟；默认 %d。",
                        FocusSchedule.MIN_MINUTES, FocusSchedule.MAX_MINUTES, FocusSchedule.DEFAULT_MINUTES))
                .setView(input)
                .setNegativeButton(T.s("取消"), null)
                .setPositiveButton(T.s("确定"), (dialog, which) -> {
                    try {
                        int value = Integer.parseInt(input.getText().toString().trim());
                        if (value < FocusSchedule.MIN_MINUTES || value > FocusSchedule.MAX_MINUTES) {
                            toast(host, T.f("只支持 %d–%d 分钟",
                                    FocusSchedule.MIN_MINUTES, FocusSchedule.MAX_MINUTES));
                            return;
                        }
                        minutes[0] = value;
                        refresh.run();
                    } catch (NumberFormatException error) {
                        toast(host, T.s("没看懂，填个分钟数"));
                    }
                })
                .show();
    }

    private static LinearLayout row(Activity host) {
        LinearLayout line = new LinearLayout(host);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, 0, 0, 0);
        return line;
    }

    private static TextView text(Activity host, Ui look, String value, int size, int color) {
        TextView view = new TextView(host);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private static LinearLayout.LayoutParams gap(Ui look, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = look.dp(bottomDp);
        return lp;
    }

    private static void toast(Activity host, String value) {
        Toast.makeText(host, value == null ? T.s("操作未完成") : value, Toast.LENGTH_SHORT).show();
    }
}
