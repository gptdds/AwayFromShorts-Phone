package com.afs.guard;

/** 总开关与统一调整时段的边界。 */
public final class MasterSwitchTest {
    private static int checks;

    private static void ok(boolean value, String label) {
        checks++;
        if (!value) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        ok(MasterSwitch.allowed(true, true, false, false), "重复开启是幂等的");
        ok(MasterSwitch.allowed(false, true, false, false), "关闭后随时可以从关打到开");
        ok(!MasterSwitch.allowed(true, false, false, false), "时段外不能关");
        ok(MasterSwitch.allowed(true, false, true, false), "调整时段内可以关");
        ok(MasterSwitch.allowed(true, false, false, true), "首次安装宽限期可以关");
        ok(MasterSwitch.allowed(false, true, false, true), "首次安装宽限期可以开");
        ok(MasterSwitch.allowed(false, false, false, false), "重复关闭是幂等的");
        ok(MasterSwitch.allowed(true, true, true, false), "调整时段内重复开启是幂等的");
        ok(MasterSwitch.allowed(false, true, true, false), "调整时段内可以从关打到开");
        ok(MasterSwitch.autoOnDue(0L) == 15L * 60L * 1000L, "关闭后 15 分钟自动开启");
        ok(MasterSwitch.autoOnDue(1_000L) == 901_000L, "自动开启按关闭时刻起算");
        ok(MasterSwitch.autoOnAction(true, 0L, 0L) == MasterSwitch.AUTO_ON_CANCEL,
                "总开关开启时清掉倒计时");
        ok(MasterSwitch.autoOnAction(true, 123L, 0L) == MasterSwitch.AUTO_ON_CANCEL,
                "开启时遗留的倒计时也要清掉");
        ok(MasterSwitch.autoOnAction(false, 0L, 0L) == MasterSwitch.AUTO_ON_NONE,
                "没有倒计时就不自动开启");
        ok(MasterSwitch.autoOnAction(false, 100L, 50L) == MasterSwitch.AUTO_ON_WAIT,
                "未到点继续等待");
        ok(MasterSwitch.autoOnAction(false, 100L, 100L) == MasterSwitch.AUTO_ON_FIRE,
                "到点自动开启");
        ok(MasterSwitch.autoOnAction(false, 100L, 200L) == MasterSwitch.AUTO_ON_FIRE,
                "错过的倒计时立即开启");
        System.out.println("Master switch: " + checks + " checks");
    }
}
