package com.afs.guard;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Calendar;
import java.util.Set;

/**
 * 主界面：只看状态，不进列表。
 *
 * 版式照手机里「Voyage 工具箱」那套重排的：
 * 顶栏品牌 + 主题切换 → 问候大标题 + 日期 → 状态卡 → 打卡主卡（整块蓝）
 * → 「快捷」彩色图标格 → 结果卡 → 底部说明。
 * 视觉基线在 {@link Ui} 里，四个页面共用同一组色值和圆角。
 *
 * 应用一多，把每个应用都铺在首页就得一直往下滑 —— 那本来是个"黑名单"，
 * 平时不需要看。所以这里只留状态和几个动作，
 * 黑名单和每条时段都在 {@link FreezeBoardActivity} 里，一行一个。
 *
 * 打卡页 {@link CheckinActivity} 并进来了（原来是两个 App）：
 * 学习目标和"到点冻结"本来就是同一件事的两面，分开放反而要多装一个图标。
 * 并进来还有个实打实的好处 —— 打完卡能在同一个进程里立刻解闸，
 * 不用等 Gist 往返和 10 分钟的拉取节流。
 */
public class MainActivity extends ThemedActivity {

    /**
     * 打卡页是否在前台。打卡页接管桌面入口后，GrayMode 的判定跟着它走：
     * 页面可见时不用把整台手机压成灰色，用户正在看的就是打卡页本身。
     */
    /** 打卡页和首页都能声明「学习台在前台」；两页切换不因 onPause 顺序误判。 */
    private static final Set<Object> homeOwners =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<Object, Boolean>());

    public static synchronized void enterHome(Object owner) {
        homeOwners.add(owner);
    }

    public static synchronized void leaveHome(Object owner) {
        homeOwners.remove(owner);
    }

    public static synchronized boolean isHomeVisible() {
        return !homeOwners.isEmpty();
    }

    private Ui ui;
    private ToolShelf toolShelf;

    private ScrollView scroll;
    private LinearLayout homeRoot;
    private TextView statusText;
    private MainDisplayCount.Counter displayCounter=Guard::suspendedCount;
    private long displayGeneration,displaySequence,displayPublished;
    private boolean displayActive,displayCountFailed,statusOwner;
    private Integer displayBlockedCount;
    private int statusTotal,statusKeys;
    void displayCountResult(long token,long sequence,Integer count){
        if(!displayActive||token!=displayGeneration||sequence<=displayPublished||isFinishing()||isDestroyed())return;
        displayPublished=sequence;displayCountFailed=count==null;if(count!=null)displayBlockedCount=count;
        updateStatusText();
    }
    /** render() 每秒跑一次：文本没变就不重设，省掉无谓的重排。 */
    private static void setTextIfChanged(TextView view, String value){
        if(view!=null&&!value.contentEquals(view.getText()))view.setText(value);
    }

    private void updateStatusText(){
        if(statusText==null)return;
        setTextIfChanged(metricApps,String.valueOf(statusTotal));
        setTextIfChanged(metricKeys,String.valueOf(statusKeys));
        // 冻结数要等系统统计回来；失败时只给一个破折号，别把"统计失败"这种要读的话塞进数字位。
        setTextIfChanged(metricFrozen,displayBlockedCount==null?(displayCountFailed?"—":"…")
                :String.valueOf(displayBlockedCount));
        setTextIfChanged(countdownValue,nextSwitchValue);
        setTextIfChanged(statusText,nextSwitchLabel+(displayCountFailed?T.s(" · 统计失败，稍后重试"):""));
    }
    private void stopDisplayCount(){displayActive=false;displayGeneration++;MainDisplayCount.cancel(this);}
    @Override protected void onDestroy(){stopDisplayCount();super.onDestroy();}
    private TextView statusChip;
    private TextView statusDot;
    private TextView countdownValue;
    private TextView metricApps, metricFrozen, metricKeys;
    /** 上一轮 render() 写进状态主标题的文案；值没变就不重设颜色，也不重播过渡。 */
    private String lastChipText;
    private long nextSwitchSecond = -1L;
    private String nextSwitchValue = "—";
    private String nextSwitchLabel = "";
    private TextView lockNote;
    private TextView foot;
    private FrostView frost;
    private SplashView splash;
    private static boolean startupShown;
    @Override protected void onMotionPolicyChanged(){
        if(splash!=null&&!startupAnimationEnabled()){
            SplashView reveal=splash;splash=null;reveal.stop();ViewGroup parent=(ViewGroup)reveal.getParent();if(parent!=null)parent.removeView(reveal);
            LiveNavWindow.suppress(this,false);
        }
    }


    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();
            handler.postDelayed(this, 1000);
        }
    };

    /** 在守卫主页按返回：任何底栏页都先回打卡主页，再由打卡页退出到桌面。 */
    @Override
    public void onBackPressed() {
        if (toolShelf != null && toolShelf.close()) return;
        if (BackToHome.open(this)) return;
        super.onBackPressed();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if(android.os.Build.VERSION.SDK_INT>=31){
            getSplashScreen().setOnExitAnimationListener(screen->screen.remove());
        }
        if(savedInstanceState==null&&Intent.ACTION_MAIN.equals(getIntent().getAction())
                &&StartupPreferences.enabled(this)&&MotionPolicy.enabled(this)){
            // ThemedActivity applies the page theme before the first content frame.
            // Put the launch artwork back behind that window so the theme's dark
            // boot colour cannot flash before the guard reveal.
            getWindow().setBackgroundDrawableResource(R.drawable.startup_window);
        }
        ui = new Ui(this);
        // 打开 App 时补一次：守卫进程万一没在跑，20:00 这笔打卡罚时也不能漏
        try { CheckinPenalty.tick(this); } catch (RuntimeException ignored) { }

        scroll = new ScrollView(this);
        ui.page(scroll);
        StyleSurface.apply(scroll, ui, com.afs.guard.style.StyleManager.selected(this));

        LinearLayout root = new LinearLayout(this);
        homeRoot = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(32));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        /* ---------- 顶栏：设置 ---------- */
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(ui.title(T.s("守卫")), new LinearLayout.LayoutParams(0,-2,1f));

        // 日期是这一页唯一的时间锚点：守卫的规则全都按"今天"算，
        // 顶栏不写日期，用户就得自己去想今天周几、现在几点。
        TextView date = new TextView(this);
        date.setTextSize(12);
        date.setTextColor(ui.text3());
        date.setText(new java.text.SimpleDateFormat(T.s("M月d日 EEEE"), java.util.Locale.CHINA)
                .format(new java.util.Date()));
        LinearLayout.LayoutParams dateLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dateLp.rightMargin = ui.dp(12);
        bar.addView(date, dateLp);

        View settingsBtn = ui.amap?new AmapStyle.Icon(this,T.s("设置"),ui.text()):ui.settingsButton(ui.text2(), ui.surface());
        if(ui.amap){settingsBtn.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(34),ui.dp(34)));settingsBtn.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);}
        else settingsBtn.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)));
        settingsBtn.setContentDescription(T.s("设置"));
        settingsBtn.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        bar.addView(settingsBtn);
        root.addView(bar);

        /* ---------- 状态卡 ---------- */
        LinearLayout statusCard = ui.card();
        LinearLayout.LayoutParams scLp = ui.gap(16);
        scLp.topMargin = ui.dp(16);
        root.addView(statusCard, scLp);
        if(!"paper".equals(ui.style())){
            if(!StyleMood.fluid(ui.style())){statusCard.setBackground(null);statusCard.setTag(R.id.visual_card,null);}
            statusCard.setPadding(ui.dp(4),ui.dp(8),ui.dp(4),ui.dp(18));
            LinearLayout hero=new LinearLayout(this);hero.setGravity(Gravity.CENTER_VERTICAL);
            TextView heading=ui.title(T.s("专注的时间，\n留给自己。"));heading.setTextSize(StyleMood.spatial(ui.style())?30:27);
            hero.addView(heading,new LinearLayout.LayoutParams(0,-2,1f));hero.addView(new GuardArtwork(this),new LinearLayout.LayoutParams(ui.dp(116),ui.dp(143)));
            statusCard.addView(hero,new LinearLayout.LayoutParams(-1,-2));
        }

        /* 警告条：全屏蔽或首次配置时出现，占卡片最上面，不和正文混排。 */
        lockNote = new TextView(this);
        lockNote.setTextSize(12);
        lockNote.setTextColor(ui.red());
        lockNote.setLineSpacing(ui.dp(4), 1f);
        lockNote.setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9));
        lockNote.setBackground(ui.round(ui.soft(ui.red(), .93f), 10f));
        lockNote.setVisibility(View.GONE);
        LinearLayout.LayoutParams lnlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lnlp.bottomMargin = ui.dp(14);
        statusCard.addView(lockNote, lnlp);

        /* 状态主标题：一眼读出"现在冻没冻"，不再藏在右上角的胶囊里。 */
        LinearLayout statusHead = new LinearLayout(this);
        statusHead.setOrientation(LinearLayout.HORIZONTAL);
        statusHead.setGravity(Gravity.CENTER_VERTICAL);

        statusDot = new TextView(this);
        statusDot.setText("●");
        statusDot.setTextSize(9);
        statusDot.setTextColor(ui.text3());
        statusDot.setGravity(Gravity.CENTER);
        statusHead.addView(statusDot, new LinearLayout.LayoutParams(ui.dp(18), ui.dp(24)));

        statusChip = new TextView(this);
        statusChip.setText("—");
        statusChip.setTextSize(21);
        statusChip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        statusChip.setTextColor(ui.text());
        statusHead.addView(statusChip, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statusCard.addView(statusHead);

        /* 倒计时：这一页唯一的时间敏感信息，给它主视觉。 */
        countdownValue = new TextView(this);
        countdownValue.setText("—");
        countdownValue.setTextSize(34);
        countdownValue.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        countdownValue.setTextColor(ui.text());
        countdownValue.setIncludeFontPadding(false);
        LinearLayout.LayoutParams cvlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cvlp.topMargin = ui.dp(14);
        statusCard.addView(countdownValue, cvlp);

        statusText = new TextView(this);
        statusText.setTextSize(12);
        statusText.setTextColor(ui.text3());
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.topMargin = ui.dp(4);
        statusCard.addView(statusText, stlp);

        /* 三指标：配置数据退到次要位置，数字加粗、标签用三级文字。 */
        statusCard.addView(ui.divider());
        LinearLayout metrics = new LinearLayout(this);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metricApps = metric(metrics, T.s("应用"));
        metricFrozen = metric(metrics, T.s("冻结"));
        metricKeys = metric(metrics, T.s("关键"));
        statusCard.addView(metrics);

        statusCard.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, StatusActivity.class));
            }
        });

        /* ---------- 工具区快捷入口 ---------- */
        LinearLayout sec = ui.section("▦", ui.accent(), T.s("工具区"), null, null);
        LinearLayout.LayoutParams seclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seclp.topMargin = ui.dp(24);
        seclp.bottomMargin = ui.dp(12);
        root.addView(sec, seclp);

        LinearLayout toolGrid = new LinearLayout(this);
        toolGrid.setOrientation(LinearLayout.VERTICAL);
        root.addView(toolGrid);

        foot = new TextView(this);
        foot.setText(T.s("设备所有者由系统保护。启用前请阅读部署包的恢复说明。")
                + (android.os.Build.VERSION.SDK_INT < 28 ? T.s("\n冻结时段固定使用时区：") + GuardClock.pin(this).getID() : ""));
        foot.setTextSize(11);
        foot.setTextColor(ui.text3());
        foot.setLineSpacing(ui.dp(3), 1f);
        foot.setPadding(0, ui.dp(20), 0, 0);
        if(ui.amap)foot.setVisibility(View.GONE);
        root.addView(foot);

        // 薄霜层盖在内容上面：全屏蔽时有"被冻住"的体感，平时不画
        final android.widget.FrameLayout shell = new android.widget.FrameLayout(this);
        shell.addView(scroll);
        frost = new FrostView(this);
        frost.setVisibility(View.GONE);
        shell.addView(frost);
        toolShelf = new ToolShelf(this, ui, toolGrid, shell);

        // 外面再套一层：加载动画盖在最上面，首页在下面等着，两者互不干扰
        android.widget.FrameLayout host = new android.widget.FrameLayout(this);
        host.setBackgroundColor(ui.bg());
        host.addView(shell);
        boolean playStartup=!startupShown&&savedInstanceState==null
                &&Intent.ACTION_MAIN.equals(getIntent().getAction())
                &&startupAnimationEnabled();
        if(playStartup){
            startupShown=true;
            splash=new SplashView(this);
            host.addView(splash,new android.widget.FrameLayout.LayoutParams(-1,-1));
        }
        setContentView(FloatingNav.wrap(this, host, 4,scroll));
        if(playStartup)LiveNavWindow.suppress(this,true);
        immersive();
        Guard.ensureService(this);   // 每次打开 App 顺手保证常驻守护在跑
        if (!MasterSwitch.enabled(this)) {
            // 总开关关闭时也落地一次，清掉旧版本可能遗留的应用挂起状态。
            Guard.applyAsync(this);
        }
        if (RuleStore.alignRequestedRules(this)) {
            new Thread(new Runnable() {
                public void run() { Guard.apply(MainActivity.this); }
            }, "afs-rule-correction").start();
        }
        Hub.kick(this);              // Gist 中心仓库同步（节流，脏标记优先）
        render();

        contentIn(shell);
        if(!playStartup)staggerHome();
        if(playStartup){
            SplashView reveal=splash;
            reveal.post(()->{if(splash==reveal&&!isFinishing())reveal.play(()->handOver(shell));});
        }
    }

    /** 一个指标：数字在上、标签在下，等宽铺开。返回数字控件，值由 render() 填。 */
    private TextView metric(LinearLayout parent, String label) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        TextView value = new TextView(this);
        value.setText("—");
        value.setTextSize(18);
        value.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        value.setTextColor(ui.text());
        cell.addView(value);
        TextView tag = new TextView(this);
        tag.setText(label);
        tag.setTextSize(11);
        tag.setTextColor(ui.text3());
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = ui.dp(2);
        cell.addView(tag, tlp);
        parent.addView(cell, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return value;
    }

    private boolean startupAnimationEnabled(){
        return StartupPreferences.enabled(this)&&MotionPolicy.enabled(this);
    }

    /** 页面内容保持静止，启动层独立退场。 */
    private void contentIn(View shell) {
        shell.animate().cancel();shell.setTranslationY(0);shell.setAlpha(1);shell.setScaleX(1);shell.setScaleY(1);
    }

    /** 首页内容错峰浮起。顶栏是骨架，不参与；Entrance 的标记保证只播一次。 */
    private void staggerHome() {
        if (homeRoot != null) Entrance.stagger(homeRoot, 1);
    }

    /**
     * 启动标志退场：背景内容保持原位，只淡出并轻微放大覆盖层。
     * 两段叠在一起才不会看到"先黑一下再出现"的空档。
     */
    private void handOver(final View shell) {
        final SplashView s = splash;
        contentIn(shell);
        if (s == null) {
            return;
        }
        s.animate().alpha(0f).scaleX(1.02f).scaleY(1.02f)
                .setInterpolator(Motion.IN)
                .setDuration(MotionPolicy.duration(this,Motion.EXIT))
                .withEndAction(new Runnable() {
                    public void run() {
                        if(splash==s)splash=null;
                        s.stop();
                        if(isHomeVisible())AchievementCenter.announce(MainActivity.this);
                        ViewGroup p = (ViewGroup) s.getParent();
                        if (p != null) {
                            p.removeView(s);
                        }
                        LiveNavWindow.suppress(MainActivity.this,false);
                        // 启动层退场之后首页内容才浮起：提前播会被盖住，等于白等一场。
                        staggerHome();
                    }
                })
                .start();
    }

    /**
     * 藏掉状态栏（时间/电量那一条）：沉浸式，从顶边下滑才临时现形，几秒后自动再藏。
     * IMMERSE_STICKY = 现形不重排布局；LAYOUT_* 让内容顶到状态栏原来的位置。
     */
    private void immersive() {
        // 让 App 自己画系统栏底色（不然 ColorOS 在状态栏原位置画一条黑）
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        getWindow().setStatusBarColor(0x00000000);   // 透明：位置让给 window 背景自己铺
        getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(ui.bg()));
        // 经典窗口级全屏：窗口本体涨进状态栏原来占的位置，不留黑带
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        // 顶部黑带真凶是刘海/挖孔：默认布局不进 cutout 区，放行 SHORT_EDGES 才贴到顶
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams
                    .LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if(toolShelf!=null)toolShelf.refresh();
        getWindow().getDecorView().post(() -> SetupGuide.showIfNeeded(this));
        // 成就解锁提示：放在首帧之后再弹，别和首页绘制抢同一帧
        getWindow().getDecorView().post(() -> {if(splash==null&&isHomeVisible())AchievementCenter.announce(this);});
        // 没给弹窗权限时被拦下的那次定时提醒，趁这次回到前台补上
        getWindow().getDecorView().post(() -> RestAlert.deliverPending(this));
        getWindow().getDecorView().post(() -> AlertPopupActivity.deliverPending(this));
        MainActivity.enterHome(this);
        GrayMode.apply(this, false);
        if (ui.dark != Ui.isDark(this)) {
            recreate();
            return;
        }
        displayActive=true;
        immersive();      // 从别的页面/别的 App 回来时状态栏可能又冒出来，重新藏
        nextSwitchSecond = -1L;
        handler.removeCallbacks(tick);
        handler.post(tick);
        // 状态刷新和同步都放到首帧之后：切页那一帧只负责把页面画出来
        handler.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            render();
            Hub.kick(MainActivity.this);   // 常驻进程不会反复 onCreate，只有这里能保证周期同步
        });
    }

    @Override
    protected void onPause() {
        stopDisplayCount();
        if(splash!=null){SplashView reveal=splash;splash=null;reveal.stop();ViewGroup parent=(ViewGroup)reveal.getParent();if(parent!=null)parent.removeView(reveal);LiveNavWindow.suppress(this,false);}
        super.onPause();
        MainActivity.leaveHome(this);
        Calendar now = Calendar.getInstance();
        int state = StudyGate.cardState(this, now);
        GrayMode.apply(this, state == StudyGate.ST_ACTIVE && StudyGate.inStudySpan(this, now));
        handler.removeCallbacks(tick);
    }

    /* ==================== 渲染 ==================== */

    private void render() {
        boolean owner = Guard.isOwner(this);
        boolean dark = Guard.allBlocked(this);
        boolean grace = Config.inGrace(this);
        int total = RuleStore.count(this);

        // 状态整体翻转的那一刻顺手重落地一次，否则结果卡会停在旧文本上
        if (firstRender) {
            firstRender = false;
            lastAllBlocked = dark;
            if (!applying) {
                runApply();
            }
        } else if (dark != lastAllBlocked) {
            lastAllBlocked = dark;
            if (!applying) {
                runApply();
            }
        }

        Calendar now = GuardClock.now(this);

        // render() 每秒跑一次：文案没变就整段跳过，既不重设背景也不重播过渡。
        String chipText = owner
                ? (GuardService.healthy() ? T.s("守护中") : T.s("守护未就绪"))
                : T.s("未启用");
        if (!chipText.equals(lastChipText)) {
            boolean changed = lastChipText != null;
            lastChipText = chipText;
            statusChip.setText(chipText);
            int stateColor = owner
                    ? (ui.dark ? 0xFF66D9A0 : 0xFF0E8A50)
                    : (ui.dark ? 0xFFFF9A94 : 0xFFC0392B);
            // 主标题用正文色，圆点带状态色：正常时不刺眼，出问题时红字自己会说话。
            statusChip.setTextColor(owner ? ui.text() : stateColor);
            statusDot.setTextColor(stateColor);
            // 状态真的翻转才过渡：旧态淡出、新态上浮 4dp 落位。
            if (changed && MotionPolicy.enabled(this)) {
                statusChip.animate().cancel();
                statusChip.setAlpha(0f);
                statusChip.setTranslationY(ui.dp(4));
                statusChip.animate().alpha(1f).translationY(0f)
                        .setDuration(MotionPolicy.duration(this, Motion.ENTER))
                        .setInterpolator(Motion.SETTLE)
                        .start();
            }
        }

        long second = now.getTimeInMillis() / 1000L;
        if (second != nextSwitchSecond) {
            nextSwitchSecond = second;
            long flip = total == 0 ? 0L : Guard.nextScheduledChange(this);
            if (flip == 0L) {
                nextSwitchValue = "—";
                nextSwitchLabel = T.s("无计划切换");
            } else {
                nextSwitchValue = com.afs.core.rules.TransitionText.remaining(now.getTimeInMillis(), flip);
                // 现在冻着 → 下次变化是解冻；没冻 → 下次是开始冻结。方向写清楚，
                // 免得用户盯着倒计时还得猜它是往哪边变。
                nextSwitchLabel = (dark ? T.s("后解冻") : T.s("后开始冻结")) + " · "
                        + new java.text.SimpleDateFormat(T.s("M/d HH:mm"), java.util.Locale.CHINA)
                                .format(new java.util.Date(flip));
            }
        }
        statusOwner=owner;statusTotal=Guard.enforcedRules(this).size();statusKeys=RuleStore.keyApps(this).size();
        updateStatusText();
        if(displayActive)MainDisplayCount.request(this,displayGeneration,++displaySequence,displayCounter);

        if (dark && !grace) {
            lockNote.setVisibility(View.VISIBLE);
            lockNote.setText(T.s("全部应用都在屏蔽中：现在改不了，到点自动解锁。没有解除按钮。"));
        } else if (grace) {
            lockNote.setVisibility(View.VISIBLE);
            lockNote.setText(T.s("首次使用：现在可以配置，在冻结应用的设置里点「立即应用」后按锁定规则执行。"));
        } else {
            lockNote.setVisibility(View.GONE);
        }

        // 部署说明只在还没配好时给：配好之后每天显示就是噪音。
        if (foot != null && !ui.amap) {
            foot.setVisibility(owner && !grace ? View.GONE : View.VISIBLE);
        }

        if (frost != null) {
            frost.setVisibility(dark && !grace ? View.VISIBLE : View.GONE);
        }
        // 「今天还没学完」不用通知催 —— 整页变灰（健康使用手机那套），
        // 打完自动恢复彩色。比通知安静，但一眼就能看见。
        applyGray(false);

    }


    private android.graphics.Paint grayPaint;

    /**
     * 灰度开关：整个窗口套一层饱和度 0 的硬件层。
     * 不弹通知、不响铃 —— 「今天还没学完」这件事让颜色自己说：
     * 页面是灰的 = 还有目标没打卡；页面恢复彩色 = 打完了。
     */
    private void applyGray(boolean gray) {
        View decor = getWindow().getDecorView();
        if (gray) {
            if (grayPaint == null) {
                grayPaint = new android.graphics.Paint();
                android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
                cm.setSaturation(0f);
                grayPaint.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
            }
            decor.setLayerType(View.LAYER_TYPE_HARDWARE, grayPaint);
        } else {
            decor.setLayerType(View.LAYER_TYPE_NONE, null);
        }
    }

    /* ==================== 行为 ==================== */

    private void runApply() {
        final MainActivity self = this;
        applying = true;
        new Thread(new Runnable() {
            public void run() {
                final String msg = Guard.apply(self);
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    public void run() {
                        applying = false;
                        render();
                    }
                });
            }
        }).start();
    }

    private boolean applying;
    private boolean lastAllBlocked;
    private boolean firstRender = true;

    /* ---------- 小工具 ---------- */

    private void toast(String t) {
        Toast.makeText(this, t, Toast.LENGTH_SHORT).show();
    }
}
