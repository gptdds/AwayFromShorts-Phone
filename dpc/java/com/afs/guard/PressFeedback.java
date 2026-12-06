package com.afs.guard;

import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

/**
 * 按压反馈：按下陷落、松开回弹。
 *
 * 「纸面物理」的第一条规则 —— 位移用弹簧。纸有质量，按下去会陷，松开要震一下才落回原位，
 * 所以回弹走 {@link Motion#SETTLE}（约 25% 过冲），而不是普通缓出。
 *
 * 四条约束：
 *   1. 减弱动效时不做形变，只保留 {@link ActionFeedback} 的静态变色 —— 仍然要能看出「按到了」；
 *   2. 手指一旦开始滑动就立刻回弹，避免出现「压扁的一行跟着滚」；
 *   3. 触觉走 {@link View#performHapticFeedback}，不需要 VIBRATE 权限；
 *   4. 不消费触摸事件（恒返回 false），pressed 态与 click 仍由 View 自己处理。
 *
 * 注意：bind 会占用 View 的 OnTouchListener。全项目当前没有任何 View 自行设置
 * OnTouchListener（SwipeCardView 等手势都写在 onTouchEvent 里），因此不会冲突；
 * 若将来某处需要自己的触摸监听，改用 onTouchEvent 或把反馈移进该监听。
 */
final class PressFeedback {

    /** 卡片与大按钮。 */
    static final float CARD = .965f;
    /** 列表行：整行很宽，形变比例大了文字会跟着抖。 */
    static final float ROW = .98f;
    /** 小图标按钮（34dp 一档）：面积小，比例不放大就看不出来。 */
    static final float ICON = .90f;

    private PressFeedback() { }

    /** 卡片与大按钮：按下陷落 + 轻触觉。 */
    static void card(View view) {
        bind(view, CARD, HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** 列表行：只形变不震 —— 滚动时手指必然先落在某一行上，震动会变成噪音。 */
    static void row(View view) {
        bind(view, ROW, 0);
    }

    /** 图标按钮：小面积放大形变比例。 */
    static void icon(View view) {
        bind(view, ICON, HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** 破坏性操作（删除 / 重置 / 移入回收站）：用更重的触觉让人意识到这不是普通点击。 */
    static void destructive(View view) {
        bind(view, CARD, HapticFeedbackConstants.LONG_PRESS);
    }

    /**
     * 主动声明「这个 View 不要挂按压反馈」。
     * 给自带手势、或已经自己挂了 OnTouchListener 的 View 用，sweep 见到就跳过。
     */
    static void skip(View view) {
        if (view != null) {
            view.setTag(R.id.afs_press_bound, Boolean.FALSE);
        }
    }

    /**
     * 给一棵视图树里「可点但还没有按压反馈」的 View 补上反馈。
     *
     * 工厂方法只覆盖 card / tile / iconButton / settingsButton 四类构件，而各页面里
     * 直接 new 出来再 setOnClickListener 的有两百多处（冻结看板 36 处、打卡 24 处…），
     * 手工逐个挂既漏又难维护。这里做一次性兜底，由 {@link ThemedActivity} 在布局后扫一遍。
     *
     * 四条保守规则：
     *   1. 只碰标准控件（TextView / ImageView / ViewGroup）。本包的自绘 View 一律跳过 ——
     *      它们的手势写在 onTouchEvent 里，缩放会破坏原有语义。
     *   2. 复选框、输入框、滑杆、列表与滚动容器本身不碰：它们自带交互反馈。
     *   3. 尺寸未知（还没测量）按 row 档：只形变不震。宁可反馈轻一点，也不要在列表里乱震。
     *   4. 标记位非空就跳过 —— 已绑过的、以及用 {@link #skip} 主动声明「别碰」的。
     *
     * 注意：Android 没有公开 API 能查一个 View 是否已有 OnTouchListener，所以这里靠标记而不是探测。
     * 全项目目前只有本类设置 OnTouchListener；将来谁要自己挂监听，先调 {@link #skip} 声明，
     * 否则会被这里的兜底覆盖掉。
     */
    static void sweep(ViewGroup root) {
        if (root == null) {
            return;
        }
        for (int i = 0, n = root.getChildCount(); i < n; i++) {
            View child = root.getChildAt(i);
            if (child == null || child.getVisibility() == View.GONE) {
                continue;
            }
            if (child instanceof ViewGroup) {
                sweep((ViewGroup) child);
            }
            if (!child.isClickable() || child.getTag(R.id.afs_press_bound) != null) {
                continue;
            }
            if (!eligible(child)) {
                continue;
            }
            int extent = Math.max(child.getWidth(), child.getHeight());
            if (extent > 0 && extent <= dp(child, ICON_EXTENT_DP)) {
                icon(child);
            } else {
                row(child);
            }
        }
    }

    /** 小控件判定边长：不超过 48dp 的算图标按钮（面积小，形变比例要放大才看得出来）。 */
    private static final float ICON_EXTENT_DP = 48f;

    private static boolean eligible(View view) {
        if (view instanceof android.widget.CompoundButton
                || view instanceof android.widget.EditText
                || view instanceof android.widget.AbsSeekBar
                || view instanceof android.widget.AdapterView
                || view instanceof android.widget.ScrollView
                || view instanceof android.widget.HorizontalScrollView) {
            return false;
        }
        // 手势卡面：滑动删除/翻卡的位移全在 onTouchEvent 里，叠加按压缩放会打架。
        if (view instanceof SwipeCardView || view instanceof StudyCardSurface) {
            return false;
        }
        return view instanceof android.widget.TextView
                || view instanceof android.widget.ImageView
                || view instanceof ViewGroup;
    }

    private static float dp(View view, float value) {
        return value * view.getResources().getDisplayMetrics().density + .5f;
    }

    private static void bind(final View view, final float pressedScale, final int haptic) {
        if (view == null) {
            return;
        }
        // 标记在最前面打：工厂挂过的、以及被判定跳过（已带缩放变换）的，都不再被 sweep 反复尝试。
        view.setTag(R.id.afs_press_bound, Boolean.TRUE);
        // 本身已带缩放变换的 View 不碰：形变会破坏它原本的动画语义。
        if (Math.abs(view.getScaleX() - 1f) > .01f || Math.abs(view.getScaleY() - 1f) > .01f) {
            return;
        }
        final int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        view.setOnTouchListener(new View.OnTouchListener() {
            private boolean pressing;
            private float downX, downY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (!MotionPolicy.enabled(v.getContext())) {
                    if (pressing) {
                        pressing = false;
                        v.animate().cancel();
                        v.setScaleX(1f);
                        v.setScaleY(1f);
                    }
                    return false;
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        // 工厂方法里是无条件 bind 的：只有最终真的可点的 View 才响应。
                        // setOnClickListener 会把 clickable 置真，而触摸发生在渲染之后，
                        // 所以这里的判断看到的已经是最终状态。
                        if (!v.isClickable()) {
                            return false;
                        }
                        pressing = true;
                        downX = event.getX();
                        downY = event.getY();
                        v.animate().cancel();
                        v.animate().scaleX(pressedScale).scaleY(pressedScale)
                                .setDuration(MotionPolicy.duration(v.getContext(), Motion.PRESS))
                                .setInterpolator(Motion.OUT)
                                .start();
                        if (haptic != 0) {
                            v.performHapticFeedback(haptic);
                        }
                        break;
                    case MotionEvent.ACTION_MOVE:
                        // 超出触摸容差即视为开始滚动或拖拽，立刻松手。
                        if (pressing && (Math.abs(event.getX() - downX) > slop
                                || Math.abs(event.getY() - downY) > slop)) {
                            pressing = false;
                            release(v);
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (pressing) {
                            pressing = false;
                            release(v);
                        }
                        break;
                    default:
                        break;
                }
                return false;
            }

            private void release(View v) {
                v.animate().cancel();
                v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(MotionPolicy.duration(v.getContext(), Motion.ENTER))
                        .setInterpolator(Motion.SETTLE)
                        .start();
            }
        });
    }
}
