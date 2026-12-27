package com.afs.guard;

/** Daily screen-color policy is independent from learning's freeze decisions. */
final class GrayPolicy {
    private GrayPolicy(){}
    static boolean resolve(boolean screenLimitEnabled,boolean screenExceeded,boolean learningGray){
        // With a daily screen budget, a new day restores color even if study is pending.
        // Preserve the legacy study-color behavior when that budget is disabled.
        return screenLimitEnabled?screenExceeded:learningGray;
    }
    static boolean resolve(boolean screenLimitEnabled,boolean screenExceeded,boolean learningGray,boolean pardonActive){
        // 赦免卡生效期间优先恢复屏幕颜色；结束后再按原规则重新判定。
        if(pardonActive)return false;
        return resolve(screenLimitEnabled,screenExceeded,learningGray);
    }
}
