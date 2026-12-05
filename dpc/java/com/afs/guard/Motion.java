package com.afs.guard;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
/**
 * Framework-only motion tokens. Callers must also apply MotionPolicy.
 *
 * 曲线分两类，不能混用：
 *   位置类（OUT / OUT_SOFT / IN / IN_OUT / SETTLE / UNFOLD）—— 纸有质量，位移要带速度曲线；
 *   透明度类（FADE）—— 没有质量，线性起步即可，和位移叠加时前段才不会闪。
 *
 * SETTLE 是本项目「纸面物理」的核心：终点前过冲约 25% 再落定，
 * 纸落到桌面上那一下的余震。比 OUT 活，比弹性回弹克制。
 */
final class Motion {
    static final Interpolator OUT=new PathInterpolator(.16f,1f,.30f,1f);
    static final Interpolator OUT_SOFT=new PathInterpolator(.33f,1f,.68f,1f);
    static final Interpolator IN=new PathInterpolator(.70f,0f,.84f,0f);
    static final Interpolator IN_OUT=new PathInterpolator(.65f,0f,.35f,1f);
    /** 位移专用：轻微过冲后落定，用于按压回弹、元素入场落位。 */
    static final Interpolator SETTLE=new PathInterpolator(.20f,1.25f,.40f,1f);
    /** 容器展开：先蓄力再推开，用于面板、进度条生长。 */
    static final Interpolator UNFOLD=new PathInterpolator(.45f,.05f,.20f,1f);
    /** 透明度专用：匀速起步，避免与位移曲线叠加时前段闪烁。 */
    static final Interpolator FADE=new PathInterpolator(.40f,0f,.60f,1f);
    /** 按下瞬间；短到只够让手指确认"按到了"。 */
    static final long PRESS=70;
    /** 面板/抽屉升降。 */
    static final long PANEL=340;
    static final long TAP=120, ENTER=200, EXIT=160, PAGE=280;
    private Motion(){}
}
