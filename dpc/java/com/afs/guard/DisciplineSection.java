package com.afs.guard;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 「自律规则」页顶部的通用设置。
 *
 * 这些项原来散在设置页「自律规则」入口下面，现在收进自律规则页并放在最前面：
 * 用户打开这一页就是为了调今天要多紧，不必再回设置页找。
 */
final class DisciplineSection {

    static final class Item {
        final String title;
        final String value;
        final Runnable action;

        Item(String title, String value, Runnable action) {
            this.title = title;
            this.value = value;
            this.action = action;
        }
    }

    private DisciplineSection() {
    }

    static List<Item> items(ThemedActivity a, Ui ui, Runnable refresh) {
        List<Item> out = new ArrayList<>();
        out.add(new Item(T.s("全局按星期停用"), FreezeWeekdayPolicy.summary(a),
                () -> FreezeWeekdayPolicyDialog.show(a, ui, refresh)));
        out.add(new Item(T.s("AI/外部调整"), AiAdjustmentStore.summary(a),
                () -> showAiAdjustmentStats(a, ui)));
        out.add(new Item(T.s("AI 调整协议"), T.s("查看内置协议文本"),
                () -> showAiProtocol(a, ui)));
        out.add(new Item(T.s("学习联动绑定"), LearningBindings.summary(a),
                () -> editLearningBindings(a, ui, refresh)));
        out.add(new Item(T.s("每日重置时间"), CheckinDay.label(a),
                () -> editCheckinResetTime(a, refresh)));
        out.add(new Item(T.s("亮屏时间上限"), ScreenOnLimit.summary(a),
                () -> editScreenOnLimit(a, ui, refresh)));
        out.add(new Item(T.s("冻结前提醒"),
                FreezeWarn.enabled(a) ? T.s("已开启") : T.s("已关闭"),
                () -> toggleFreezeWarn(a, refresh)));
        out.add(new Item(T.s("提醒提前量"), T.f("%d 分钟", FreezeWarn.minutes(a)),
                () -> editFreezeWarnMinutes(a, ui, refresh)));
        out.add(new Item(Lang.t(a, "调整时段", "Adjustment window"), TimeWindow.summary(a),
                () -> TimeWindow.pick(a, refresh)));
        out.add(new Item(Lang.t(a, "断网调整时段", "Cut-off adjustment window"),
                NetWindow.summary(a), () -> {
                    // 时段本身也是设置：能随便改时段就等于绕过了断网的锁。
                    if (NetWindow.canEdit(a)) NetWindow.pick(a, refresh);
                }));
        return out;
    }

    private static void editCheckinResetTime(ThemedActivity a, Runnable refresh) {
        if (!requireQuotaEditWindow(a)) return;
        android.app.TimePickerDialog picker = new android.app.TimePickerDialog(a,
                (view, hour, minute) -> {
                    if (!requireQuotaEditWindow(a)) return;
                    if (!CheckinDay.saveTime(a, hour, minute)) {
                        toast(a, T.s("重置时间未能保存，请重试"));
                        return;
                    }
                    toast(a, T.s("每日重置时间已改为 ") + CheckinDay.label(a));
                    refresh.run();
                }, CheckinDay.hour(a), CheckinDay.minute(a), true);
        picker.setTitle(T.s("每日重置时间"));
        picker.setMessage(T.s("每天到这个时刻，打卡、番茄钟、屏幕使用和本地统计翻到新的一天；时间额度改为跟随「调整时段」的起点重置。已写好的日期不会被改写。"));
        picker.show();
    }

    private static void showAiAdjustmentStats(ThemedActivity a, Ui ui) {
        ThemeStore.dialog(a)
                .setTitle(T.s("AI/外部调整统计"))
                .setMessage(AiAdjustmentStore.detail(a))
                .setNeutralButton(T.s("查看协议"), (dialog, which) -> showAiProtocol(a, ui))
                .setPositiveButton(T.s("知道了"), null)
                .show();
    }

    private static void showAiProtocol(ThemedActivity a, Ui ui) {
        ScrollView scroll = new ScrollView(a);
        TextView text = new TextView(a);
        text.setText(AiProtocol.read(a));
        text.setTextSize(13);
        text.setTextColor(ui.text());
        text.setLineSpacing(ui.dp(3), 1f);
        text.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12));
        scroll.addView(text);
        ThemeStore.dialog(a)
                .setTitle(T.s("AI 调整协议"))
                .setView(scroll)
                .setPositiveButton(T.s("知道了"), null)
                .show();
    }

    private static void editScreenOnLimit(ThemedActivity a, Ui ui, Runnable refresh) {
        if (!requireQuotaEditWindow(a)) return;
        int[] presets = {60, 120, 180, 240, 360, 480};
        final String[] labels = new String[presets.length + 2];
        labels[0] = T.s("关闭");
        for (int i = 0; i < presets.length; i++) {
            labels[i + 1] = T.f("每天 %d 小时", presets[i] / 60);
        }
        labels[labels.length - 1] = T.s("自定义…");
        ThemeStore.dialog(a)
                .setTitle(T.s("亮屏时间上限"))
                .setItems(labels, (dialog, which) -> {
                    if (!requireQuotaEditWindow(a)) return;
                    if (which == 0) {
                        ScreenOnLimit.configure(a, false, ScreenOnLimit.minutes(a));
                        refresh.run();
                    } else if (which <= presets.length) {
                        ScreenOnLimit.configure(a, true, presets[which - 1]);
                        refresh.run();
                    } else {
                        customScreenOnLimit(a, ui, refresh);
                    }
                }).show();
    }

    private static void customScreenOnLimit(ThemedActivity a, Ui ui, Runnable refresh) {
        if (!requireQuotaEditWindow(a)) return;
        final EditText input = new EditText(a);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint(T.s("分钟，例如 150"));
        input.setText(String.valueOf(ScreenOnLimit.minutes(a)));
        input.setSelectAllOnFocus(true);
        int pad = ui.dp(18);
        android.widget.FrameLayout box = new android.widget.FrameLayout(a);
        box.setPadding(pad, ui.dp(4), pad, 0);
        box.addView(input, new android.widget.FrameLayout.LayoutParams(-1, -2));
        AlertDialog dialog = ThemeStore.dialog(a)
                .setTitle(T.s("自定义亮屏上限"))
                .setMessage(T.f("每天累计亮屏达到这个时长后，整机自动变灰；%s恢复。",
                        DayBoundary.label(a)))
                .setView(box)
                .setNegativeButton(T.s("取消"), null)
                .setPositiveButton(T.s("保存"), null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    if (!requireQuotaEditWindow(a)) return;
                    int minutes;
                    try {
                        minutes = Integer.parseInt(input.getText().toString().trim());
                    } catch (NumberFormatException error) {
                        toast(a, T.s("请输入 5–1440 之间的分钟数"));
                        return;
                    }
                    if (minutes < 5 || minutes > 24 * 60) {
                        toast(a, T.s("请输入 5–1440 之间的分钟数"));
                        return;
                    }
                    ScreenOnLimit.configure(a, true, minutes);
                    dialog.dismiss();
                    refresh.run();
                }));
        dialog.show();
    }

    private static boolean requireQuotaEditWindow(ThemedActivity a) {
        if (DailyQuotaStore.editable(a)) return true;
        toast(a, T.f("自律规则只在调整时段 %s 内可修改", TimeWindow.label(a)));
        return false;
    }

    private static void toggleFreezeWarn(ThemedActivity a, Runnable refresh) {
        if (!DailyQuotaStore.editable(a)) {
            toast(a, T.f("自律规则只在调整时段 %s 内可修改", TimeWindow.label(a)));
            return;
        }
        boolean enabled = !FreezeWarn.enabled(a);
        FreezeWarn.setEnabled(a, enabled);
        if (enabled && !RestReminderActivity.backgroundAllowed(a)) {
            toast(a, T.s("请允许后台提醒弹窗"));
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + a.getPackageName())));
            } catch (RuntimeException error) {
                toast(a, T.s("请在系统设置中允许悬浮窗"));
            }
        }
        refresh.run();
    }

    private static void editLearningBindings(ThemedActivity a, Ui ui, Runnable refresh) {
        LearningBindings.Binding current = LearningBindings.read(a);

        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(ui.dp(22), ui.dp(6), ui.dp(22), ui.dp(4));

        TextView sourceTitle = new TextView(a);
        sourceTitle.setText(T.s("学习目标来源"));
        sourceTitle.setTextSize(14);
        sourceTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        sourceTitle.setTextColor(ui.text());
        sourceTitle.setPadding(0, ui.dp(8), 0, ui.dp(2));
        panel.addView(sourceTitle);

        CheckBox memory = bindingCheck(a, ui, T.s("记忆"), current.memory);
        CheckBox quiz = bindingCheck(a, ui, T.s("刷题"), current.quiz);
        panel.addView(memory);
        panel.addView(quiz);

        TextView targetTitle = new TextView(a);
        targetTitle.setText(T.s("任务未完成时继续约束"));
        targetTitle.setTextSize(14);
        targetTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        targetTitle.setTextColor(ui.text());
        targetTitle.setPadding(0, ui.dp(14), 0, ui.dp(2));
        panel.addView(targetTitle);

        CheckBox gate = bindingCheck(a, ui, T.s("冻结时段"), current.gate);
        CheckBox quota = bindingCheck(a, ui, T.s("时间限额"), current.quota);
        CheckBox network = bindingCheck(a, ui, T.s("断网"), current.network);
        panel.addView(gate);
        panel.addView(quota);
        panel.addView(network);
        CheckBox reward = bindingCheck(a, ui, T.s("奖励卡"), current.reward);
        panel.addView(reward);

        TextView note = new TextView(a);
        note.setText(T.f("勾选新的绑定可随时保存；取消绑定属于放宽，只在调整时段 %s 内开放。关键应用仍豁免。",
                TimeWindow.label(a)));
        note.setTextSize(12);
        note.setTextColor(ui.text3());
        note.setPadding(0, ui.dp(12), 0, 0);
        panel.addView(note);

        final AlertDialog dialog = ThemeStore.dialog(a)
                .setTitle(T.s("学习联动绑定"))
                .setMessage(T.s("记忆、刷题可以分别触发冻结时段、时间限额、断网和奖励卡。"))
                .setView(panel)
                .setNegativeButton(T.s("取消"), null)
                .setPositiveButton(T.s("保存"), null)
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    LearningBindings.Binding next = new LearningBindings.Binding(
                            memory.isChecked(), quiz.isChecked(), gate.isChecked(),
                            quota.isChecked(), network.isChecked(), reward.isChecked());
                    try {
                        LearningBindings.save(a, next);
                    } catch (RuntimeException error) {
                        toast(a, error.getMessage() == null
                                ? T.s("学习联动绑定未能保存") : error.getMessage());
                        return;
                    }
                    dialog.dismiss();
                    toast(a, T.s("学习联动绑定已保存"));
                    refresh.run();
                }));
        dialog.show();
    }

    private static CheckBox bindingCheck(ThemedActivity a, Ui ui, String label, boolean checked) {
        CheckBox box = new CheckBox(a);
        box.setText(label);
        box.setTextSize(15);
        box.setTextColor(ui.text());
        box.setChecked(checked);
        box.setPadding(0, ui.dp(3), 0, ui.dp(3));
        return box;
    }

    private static void editFreezeWarnMinutes(ThemedActivity a, Ui ui, Runnable refresh) {
        if (!DailyQuotaStore.editable(a)) {
            toast(a, T.f("自律规则只在调整时段 %s 内可修改", TimeWindow.label(a)));
            return;
        }
        final EditText input = new EditText(a);
        input.setSingleLine(true);
        input.setSelectAllOnFocus(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setContentDescription(T.s("冻结前提醒提前量（分钟）"));
        input.setHint(T.f("1–180 分钟，默认 %d 分钟", FreezeWarn.DEFAULT_MINUTES));
        input.setText(String.valueOf(FreezeWarn.minutes(a)));
        input.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8));
        ThemeStore.excludeFont(input);
        final AlertDialog dialog = ThemeStore.dialog(a)
                .setTitle(T.s("提醒提前量"))
                .setMessage(T.s("冻结前多少分钟提醒一次。"))
                .setView(input)
                .setNegativeButton(T.s("取消"), null)
                .setPositiveButton(T.s("保存"), null)
                .create();
        dialog.setOnShowListener(shown ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    int value;
                    try {
                        value = Integer.parseInt(input.getText().toString().trim());
                    } catch (NumberFormatException error) {
                        toast(a, T.f("请填写 %d–%d 之间的整数分钟",
                                FreezeWarn.MIN_MINUTES, FreezeWarn.MAX_MINUTES));
                        return;
                    }
                    if (value < FreezeWarn.MIN_MINUTES || value > FreezeWarn.MAX_MINUTES) {
                        toast(a, T.f("请填写 %d–%d 之间的整数分钟",
                                FreezeWarn.MIN_MINUTES, FreezeWarn.MAX_MINUTES));
                        return;
                    }
                    FreezeWarn.setMinutes(a, value);
                    dialog.dismiss();
                    toast(a, T.f("将在冻结前 %d 分钟提醒", value));
                    refresh.run();
                }));
        dialog.show();
        input.requestFocus();
        input.selectAll();
    }

    private static void toast(ThemedActivity a, String text) {
        Toast.makeText(a, text, Toast.LENGTH_SHORT).show();
    }
}
