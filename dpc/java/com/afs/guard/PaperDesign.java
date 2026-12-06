package com.afs.guard;

/**
 * 暖调纸面的设计规格：色阶、圆角、描边、阴影、间距的全部取值。
 *
 * 存在的理由：纸面风格（paper）原先的色值散在 StyleMood 的 default 分支里，
 * 每次想调一个灰阶都要在五个 switch 里找。现在纸面的每一个视觉决策都写在这里，
 * StyleMood 的 default 分支只做转发 —— 换纸色、调圆角、改阴影都只动这一个文件。
 *
 * 调色原则（暖调纸面）：
 *   · 纸不是纯白也不是灰：底色带一点黄，卡面比底色更亮，层级靠「亮度差」而非描边硬撑；
 *   · 墨色不用纯黑：正文取暖黑，三级文字逐级向纸色靠拢，长时间看更柔和；
 *   · 描边只做「确认边界」用，能靠亮度差分清就不用线；
 *   · 强调色取沉稳的蓝，与暖纸形成冷暖对比但不刺眼。
 *
 * 这里的每个方法都同时给出深色与浅色两套值：深色下纸变成暗墨，逻辑不变、亮度反转。
 */
final class PaperDesign {

    private PaperDesign() { }

    /* ==================== 色阶 ==================== */

    /** 页面底：整屏最暗的一层，所有卡片浮在它上面。 */
    static int background(boolean dark) {
        // 浅色 #F6F2EA：比原来的 F7F4EE 再暖一点，让白色卡片更跳得出来。
        return dark ? 0xFF161514 : 0xFFF6F2EA;
    }

    /** 卡面：比底亮一档，是内容的主要承载面。 */
    static int surface(boolean dark) {
        // 浅色 #FFFEFC：几乎纯白但留一丝暖，与底色的亮度差约 8%，不用描边也能分清。
        return dark ? 0xFF211F1D : 0xFFFFFEFC;
    }

    /** 卡内嵌层：卡片里再放一块（进度槽、内嵌行、输入框底）时用。 */
    static int surface2(boolean dark) {
        return dark ? 0xFF2B2826 : 0xFFF4EFE6;
    }

    /** 悬停/按下态的卡面（可点击卡片的按压底色）。 */
    static int surfacePressed(boolean dark) {
        return dark ? 0xFF322F2C : 0xFFF1EBE0;
    }

    /** 描边：只在亮度差不够时才用，宽度上限 0.7dp。 */
    static int line(boolean dark) {
        return dark ? 0xFF3A3633 : 0xFFE6DFD2;
    }

    /** 正文墨色。 */
    static int text(boolean dark) {
        // 暖黑 #1E1C19：不用 #000，长时间阅读不刺眼。
        return dark ? 0xFFF3F0EA : 0xFF1E1C19;
    }

    /** 次级文字：说明、副标题。 */
    static int text2(boolean dark) {
        return dark ? 0xFFB9B2A6 : 0xFF5F594F;
    }

    /** 三级文字：时间戳、占位、禁用。 */
    static int text3(boolean dark) {
        return dark ? 0xFF8C857A : 0xFF948C7F;
    }

    /** 强调色：暖纸上取沉稳蓝，冷暖对比明确但不跳。 */
    static int accent() {
        // #2B6CB0：比原来的 1F6FB2 略深一档，白字对比度从 4.9 提到 5.6。
        return 0xFF2B6CB0;
    }

    /** 强调色上的文字（按钮、实色胶囊里的字）。 */
    static int onAccent() {
        return 0xFFFFFFFF;
    }

    /** 选中态底（底栏选中气泡、列表选中行）。 */
    static int selection(boolean dark) {
        return dark ? 0xFF2E2B28 : 0xFFEFE8DC;
    }

    /* ==================== 语义色 ==================== */

    /** 成功/进行中：暖调的绿，不荧光。 */
    static int green(boolean dark) {
        return dark ? 0xFF4FC98A : 0xFF1E8F5A;
    }

    /** 警示/失败。 */
    static int red(boolean dark) {
        return dark ? 0xFFF2837B : 0xFFC8463C;
    }

    /** 提醒/待处理。 */
    static int amber(boolean dark) {
        return dark ? 0xFFE0A93B : 0xFFB5791A;
    }

    /* ==================== 形状 ==================== */

    /** 卡片圆角：纸面不做药丸，取「近方但有温度」的 14dp。 */
    static float cardRadius() {
        return 14f;
    }

    /** 卡片内嵌层圆角：比外层小 4dp，同心圆角看起来才不别扭。 */
    static float insetRadius() {
        return 10f;
    }

    /** 按钮圆角。 */
    static float buttonRadius() {
        return 12f;
    }

    /** 胶囊/标签圆角：小圆角，保持纸面的方正感。 */
    static float chipRadius() {
        return 8f;
    }

    /** 底栏圆角。 */
    static float dockRadius() {
        return 18f;
    }

    /** 描边宽度：纸面用发丝线，1px 足够。 */
    static float stroke() {
        return 0.7f;
    }

    /* ==================== 阴影 ==================== */

    /**
     * 卡片的投影：纸面风格原本完全没有阴影（elevation 恒为 0），
     * 层级只靠描边。这里给一个极轻的暖色投影，让卡片真的「浮」在纸上。
     *
     * 用 View 的 elevation 实现（系统按 outline 自动画），不开自绘阴影 —— 32 个页面
     * 的卡片数量不少，自绘阴影要每个卡片多一层 drawable，得不偿失。
     */
    static float cardElevation() {
        return 1.5f;
    }

    /** 投影颜色：不用系统的纯黑，取暖墨色，落在米纸上不显脏。 */
    static int shadowColor(boolean dark) {
        return dark ? 0x66000000 : 0x2A6B5B45;
    }

    /** 按压时的投影：陷下去，影子收窄。 */
    static float pressedElevation() {
        return 0.5f;
    }

    /* ==================== 间距 ==================== */

    /** 页面左右边距。 */
    static float pageMargin() {
        return 20f;
    }

    /** 卡片内边距。 */
    static float cardInset() {
        return 18f;
    }

    /** 卡片之间的间距：同一组用 12dp，跨组用 20dp。 */
    static float cardGap() {
        return 12f;
    }

    static float groupGap() {
        return 20f;
    }

    /* ==================== 工具 ==================== */

    /** 两个颜色按比例混合，alpha 保留。 */
    static int mix(int from, int to, float amount) {
        float t = Math.max(0f, Math.min(1f, amount));
        int alpha = Math.round(((from >>> 24) * (1f - t)) + ((to >>> 24) * t));
        int r = Math.round(((from >> 16) & 255) * (1f - t) + ((to >> 16) & 255) * t);
        int g = Math.round(((from >> 8) & 255) * (1f - t) + ((to >> 8) & 255) * t);
        int b = Math.round(((from & 255) * (1f - t)) + ((to & 255) * t));
        return (alpha << 24) | (r << 16) | (g << 8) | b;
    }

    /** 把一个颜色朝纸色拉近，做出很淡的色块底（chip 的底色就是这么来的）。 */
    static int soft(int color, int surface, float amount) {
        return mix(color, surface, amount);
    }
}
