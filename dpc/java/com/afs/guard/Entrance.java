package com.afs.guard;

import android.view.View;
import android.view.ViewGroup;

import com.afs.guard.style.EffectQualityManager;

/**
 * 列表错峰入场：子项从下方依次浮起。
 *
 * 「纸面物理」的第二条规则 —— 入场从下方上浮，纸是从下面抽出来的。
 * 错峰的意义不是好看，是给眼睛一个阅读顺序：先看到上面几行，视线自然往下走。
 *
 * 三条硬约束：
 *   1. 只播一次。滚回来的项、被复用重建的项都不重播（{@code afs_entrance_played} 标记）。
 *   2. 错峰上限 8 项。第 9 项起延迟封顶 —— 否则长列表首屏要等一秒才出完。
 *   3. 帧预算降级。{@link EffectQualityManager} 掉到 LOW 或 REDUCED_MOTION 时直接显示，
 *      不设初值也不播动画（LOW 档设备多半是低端机，列表入场最容易掉帧）。
 */
final class Entrance {

    /** 每项上浮的距离。12dp：看得见位移，又不会像整页在滑。 */
    private static final float RISE_DP = 12f;
    /** 相邻两项的延迟差。28ms：能分辨先后，又不至于拖沓。 */
    private static final long STAGGER_MS = 28L;
    /** 参与错峰的最大项数，超出部分直接显示。 */
    private static final int MAX_STAGGERED = 8;

    private Entrance() { }

    /**
     * 让容器里的直接子项错峰入场。
     *
     * @param container 列表容器（LinearLayout / ScrollView 的内容层）
     * @param skip      跳过的子项数。列表顶部常有标题行、分组头这些不该参与动画的固定内容
     */
    static void stagger(ViewGroup container) {
        stagger(container, 0);
    }

    static void stagger(ViewGroup container, int skip) {
        if (container == null || container.getChildCount() <= skip) {
            return;
        }
        boolean animate = MotionPolicy.enabled(container.getContext())
                && EffectQualityManager.resolve(container.getContext()).allowMotion();
        int end = Math.min(container.getChildCount(), skip + MAX_STAGGERED);
        for (int i = skip; i < end; i++) {
            View child = container.getChildAt(i);
            if (child == null || child.getVisibility() != View.VISIBLE) {
                continue;
            }
            if (Boolean.TRUE.equals(child.getTag(R.id.afs_entrance_played))) {
                continue;
            }
            child.setTag(R.id.afs_entrance_played, Boolean.TRUE);
            if (!animate) {
                continue;
            }
            play(child, (i - skip) * STAGGER_MS);
        }
    }

    /**
     * 单项入场。延迟用 withStartDelay 而不是 setStartDelay ——
     * 这样项在等待期间保持可见前的状态，不会先跳一下再开始。
     */
    private static void play(final View child, long delay) {
        child.setTranslationY(dp(child, RISE_DP));
        child.setAlpha(0f);
        child.animate()
                .translationY(0f)
                .alpha(1f)
                .setStartDelay(delay)
                .setDuration(MotionPolicy.duration(child.getContext(), Motion.ENTER))
                .setInterpolator(Motion.SETTLE)
                .start();
    }

    /**
     * 适配器行入场：给 ListView / RecyclerView 的 getView 用。
     *
     * 与 {@link #stagger} 的差别是这里没有容器可遍历，位置由调用方给。
     * 复用行不重播：convertView 上带着「已播过」的标记，滚回来的行直接显示，
     * 否则滚动时每一行都会重新浮起，列表就没法读了。
     */
    static void row(View row, int position) {
        if (row == null || position < 0) {
            return;
        }
        if (Boolean.TRUE.equals(row.getTag(R.id.afs_entrance_played))) {
            return;
        }
        row.setTag(R.id.afs_entrance_played, Boolean.TRUE);
        if (position >= MAX_STAGGERED) {
            return;
        }
        if (!MotionPolicy.enabled(row.getContext())
                || !EffectQualityManager.resolve(row.getContext()).allowMotion()) {
            return;
        }
        play(row, position * STAGGER_MS);
    }

    /**
     * 清掉入场状态。
     *
     * 页面整体重建（切主题、换语言）时调一次，让新内容重新走一遍入场，
     * 否则重建后所有项都带着旧标记，全部直接显示。
     */
    static void reset(ViewGroup container) {
        if (container == null) {
            return;
        }
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (child == null) {
                continue;
            }
            child.setTag(R.id.afs_entrance_played, null);
            child.animate().cancel();
            child.setTranslationY(0f);
            child.setAlpha(1f);
        }
    }

    private static float dp(View view, float value) {
        return value * view.getResources().getDisplayMetrics().density + .5f;
    }
}
