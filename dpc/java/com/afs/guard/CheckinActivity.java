package com.afs.guard;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.text.TextUtils;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.afs.guard.plugins.DockPages;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 打卡页：一屏一张竖着的卡，往上平移推出去就记一笔，左右推换目标。
 *
 * 为什么是"推"而不是"按"：点按钮和点卡片没有本质区别，但推是**有方向的**动作 ——
 * 手指一走就知道自己在提交，走到一半还能反悔（没推够松手会弹回去）。
 * 一张卡占满屏，也是为了让"今天还剩几个"这件事一眼能看见，
 * 而不是在一列小横条里找。
 *
 * 三个手势各管一件事，互不抢：
 *   上推  = 做了 / 打卡（禁忌黑卡 = 认领，白卡 = 记一笔）
 *   下滑  = 没做（只有禁忌黑卡认这个动作；白卡下滑没含义）
 *   左右推 = 换卡（不打）
 *   长按  = 改这一笔的数量（黑卡 = 再认一次）
 *
 * 卡组顺序是硬口径：**禁忌黑卡永远在队首**（每天一张，先问犯忌没有），
 * 目标白卡跟在后面。两张卡一个黑一个白，一眼能分清自己在答哪一种。
 *
 * 数据流（手机就是学习台，只有一条线）：
 *   上推记一笔 -> StudyStore 落本机 study.json -> 闸门立刻重算 + Hub 打脏标记
 * 打完那一刻本机数据就变了，页面和闸门同时刷新；上传云端是后台顺带做的事
 * （Hub 推 checkin-ledger.json，PC 读它）。
 */
public class CheckinActivity extends ThemedActivity {

    /** 主题跟着首页走：全部屏蔽时是深色，否则浅色。 */
    public static final String EXTRA_DARK = "dark";
    /** 从外面直接开功能：manage=目标管理，token=同步凭据（打卡页本体只留卡片）。 */
    public static final String EXTRA_OPEN = "open";
    /** 从其他底栏页面返回时，先回到默认主页，再退出到桌面。 */
    static final String EXTRA_HOME = "home";
    /** 主页按返回：直接回桌面，不把底栏其他页再翻出来。 */
    static void exitToDesktop(Activity activity) {
        if (activity == null) return;
        activity.finishAffinity();
        activity.overridePendingTransition(0, 0);
    }
    static final String EXTRA_LEARNING_COMPLETE = "learning_complete";

    private static final int DIR_NONE = 0;
    private static final int DIR_VERT = 1;
    private static final int DIR_HORIZ = 2;

    /* SAF 请求码：备份导出 / 恢复导入 / 字体文件 */
    private static final int RC_EXPORT = 41;
    private static final int RC_IMPORT = 42;
    private static final int RC_BG = 43;
    private static final int RC_FONT = 45;
    private static final int RC_LOVE_PHOTO = 46;
    private static final int RC_LOVE_PICK = 47;
    private static final int RC_LOVE_MEDIA_READ = 48;
    private static final String LOVE_PENDING = "afs_love_pending";
    private static final long LOVE_PENDING_TTL_MS = 30L * 60L * 1000L;
    private static final int LOVE_SOURCE_CARD = 1;
    private static final int LOVE_SOURCE_DONE = 2;

    /** Voyage 那套蓝：深色底上比原来的青色克制，也和首页主卡同一个色。 */
    private int ACCENT = 0xFF3D7BF5;
    private static final int RED_L = 0xFFF85A54;
    private static final int RED_D = 0xFFFF7B72;
    private static final int GREEN_L = 0xFF12A150;
    private static final int GREEN_D = 0xFF3DDC84;

    private boolean dark;
    private boolean launcherColdStart;
    /** 主题与配色基线（深色为主，浅色可切）。 */
    private Ui look;
    private int bg, cardBg, ghostBg, textC, text2C, text3C, lineC, trackC, greenC, redC;

    private final List<Goal> goals = new ArrayList<>();
    /**
     * 卡组：禁忌卡（黑）在前，目标卡（白）在后 —— 禁忌卡每天都有，
     * 所以永远排第一张，先问"今天犯忌没有"，再走今天的目标。
     * {@link #selected} 是**这个队列**的下标，不再是 goals 的下标。
     */
    private final List<Entry> cards = new ArrayList<>();
    private LearningLink.Progress memoryProgress, quizProgress;
    private int selected = -1;

    /** 卡组里的一项：禁忌黑卡 或 目标白卡。 */
    private static final class Entry {
        static final int TABOO = 0;
        static final int GOAL = 1;
        static final int MEMORY = 2;
        static final int QUIZ = 3;
        static final int SUMMARY = 4;
        static final int LOVE = 5;
        static final int TODO = 6;
        final int type;
        final String taboo;              // TABOO：禁忌项名字
        final Goal goal;    // GOAL：目标
        final int gi;                    // GOAL：goals 里的下标（改数量等回查用）
        final CycleSummary.Period summary;
        final JSONObject love;
        final TodoStore.Todo todo;

        Entry(int type, String taboo, Goal goal, int gi) {
            this.type = type;
            this.taboo = taboo;
            this.goal = goal;
            this.gi = gi;
            this.summary=null;this.love=null;this.todo=null;
        }
        Entry(CycleSummary.Period summary){this.type=SUMMARY;this.summary=summary;this.love=null;this.todo=null;this.taboo=null;this.goal=null;this.gi=-1;}
        Entry(JSONObject love){this.type=LOVE;this.love=love;this.summary=null;this.todo=null;this.taboo=null;this.goal=null;this.gi=-1;}
        Entry(TodoStore.Todo todo){this.type=TODO;this.todo=todo;this.summary=null;this.love=null;this.taboo=null;this.goal=null;this.gi=-1;}
    }

    /* 黑卡配色：卡面是黑的（不跟主题走），字必须是亮的 */
    private static final int TABOO_CARD = 0xFF0C0C0E;
    private static final int TABOO_CARD_DARK = 0xFF141417;
    private static final int TABOO_LINE = 0xFF2C2C31;
    private static final int TABOO_TEXT = 0xFFF2F5FA;
    private static final int TABOO_TEXT2 = 0xFF9A9AA6;

    private FrameLayout stage;
    private FrameLayout pageHost;
    private LinearLayout dots;
    /** 亚克力底：页面最底层的模糊图 + 一层压色调的蒙版。 */
    private ImageView backdropView;
    private int backdropGeneration;
    private View backdropTint;
    private LinearLayout rootBox;
    private TextView topSub;
    private TextView footHint;
    private TextView manageBtn;
    /** 打开着的「学习目标」管理对话框；增删目标后关掉重开，列表才是新的。 */
    private android.app.Dialog manageDialog;
    private boolean reopeningManage;
    private View card;
    private CardData cardData;
    private String completionAnimation;
    private final Runnable weeklyTick = this::onWeeklyTick;
    /** 打卡页开着时，定时待办一到点就立刻重排卡组。 */
    private String todoDueSignature = "";
    /** 卡片当前所属打卡日；待办轮询发现翻页时兜底重排，不依赖单次定时器。 */
    private String activeDayKey = "";
    private final Runnable todoTick = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (!busy && dir == DIR_NONE
                    && !StudyStore.today(CheckinActivity.this).equals(activeDayKey)) {
                refreshAsync();
                scheduleWeeklyRefresh();
            }
            if (!busy && dir == DIR_NONE) {
                String next;
                try {
                    next = TodoStore.dueSignature(TodoStore.all(CheckinActivity.this), System.currentTimeMillis());
                } catch (RuntimeException ignored) {
                    next = todoDueSignature;
                }
                if (!next.equals(todoDueSignature)) {
                    refreshAsync();
                }
            }
            ui.postDelayed(this, 30000L);
        }
    };

    private void onWeeklyTick() {
        if (isFinishing()) return;
        if (busy) { ui.postDelayed(weeklyTick, 1000); return; }
        refreshAsync();
        scheduleWeeklyRefresh();
    }
    private View ghost;
    private TextView cardHint;
    /** 横推时从侧面跟手进来的那张（下一个目标）；竖推和静止时是 null。 */
    private View pre;
    private int preIndex = -1;
    private int preStep;

    /* 手势状态 */
    private int dir = DIR_NONE;
    private float downX, downY;
    private float vX, vY;
    private VelocityTracker vt;
    private boolean busy;
    private boolean thrFired;
    private boolean longFired;
    private final Handler ui = new Handler(Looper.getMainLooper());
    /** 首屏第一张卡的进度环生长一次后置真；后续滑到的卡直接显示。 */
    private boolean ringGrown;
    private boolean gestureArmed;
    private View gestureCard;
    private Entry gestureEntry;
    private String gestureDay;
    private String pendingLoveId;
    private int pendingLoveSource;
    private File pendingLovePhoto;
    private Uri pendingLoveTarget;
    private long pendingLoveCaptureAt;
    private void cancelCardGesture(){gestureArmed=false;gestureCard=null;gestureEntry=null;dir=DIR_NONE;ui.removeCallbacks(longPress);if(vt!=null){vt.recycle();vt=null;}}
    private boolean cardTouchReady(MotionEvent event){if(card==null||busy||completionAnimation!=null||!card.isShown()||!hasWindowFocus()||card.getAlpha()<.95f||card.getWidth()==0||card.getHeight()==0)return false;
        android.graphics.Rect bounds=new android.graphics.Rect();return card.getGlobalVisibleRect(bounds)&&bounds.contains((int)event.getRawX(),(int)event.getRawY());}
    private final Runnable longPress = new Runnable() {
        public void run() {
            if (dir != DIR_NONE || busy) {
                return;
            }
            longFired = true;
            Entry e = entryAt(selected);
            if (e == null) {
                return;
            }
            if (e.type == Entry.TABOO) {
                // 一天犯两次忌（两顿辣）真会发生：长按黑卡再认一次（叠加）
                askClaimTabooAgain(e.taboo);
            } else if (e.goal != null) {
                askAmount(e.goal);
            }
        }
    };

    /** 推送失败的原因（null = 没失败）。 */

    /* ==================== 生命周期 ==================== */

    @Override
    protected void onCreate(Bundle b) {
        if(b!=null&&b.containsKey("motion_receipt_id")){
            unverifiedRec=new StudyStore.Rec();unverifiedRec.id=b.getString("motion_receipt_id","");
            unverifiedRec.goalId=b.getString("motion_receipt_goal","");unverifiedRec.date=b.getString("motion_receipt_date","");
            unverifiedRec.amount=b.getDouble("motion_receipt_amount");unverifiedRec.ts=b.getLong("motion_receipt_ts");
        }
        super.onCreate(b);
        LovePhotoPrune.pruneAsync(this);
        if(b!=null){
            pendingLoveId=b.getString("love_photo_id",null);
            pendingLoveSource=b.getInt("love_photo_source",0);
            String pendingPhotoPath=b.getString("love_photo_file",null);
            pendingLovePhoto=pendingPhotoPath==null?null:new File(pendingPhotoPath);
            String pendingTarget=b.getString("love_photo_target",null);
            pendingLoveTarget=pendingTarget==null?null:Uri.parse(pendingTarget);
            busy=pendingLoveId!=null&&pendingLovePhoto!=null;
        }
        if(pendingLoveId==null)restorePendingLovePhoto();
        if (b == null && !DockPages.isEnabled(this, DockPages.CHECKIN)
                && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().getCategories() != null
                && getIntent().getCategories().contains(Intent.CATEGORY_LAUNCHER)) {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            finish();
            return;
        }
        launcherColdStart = b == null && getIntent() != null
                && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().getCategories() != null
                && getIntent().getCategories().contains(Intent.CATEGORY_LAUNCHER);
        if(b==null&&getIntent().getBooleanExtra("backup_only",false))getWindow().getDecorView().post(()->backupMenu());
        dark = Ui.isDark(this);   // 主题是全局设置：不再跟着首页那张"是否全部屏蔽"走
        look = new Ui(this);
        pickColors();
        buildUi();
        applyStatusBar();
        loadLocal();
        render(false);
        Hub.kick(this);   // 进页面顺手把台账推一下（有节流，脏标记优先）
        // 打卡页接管桌面入口：原本由首页 onCreate/onResume 负责的启动工作在这里补一次。
        // 每个调用都幂等，回前台再走一遍也不会重复冻结或重复提醒。
        try { CheckinPenalty.tick(this); } catch (RuntimeException ignored) { }
        Guard.ensureService(this);
        if (RuleStore.alignRequestedRules(this)) {
            new Thread(() -> Guard.apply(CheckinActivity.this), "afs-rule-correction").start();
        }
        // 别的页面直接点名要某个功能（打卡页本体已经收成纯卡片）
        String open = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_OPEN);
        if ("manage".equals(open)) {
            rootBox.setVisibility(View.INVISIBLE);
            pageHost.setBackgroundColor(manageBg());
            backdropView.setVisibility(View.GONE);
            backdropTint.setVisibility(View.GONE);
            getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(manageBg()));
            manage();
        } else if ("taboo".equals(open)) {
            // 从卡管理单独进来的禁忌卡：打卡页整页藏起来再开禁忌页。
            // 不藏的话，关闭禁忌页的淡出动画会露出底下的打卡界面，看起来像「退出后跳到打卡」。
            rootBox.setVisibility(View.INVISIBLE);
            pageHost.setBackgroundColor(manageBg());
            backdropView.setVisibility(View.GONE);
            backdropTint.setVisibility(View.GONE);
            getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(manageBg()));
            tabooManage();
        } else if ("font".equals(open)) {
            fontMenu();
        } else if ("appearance".equals(open)) {
            backdropMenu();
        } else if ("token".equals(open)) {
            askToken();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String previous=getIntent().getStringExtra(EXTRA_OPEN);
        boolean previousManagement=getIntent().getBooleanExtra(CardManagementActivity.EXTRA_MANAGE,false);
        setIntent(intent);
        if (intent.getBooleanExtra(EXTRA_HOME, false)) {
            intent.removeExtra(EXTRA_HOME);
            if (tabooDialog != null) {
                if (tabooPage == null || "taboo".equals(intent.getStringExtra(EXTRA_OPEN))) tabooDialog.dismiss();
                else closeTabooPage();
            }
            if (manageDialog != null) manageDialog.dismiss();
            if (rootBox != null) rootBox.setVisibility(View.VISIBLE);
            if (backdropView != null) backdropView.setVisibility(Backdrop.has(this) ? View.VISIBLE : View.GONE);
            if (backdropTint != null) backdropTint.setVisibility(Backdrop.has(this) ? View.VISIBLE : View.GONE);
        // 从卡管理/禁忌卡这类独立子页返回时，页面背景曾被换成管理页底色，必须一起还原。
        if (pageHost != null) {
            pageHost.setBackgroundColor(look == null ? 0xFFFAFAF9 : look.bg());
            if (look != null && !Backdrop.has(this))
                StyleSurface.apply(pageHost, look, com.afs.guard.style.StyleManager.selected(this));
            getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(look == null ? 0xFFFAFAF9 : look.bg()));
        }
        }
        if((intent.getBooleanExtra("from_bottom_nav",false)
                || intent.hasExtra(EXTRA_LEARNING_COMPLETE)) && previous!=null) {
            if(manageDialog!=null)manageDialog.dismiss();
            if(tabooDialog!=null)tabooDialog.dismiss();
            if(previousManagement!=intent.getBooleanExtra(CardManagementActivity.EXTRA_MANAGE,false))buildUi();
            rootBox.setVisibility(View.VISIBLE);
            backdropView.setVisibility(Backdrop.has(this)?View.VISIBLE:View.GONE);
            backdropTint.setVisibility(Backdrop.has(this)?View.VISIBLE:View.GONE);
            reloadBackdrop();
        }
    }

    /**
     * 默认主页按返回：先收起还开着的表格/子页，再让整条任务回桌面。
     * 不能只调 super：任务栈里还留着冻结、守卫等底栏页，系统会把它们翻出来。
     */
    @Override
    public void onBackPressed() {
        if (tabooDialog != null) { tabooDialog.dismiss(); return; }
        if (manageDialog != null) { manageDialog.dismiss(); return; }
        super.onBackPressed();
        exitToDesktop(this);
    }

    @Override
    protected void onResume() {
        cardResumed=true;
        reconcileReceipt();
        // 打卡页现在是桌面入口：首页不在了，学习闸门灰度要看这张卡的可见性
        MainActivity.enterHome(this);
        super.onResume();
        if (launcherColdStart) {
            launcherColdStart = false;
            getWindow().getDecorView().post(() -> {
                SetupGuide.showIfNeeded(CheckinActivity.this);
                AchievementCenter.announce(CheckinActivity.this);
                RestAlert.deliverPending(CheckinActivity.this);
                AlertPopupActivity.deliverPending(CheckinActivity.this);
            });
        } else {
            getWindow().getDecorView().post(() -> AlertPopupActivity.deliverPending(CheckinActivity.this));
        }
        if (dark != Ui.isDark(this)) {
            recreate();
            return;
        }
        applyStatusBar();   // 从别的页面回来时状态栏可能又冒头，重新藏
        if (card != null && !busy) startHover();
        Intent intent = getIntent();
        String completed = intent == null ? null : intent.getStringExtra(EXTRA_LEARNING_COMPLETE);
        if (intent != null) intent.removeExtra(EXTRA_LEARNING_COMPLETE);
        completionAnimation = completed;
        refreshAsync();
        scheduleWeeklyRefresh();
        ui.removeCallbacks(todoTick);
        ui.postDelayed(todoTick, 30000L);
        if (completed != null) {
            int index = indexOfKey(completed);
            if (index >= 0 && entryHandled(cards.get(index))) {
                selected = index;
                render(false);
                final View animated = card;
                if(animated!=null){
                    final long generation=cardVisualGeneration;
                    completionRevealView=animated;
                    completionReveal=()->{
                        completionReveal=null;completionRevealView=null;
                        if(card!=animated||generation!=cardVisualGeneration||!cardResumed||isFinishing()||isDestroyed())return;
                        busy=true;
                        dismissCardUp(animated,()->{completionAnimation=null;busy=false;selected=firstPendingCard();render(false);});
                    };
                    if(cardMotion())animated.postDelayed(completionReveal,120);else completionReveal.run();
                }
                else completionAnimation = null;
            } else completionAnimation = null;
        }
    }

    @Override
    protected void onPause() {
        if(deferTimePicker!=null){deferTimePicker.dismiss();deferTimePicker=null;}
        if(deferDialog!=null)deferDialog.dismiss();
        cardResumed=false;cancelCardVisual();
        MainActivity.leaveHome(this);
        super.onPause();
        cancelCardGesture();
        ui.removeCallbacks(longPress);
        ui.removeCallbacks(weeklyTick);
        ui.removeCallbacks(todoTick);
        stopHover();
    }

    @Override
    protected void onDestroy() {
        backdropGeneration++;
        if(backdropView!=null)backdropView.setImageDrawable(null);
        cancelCardVisual();
        if(pendingLoveId!=null)LoveCaptureService.release(this);
        super.onDestroy();
        stopHover();
    }

    /**
     * 沉浸式：状态栏（时间/电量）整个藏掉，页面贴到屏顶 —— 跟主页同款。
     * 坑都是主页踩过的：DRAWS_SYSTEM_BAR + 透明防 ColorOS 黑条，
     * cutout SHORT_EDGES 防刘海区黑带，window 底色跟页面背景。
     */
    private void applyStatusBar() {
        try {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            getWindow().setStatusBarColor(0x00000000);
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams
                        .LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                getWindow().setAttributes(lp);
            }
            getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(bg));
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        } catch (Throwable ignored) {
        }
    }

    private void pickColors() {
        ACCENT = look.accent(); DLG_LINK = look.accent();
        // 直接用全 App 那套基线：打卡页以前自己定义了一份，和首页差半个色阶，
        // 两页互相跳的时候底色的差别看得出来。
        bg = look.bg();
        cardBg = look.surface();
        ghostBg = look.surface2();
        // 开了亚克力底之后，卡片要半透明才透得出后面的图 —— 那才是"亚克力"。
        // 不透明的话背景只是贴在底下的一张壁纸，一点材质感都没有。
        if (Backdrop.has(this)) {
            cardBg = (cardBg & 0x00FFFFFF) | 0xB8000000;
            ghostBg = (ghostBg & 0x00FFFFFF) | 0x99000000;
        }
        textC = look.text();
        text2C = look.text2();
        text3C = look.text3();
        lineC = look.line();
        trackC = look.surface2();
        greenC = look.green();
        redC = look.red();
        // 用户自定义打卡字体颜色：主文字一档全换，次级/三级用同色降透明度，
        // 保持"已完成置灰"的层次感；✓/数量/提示等状态色（ACCENT/greenC/redC）不动。
        int fc = ui().getInt("font_color", 0);
        if (fc != 0) {
            textC = fc;
            text2C = (fc & 0x00FFFFFF) | 0x99000000;
            text3C = (fc & 0x00FFFFFF) | 0x66000000;
        }
    }

    /* ==================== UI 骨架 ==================== */

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        root.setFitsSystemWindows(false);

        // ---- 顶部：只留一行状态 + 刷新 ----
        // 原来这里有个 24sp 的"打卡"大标题，占掉一整条；
        // 这一页除了打卡没别的意思，标题纯属浪费高度 —— 卡片才是主角。
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(20), dp(8), dp(20), dp(4));

        topSub = new TextView(this);
        topSub.setTextColor(text3C);
        topSub.setTextSize(12);
        topSub.setMaxLines(1);
        topSub.setEllipsize(TextUtils.TruncateAt.END);
        // 长按这一行改 token：这个页面只有一个配置项，不值得开设置页
        topSub.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                askToken();
                return true;
            }
        });
        head.addView(topSub, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 日历：月视图看整月的打卡情况，顺带能补写日记。
        // 放在最左边，是因为「回顾」比「配置」用得更频繁。
        TextView calendar = pill(T.s("日历"));
        calendar.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(CheckinActivity.this, CalendarActivity.class));
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(6);
        head.addView(calendar, clp);

        // 顶栏原来有一颗「禁忌」：禁忌的增删改是低频设置，已经挪到
        // 主页「目标管理 → 禁忌卡（黑卡）设置与认领」里，这里不再占位置。
        // 这颗换成了「背景」—— 亚克力底（自定义图片）本来就是这一页的事。
        TextView bgBtn = pill(T.s("背景"));
        bgBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                backdropMenu();
            }
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(6);
        head.addView(bgBtn, tlp);

        // 手动上传：平时打卡落盘就会打脏标记、Hub 立刻推一份；这颗是"我现在就要确认"的入口。
        TextView syncSettings = pill(T.s("同步"));
        syncSettings.setOnClickListener(v -> askToken());
        head.addView(syncSettings);
        final TextView upload = pill(T.s("上传"));
        upload.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!SyncConfig.configured(CheckinActivity.this)) { askToken(); return; }
                upload.setEnabled(false);
                upload.setText(T.s("上传中"));
                new Thread(new Runnable() {
                    public void run() {
                        final boolean ok = Hub.pushNowSync(CheckinActivity.this);
                        runOnUiThread(new Runnable() {
                            public void run() {
                                upload.setEnabled(true);
                                upload.setText(T.s("上传"));
                                if (ok) {
                                    topSub.setText(statusLine());
                                    toast(T.s("已上传 ") + hmOf(Hub.lastPushAt(CheckinActivity.this))
                                            + " · rev " + Hub.ledgerRev(CheckinActivity.this));
                                } else {
                                    toast(T.s("上传失败，检查网络后重试"));
                                }
                            }
                        });
                    }
                }, "afs-checkin-upload").start();
            }
        });
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.leftMargin = dp(6);
        head.addView(upload, ulp);

        // 不再放「刷新」：本机模式没有远端可拉，进页面 / 回到页面都会自动重读，
        // 多一颗按钮只会把状态行挤成"还有 3 个待打卡 · 禁忌…"这种半截话。
        // 数据在盘上，页面自己会跟上。

        // 管理目标只在"手机自己就是学习台"时出现 ——
        // 目标来自电脑的那条老链路里，手机上改目标等于跟电脑打架。
        manageBtn = new TextView(this);
        manageBtn.setText(T.s("管理"));
        manageBtn.setTextColor(ACCENT);
        manageBtn.setTextSize(12);
        manageBtn.setPadding(dp(12), dp(6), dp(8), dp(6));
        manageBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                manage();
            }
        });
        head.addView(manageBtn);
        // 主页已经把「目标管理 / 打卡历史」做成常驻按钮了，这一页不再重复
        manageBtn.setVisibility(View.GONE);

        // 打卡历史：连续天数 / 30 天格子 / 目标进度 —— 本机模式才说得上有"记录"
        TextView histBtn = new TextView(this);
        histBtn.setText(T.s("历史"));
        histBtn.setTextColor(ACCENT);
        histBtn.setTextSize(12);
        histBtn.setPadding(dp(12), dp(6), dp(8), dp(6));
        histBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(CheckinActivity.this, HistoryActivity.class));
            }
        });
        head.addView(histBtn);
        histBtn.setVisibility(View.GONE);
        // head（状态/禁忌/刷新）挂上去：禁忌归打卡管，入口就得在打卡页里。
        // 管理目标 / 历史仍然只在主页出现（manageBtn、histBtn 常驻 GONE），
        // 这页除了卡片只多这一行 11~12sp 的元信息，不抢卡片的视觉重心。
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        // Settings live in Guard / Card Management; keep the card stage clear.
        // 背景/同步/上传都归 卡管理 → 打卡设置；这一页只留卡片，head 构建但不挂载
        // （topSub / footHint / dots 同理，字段引用保持安全即可）。

        // ---- 卡片舞台：悬浮在更暗的底色上，立体感从这里来 ----
        int pageBg = look.bg();
        // 开了亚克力底，页面自身就不能再铺死色 —— 让底下的模糊图透上来。
        if (Backdrop.has(this)) root.setBackgroundColor(Color.TRANSPARENT);
        else look.page(root);
        stage = new FrameLayout(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.setMargins(dp(20), dp(16), dp(20), dp(24));
        root.addView(stage, slp);
        root.setClipChildren(false);
        stage.setClipChildren(false);
        stage.setClipToPadding(false);

        // ---- 底部：手势提示 + 进度点（只构建不挂载，字段引用保持安全） ----
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(dp(16), dp(2), dp(16), dp(10));

        dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        foot.addView(dots);

        footHint = new TextView(this);
        footHint.setText(T.s("上滑平移打卡 · 左右推换目标 · 长按改数量"));
        footHint.setTextColor(text3C);
        footHint.setTextSize(10);
        footHint.setGravity(Gravity.CENTER);
        footHint.setPadding(0, dp(5), 0, 0);
        foot.addView(footHint);

        // ---- 亚克力底：整页最底层铺一张重度模糊的自定义图 ----
        // 三层结构（图 → 压色蒙版 → 页面内容）：
        //   模糊图负责"材质"，蒙版负责压暗好让字看得清，卡片自己半透明叠在上面。
        // 整页只有这一张背景，所以图糊到什么程度都不会喧宾夺主。
        FrameLayout host = new FrameLayout(this);
        pageHost = host;
        host.setBackgroundColor(pageBg);
        // 没有自定义亚克力底图时，页面铺当前风格的背景；有图时图仍然是主角。
        if (!Backdrop.has(this)) StyleSurface.apply(host, look, com.afs.guard.style.StyleManager.selected(this));

        backdropView = new ImageView(this);
        backdropView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdropView.setVisibility(Backdrop.has(this) ? View.VISIBLE : View.GONE);
        host.addView(backdropView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        backdropTint = new View(this);
        // 蒙版：深色主题压黑一点，浅色主题压白一点，都是为了让卡片上的字有对比
        backdropTint.setBackgroundColor(dark ? 0xB3000000 : 0x99FFFFFF);
        backdropTint.setVisibility(Backdrop.has(this) ? View.VISIBLE : View.GONE);
        host.addView(backdropTint, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        host.setTag(R.id.visual_page,new View[]{backdropView,backdropTint});

        rootBox = root;
        host.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 打卡是主标签，底栏要留着；从卡管理进来的目标卡、禁忌卡、外观字体都是子页面，不挂底栏。
        boolean manage = getIntent().getBooleanExtra(CardManagementActivity.EXTRA_MANAGE,false);
        String open = getIntent().getStringExtra(EXTRA_OPEN);
        setContentView(NavPolicy.checkinShowsNav(manage, open) ? FloatingNav.wrap(this, host, 3, root) : FloatingNav.plain(this, host));
        loadBackdrop();
    }

    /**
     * 生成并铺上亚克力底图。
     *
     * 模糊很吃 CPU（大图 + 连做三遍 box blur），一定放后台线程：
     * 在主线程做这一下会让进页面卡住半秒以上。
     */
    private void loadBackdrop() {
        final int generation=++backdropGeneration;
        final ImageView target=backdropView;
        if (!Backdrop.has(this) || backdropView == null) {
            return;
        }
        final int w = getResources().getDisplayMetrics().widthPixels;
        final int h = getResources().getDisplayMetrics().heightPixels;
        new Thread(new Runnable() {
            public void run() {
                final Bitmap bmp = Backdrop.build(CheckinActivity.this, w, h);
                if (bmp == null) {
                    return;
                }
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (generation==backdropGeneration&&!isDestroyed()&&target==backdropView) {
                            target.setImageBitmap(bmp);
                            if(target.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)((android.graphics.drawable.BitmapDrawable)target.getDrawable()).setFilterBitmap(true);
                        }else bmp.recycle();
                    }
                });
            }
        }, "afs-backdrop").start();
    }

    /** 亚克力底的选择菜单：无 / 内置 / 从相册选一张。 */
    private void backdropMenu() {
        final String cur = Backdrop.src(this);
        String[] items = {
                T.s("无背景（纯色）"),
                T.s("内置亚克力底"),
                T.s("从相册选一张…"),
                T.s("清除自定义图片")
        };
        ThemeStore.dialog(this)
                .setTitle(T.s("打卡页背景"))
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (w == 0) {
                            Backdrop.setSrc(CheckinActivity.this, Backdrop.NONE);
                            toast(T.s("已关掉背景"));
                        } else if (w == 1) {
                            Backdrop.setSrc(CheckinActivity.this, Backdrop.DEFAULT);
                            toast(T.s("已换成内置亚克力底"));
                        } else if (w == 2) {
                            pickBackdrop();
                            return;
                        } else {
                            if (!Backdrop.CUSTOM.equals(cur)) {
                                toast(T.s("现在用的不是自定义图片"));
                                return;
                            }
                            Backdrop.clear(CheckinActivity.this);
                            toast(T.s("已清除自定义图片"));
                        }
                        reloadBackdrop();
                    }
                })
                .setNegativeButton(T.s("取消"), null)
                .show();
    }

    /** 打开系统选图。取到的是 Uri，得立刻复制一份进私有目录（权限随时会过期）。 */
    private void pickBackdrop() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, RC_BG);
        } catch (Throwable t) {
            try {
                Intent g = new Intent(Intent.ACTION_GET_CONTENT);
                g.setType("image/*");
                startActivityForResult(g, RC_BG);
            } catch (Throwable t2) {
                toast(T.s("这台机器没有能选图片的程序"));
            }
        }
    }

    /** 背景换了：颜色（卡片要不要半透明）和底图都得重算一遍。 */
    private void reloadBackdrop() {
        pickColors();
        if (backdropView != null) {
            backdropView.setVisibility(Backdrop.has(this) ? View.VISIBLE : View.GONE);
            backdropView.setImageBitmap(null);
        }
        if (backdropTint != null) {
            backdropTint.setVisibility(Backdrop.has(this) ? View.VISIBLE : View.GONE);
        }
        if (rootBox != null) {
            rootBox.setBackgroundColor(Backdrop.has(this)
                    ? Color.TRANSPARENT : (dark ? 0xFF08090B : 0xFFE2E5EA));
            if(look.amap&&!Backdrop.has(this))look.page(rootBox);
        }
        loadBackdrop();
        render();
    }

    /* ==================== 渲染 ==================== */

    private void render() {
        render(true);
    }

    /**
     * @param animateIn 要不要自带一段"从下方淡入"。换目标时必须传 false ——
     *                  入场由 {@link #enterFrom(int)} 或预摆卡负责，
     *                  两段动画同时改 alpha/translation 会互相打架，看着一顿一顿的。
     */
    private void render(boolean animateIn) { render(animateIn, true); }
    private void render(boolean animateIn, boolean rebuild) {
        cancelCardGesture();
        cancelCardVisual();
        stopHover();
        if (card != null) card.animate().cancel();
        stage.removeAllViews();
        dots.removeAllViews();
        card = null;
        ghost = null;
        cardHint = null;
        pre = null;
        preIndex = -1;

        // 卡组可能因为「禁忌卡设置」变了：每次重排都按最新的一份重建。
        // 重建前先记住当前这张是谁 —— 增删禁忌项会让队列整体前移，只按下标恢复会看到别的卡
        String keepKey = entryKey(entryAt(selected));
        if (rebuild) rebuildCards();
        if (keepKey != null) {
            int k = indexOfKey(keepKey);
            if (k >= 0) {
                selected = k;
            }
        }

        if (cards.isEmpty()) {
            int upcoming = 0;
            try {
                upcoming = TodoStore.pending(TodoStore.all(this)).size();
            } catch (RuntimeException ignored) {
            }
            topSub.setText(upcoming > 0
                    ? T.s("定时待办到点后会出现在这里")
                    : goals.isEmpty() ? T.s("还没有学习目标") : T.s("今天的卡都处理完了"));
            stage.addView(emptyCard());
            footHint.setText(upcoming > 0
                    ? T.s("可从首页 → 待办卡查看或改时间")
                    : T.s("到守卫 → 卡管理添加卡片"));
            return;
        }

        if (selected < 0 || selected >= cards.size()) {
            selected = firstPendingCard();
        }
        topSub.setText(statusLine());

        // 今天全处理完了：台上什么都不留（没有完成卡、没有照片），只有底部一行绿字
        if (pendingCards() == 0 && completionAnimation == null) {
            renderDots();
            footHint.setText(T.s("今天的卡都处理完了 · 已存本机"));
            footHint.setTextColor(greenC);
            addLoveEntry();
            return;
        }

        // 后面那张"下一张卡"：只做视觉纵深，不承载内容
        ghost = new View(this);
        GradientDrawable gb = round(ghostBg, dp(22));
        gb.setStroke(dp(1), lineC);
        ghost.setBackground(gb);
        floatify(ghost, dp(4));   // 空壳也在浮着，只是比真卡低一层
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        glp.setMargins(dp(24), dp(22), dp(24), dp(22));
        stage.addView(ghost, glp);
        ghost.setScaleX(0.94f);
        ghost.setScaleY(0.94f);
        ghost.setTranslationY(dp(12));
        ghost.setAlpha(0.6f);

        card = buildEntryCard(cards.get(selected), selected);
        floatify(card, dp(20));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        clp.setMargins(dp(18), dp(18), dp(18), dp(18));
        stage.addView(card, clp);
        startHover();
        if (animateIn) {
            card.setTranslationY(dp(56));
            card.setAlpha(0f);
            card.animate().translationY(0).alpha(1f)
                    .setInterpolator(Motion.OUT)
                    .setDuration(MotionPolicy.duration(CheckinActivity.this,Motion.ENTER)).start();
        }

        renderDots();
        footHint.setText(T.s("上滑处理 · 下滑＝没做（禁忌卡）· 左右推换卡"));
        footHint.setTextColor(text3C);
    }

    /**
     * 卡片顶行：类型标签在左、序号在右。
     * 原来只有目标卡和禁忌卡是两段式，其余卡把序号塞在标签后面三个空格里 ——
     * 同一叠卡翻过去角标会跳位。统一成两段式。
     */
    private LinearLayout cardHead(String tag, int index, int color) {
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(tag);
        name.setTextColor(color);
        name.setTextSize(11);
        top.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView idx = new TextView(this);
        idx.setText((index + 1) + " / " + cards.size());
        idx.setTextColor(color);
        idx.setTextSize(11);
        top.addView(idx);
        return top;
    }

    /**
     * 卡片底部的手势提示行。必须把控件挂到 {@link #cardHint} 上 ——
     * 拖动时 {@link #hint} 会改写这一行；没挂的话那张卡拖起来没有任何文字反馈。
     */
    private TextView cardHintLine(String text, int color) {
        TextView hint = new TextView(this);
        hint.setText(text);
        hint.setTextColor(color);
        hint.setTextSize(13);
        hint.setGravity(Gravity.START);
        hint.setPadding(0, dp(22), 0, 0);
        cardHint = hint;
        return hint;
    }

    /** 按队列项分派：黑卡走禁忌那套版式，白卡走目标那套。 */
    private View buildEntryCard(Entry e, int index) {
        View built = e.type == Entry.TABOO ? buildTabooCard(e, index)
                : e.type == Entry.GOAL ? buildCard(e.goal, index)
                : e.type == Entry.LOVE ? buildLoveCard(e,index)
                : e.type == Entry.SUMMARY ? buildSummaryCard(e,index)
                : e.type == Entry.TODO ? buildTodoCard(e,index) : buildLearningCard(e, index);
        int palette=e.type==Entry.TABOO?CardPalette.TABOO:e.type==Entry.GOAL?CardPalette.GOAL:e.type==Entry.MEMORY?CardPalette.MEMORY:e.type==Entry.QUIZ?CardPalette.QUIZ:e.type==Entry.LOVE?CardPalette.LOVE:e.type==Entry.TODO?CardPalette.TODO:CardPalette.SUMMARY;
        CardPalette.apply(built,palette,entryHandled(e));
        built.setTag(R.id.visual_card,Boolean.TRUE);
        if (!"default".equals(fontChoice())) { ThemeStore.excludeFont(built); applyCardFont(built); }
        ThemeStore.typography(built); // Apply metrics before a sliding card is first laid out.
        return built;
    }

    private View buildLearningCard(Entry e, int index) {
        LearningLink.Progress p = e.type == Entry.MEMORY ? memoryProgress : quizProgress;
        boolean done = p.complete();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(24), dp(20), dp(24));
        box.setBackground(cardBackground(done));
        box.addView(cardHead(e.type == Entry.MEMORY ? T.s("记忆卡") : T.s("刷题卡"), index, text3C));
        TextView title = look.title(e.type == Entry.MEMORY ? T.s("今日记忆目标") : T.s("今日刷题目标"));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = dp(20); box.addView(title, titleParams);
        // 进度数字当主角：走 NUMBER 角色（32sp 等宽数字），和目标卡的「+1」同一量级。
        TextView value = new TextView(this);
        value.setText(Math.min(p.done, p.target) + " / " + p.target);
        value.setTextColor(done ? text2C : textC);
        value.setTextSize(36);
        value.setGravity(Gravity.CENTER);
        SwissTypography.role(value, SwissTypography.Role.NUMBER);
        box.addView(value, new LinearLayout.LayoutParams(-1, 0, 1f));
        TextView note = look.sub(done ? T.s("目标已完成") : e.type == Entry.MEMORY
                ? T.s("请在记忆页面学习，完成后自动打卡") : T.s("请在刷题页面练习，完成后自动打卡"));
        box.addView(note);
        // 这张卡不能上滑：写清楚，免得用户在上面反复试。
        box.addView(cardHintLine(done ? T.s("已完成 · 左右推换卡")
                : T.s("左右推换卡 · 完成后自动打卡"), text3C));
        return box;
    }

    private LinearLayout specialCard(String tag,String title,String value,String note,String hint,int index,boolean done){
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(20),dp(24),dp(20),dp(24));box.setBackground(cardBackground(done));
        box.addView(cardHead(tag,index,text3C));TextView name=look.title(title);name.setPadding(0,dp(20),0,0);box.addView(name);
        TextView amount=look.title(value);amount.setGravity(Gravity.CENTER);box.addView(amount,new LinearLayout.LayoutParams(-1,0,1));box.addView(look.sub(note));
        box.addView(cardHintLine(hint,done?text3C:ACCENT));return box;
    }
    private View buildSummaryCard(Entry e,int index){CycleSummary.Period p=e.summary;return specialCard(T.s("总结卡"),p.cycleLabel+T.s("总结"),p.complete?T.s("已完成"):System.currentTimeMillis()>=p.endAt?T.s("待补总结"):T.s("待完成"),
            p.start+T.s(" 至 ")+p.through+T.s("\n周期末 20:00 后未完成会延长冻结，跨周期仍需补完。"),p.complete?T.s("已完成 · 左右推换卡"):T.s("左右推换卡 · 到总结页补完"),index,p.complete);}
    private View buildLoveCard(Entry e,int index){return specialCard(T.s("热爱卡"),e.love.optString("title"),T.s("拍照后攒一张券"),
            T.s("上滑先拍一张照片，拍完才攒一张券，满 24 小时后可用。"),entryHandled(e)?T.s("已领取 · 左右推换卡"):T.s("↑ 上滑拍一张照片"),index,entryHandled(e));}

    /** 待办卡：独立于学习，上滑完成、下滑自定义延时；不延长冻结，也不算学习进度。 */
    private View buildTodoCard(Entry e, int index) {
        TodoStore.Todo todo = e.todo;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(24), dp(20), dp(24));
        box.setBackground(cardBackground(false));
        box.addView(cardHead(T.s("待办卡"), index, text3C));

        TextView title = look.title(TodoStore.displayTitle(todo));
        title.setPadding(0, dp(18), 0, 0);
        title.setMaxLines(3);
        title.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(title);

        LinearLayout middle = new LinearLayout(this);
        middle.setOrientation(LinearLayout.VERTICAL);
        middle.setGravity(Gravity.CENTER);
        String detail = todo == null ? "" : TodoStore.oneLine(todo.detail);
        if (detail.equals(TodoStore.oneLine(todo == null ? "" : todo.title))) {
            detail = "";
        }
        TextView detailView = look.sub(detail.isEmpty() ? T.s("没有补充说明") : detail);
        detailView.setTextSize(16);
        detailView.setGravity(Gravity.CENTER);
        detailView.setMaxLines(5);
        detailView.setEllipsize(TextUtils.TruncateAt.END);
        detailView.setLineSpacing(dp(2), 1f);
        middle.addView(detailView);
        box.addView(middle, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView meta = look.sub(todoScheduleText(todo));
        meta.setGravity(Gravity.CENTER);
        box.addView(meta);

        // 挂到 cardHint：待办卡原来用的是局部 hint 变量，拖动时没有文字反馈。
        box.addView(cardHintLine(T.s("↑ 完成    ↓ 延时"), ACCENT));
        return box;
    }

    private String todoScheduleText(TodoStore.Todo todo) {
        if (todo == null) {
            return "";
        }
        if (todo.remindAt <= 0L) {
            return T.s("立即待办 · 定时未设");
        }
        String when = new java.text.SimpleDateFormat(T.s("M月d日 HH:mm"), T.locale())
                .format(new java.util.Date(todo.remindAt));
        if (todo.repeatDays > 0) {
            return T.f("重复 · 每 %d 天 · 下次 %s", todo.repeatDays, when);
        }
        return T.s("定时 · ") + when;
    }

    private void applyCardFont(View view) {
        if (view instanceof TextView) ((TextView) view).setTypeface(uiFont());
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) applyCardFont(group.getChildAt(i));
        }
    }

    /**
     * @param index 这张卡显示"第几张"。预摆的下一张不是当前下标，
     *              所以不能直接用 {@link #selected} —— 否则角标会写错。
     */
    private View buildCard(final Goal g, int index) {
        boolean done = g.hit();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(24), dp(16), dp(24));
        box.setBackground(cardBackground(done));

        // ---- 顶行：序号 ----
        box.addView(cardHead(T.s("目标卡"), index, text3C));

        // ---- 目标名 ----
        TextView name = new TextView(this);
        name.setText(g.name);
        name.setTextColor(done ? text2C : textC);
        name.setTextSize(30);
        name.setTypeface(bold());
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(16);
        box.addView(name, nlp);

        TextView meta = new TextView(this);
        // 百分比不写：上面那个环已经把它画出来了，同一个数说两遍只是噪音。
        meta.setText(T.s("已 ") + fmt(g.done) + " / " + fmt(g.total) + " " + g.unit);
        meta.setTextColor(text3C);
        meta.setTextSize(12);
        meta.setPadding(0, dp(6), 0, 0);
        box.addView(meta);

        // ---- 中间：完成度圆环（竖卡中间那一大片空地，光留白太空） ----
        LinearLayout ringWrap = new LinearLayout(this);
        ringWrap.setGravity(Gravity.CENTER);
        ringWrap.addView(ringView(g), new LinearLayout.LayoutParams(dp(178), dp(178)));
        box.addView(ringWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- 要记多少 ----
        LinearLayout amountRow = new LinearLayout(this);
        amountRow.setOrientation(LinearLayout.HORIZONTAL);
        amountRow.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        amountRow.setBaselineAligned(true);
        if (done) {
            TextView ok = new TextView(this);
            ok.setText(T.s("✓ 已打卡"));
            ok.setTextColor(greenC);
            ok.setTextSize(30);
            ok.setTypeface(bold());
            // 撤销入口在主页「打卡历史」里（点流水撤销）—— 卡上不放可点的东西，误触面为零
            amountRow.addView(ok);
        } else {
            TextView num = new TextView(this);
            num.setText("+" + fmt(defaultAmount(g)));
            num.setTextColor(ACCENT);
            num.setTextSize(44);
            num.setTypeface(bold());
            amountRow.addView(num);

            TextView unit = new TextView(this);
            unit.setText(g.unit);
            unit.setTextColor(text2C);
            unit.setTextSize(15);
            unit.setPadding(dp(8), 0, 0, 0);
            amountRow.addView(unit);
        }
        box.addView(amountRow);

        TextView left = new TextView(this);
        left.setText(done ? T.s("这个目标今天不用再打了")
                : T.s("还差 ") + fmt(g.total - g.done) + " " + g.unit + T.s(" 完成"));
        left.setTextColor(text3C);
        left.setTextSize(11);
        left.setGravity(Gravity.START);
        left.setPadding(0, dp(6), 0, 0);
        box.addView(left);

        // ---- 卡片里的手势提示（跟着卡一起飞走，比底部那行更容易看见）----
        box.addView(cardHintLine(done ? T.s("已打卡 · 左右推换目标")
                : g.downTaboo ? T.s("↑ 打卡   ↓ 按禁忌认领") : T.s("↑ 打卡"),
                done ? text3C : ACCENT));

        // 长按改数量由 Activity 的 dispatchTouchEvent 处理（自己计时），
        // 这里不能再挂 OnLongClickListener —— 两个计时会打架。
        return box;
    }

    /**
     * 禁忌卡（黑卡）：卡面是黑的，每天一张，永远排在队首。
     * 上滑 ＝ 今天做了（认领，冻结延长）· 下滑 ＝ 今天没做（放行，不延长）。
     */
    private View buildTabooCard(Entry e, int index) {
        final String name = e.taboo;
        boolean claimed = tabooClaimedToday(name);
        boolean declined = !claimed && tabooDeclinedToday(name);
        long until = StudyGate.tabooUntil(this);
        boolean holding = StudyGate.tabooActive(this);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(24), dp(16), dp(24));
        GradientDrawable bgd = round(dark ? TABOO_CARD_DARK : TABOO_CARD, dp(22));
        bgd.setStroke(dp(1), claimed ? 0xFF2E7D5B : TABOO_LINE);
        box.setBackground(bgd);

        // ---- 顶行 ----
        box.addView(cardHead(T.s("禁忌卡 · 每天一张"), index, TABOO_TEXT2));

        // ---- 禁忌名 ----
        TextView nameTv = new TextView(this);
        nameTv.setText(name);
        nameTv.setTextColor(claimed ? 0xFF9BE7C4 : TABOO_TEXT);
        nameTv.setTextSize(30);
        nameTv.setTypeface(bold());
        nameTv.setMaxLines(2);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        nameTv.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(16);
        box.addView(nameTv, nlp);

        TextView meta = new TextView(this);
        meta.setText(holding
                ? T.f("延时冻结至 %s · 认领时 %s", hmsOf(until), tabooPenaltySummary(this))
                : T.f("认领一次 · %s", tabooPenaltySummary(this)));
        meta.setTextColor(TABOO_TEXT2);
        meta.setTextSize(12);
        meta.setPadding(0, dp(6), 0, 0);
        box.addView(meta);

        // ---- 中间：一个「禁」字印章，黑卡的身份 ----
        LinearLayout stampWrap = new LinearLayout(this);
        stampWrap.setGravity(Gravity.CENTER);
        stampWrap.addView(tabooStamp(claimed, declined),
                new LinearLayout.LayoutParams(dp(178), dp(178)));
        box.addView(stampWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- 今天的状态 ----
        TextView state = new TextView(this);
        state.setTextSize(24);
        state.setTypeface(bold());
        state.setGravity(Gravity.START);
        if (claimed) {
            state.setText(T.s("✓ 今天认了"));
            state.setTextColor(greenC);
        } else if (declined) {
            state.setText(T.s("今天没做"));
            state.setTextColor(0xFFB9BAC3);
        } else {
            // 还没答这一问：手势就是答案（惩罚期的截止时间在上面 meta 行）
            state.setText(T.s("↑ 做了    ↓ 没做"));
            state.setTextColor(TABOO_TEXT);
        }
        box.addView(state);

        TextView sub = new TextView(this);
        sub.setTextSize(11);
        sub.setGravity(Gravity.START);
        sub.setPadding(0, dp(6), 0, 0);
        if (claimed) {
            sub.setText(T.f("已按开关记录认领 · %s · 长按可再认一次", tabooPenaltySummary(this)));
            sub.setTextColor(TABOO_TEXT2);
        } else if (declined) {
            sub.setText(T.s("今天没做 · 明天照常出现"));
            sub.setTextColor(TABOO_TEXT2);
        } else {
            sub.setText(T.s("上滑＝今天做了 · 下滑＝今天没做"));
            sub.setTextColor(TABOO_TEXT2);
        }
        box.addView(sub);

        // ---- 手势提示（跟着卡一起动） ----
        box.addView(cardHintLine(claimed ? T.s("已认领 · 左右推换卡") : "",
                claimed ? TABOO_TEXT2 : 0xFFFFFFFF));

        return box;
    }

    /** 黑卡中间那个「禁」字印章：认了就转绿，没做就压暗。 */
    private View tabooStamp(final boolean claimed, final boolean declined) {
        return new View(this) {
            private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(Canvas c) {
                float w = getWidth();
                float h = getHeight();
                float cx = w / 2f;
                float cy = h / 2f;
                float stroke = dp(7);
                float r = Math.min(w, h) / 2f - stroke;

                ring.setStyle(Paint.Style.STROKE);
                ring.setStrokeWidth(stroke);
                ring.setColor(claimed ? 0x553DDC84 : 0x24FFFFFF);
                c.drawCircle(cx, cy, r, ring);

                ring.setStrokeWidth(dp(1));
                ring.setColor(0x14FFFFFF);
                c.drawCircle(cx, cy, r - dp(15), ring);

                glyph.setColor(claimed ? greenC : (declined ? 0x59FFFFFF : TABOO_TEXT));
                glyph.setTextAlign(Paint.Align.CENTER);
                glyph.setTypeface(bold());
                glyph.setTextSize(dp(66));
                c.drawText(T.s("禁"), cx, cy + dp(23), glyph);
            }
        };
    }

    /**
     * 完成度圆环。
     *
     * 竖屏卡片中间那块地，用一条 6dp 的细进度条填不满 —— 会显得空荡荡的。
     * 圆环既是视觉重心，也把"我现在到哪儿了"讲清楚了。
     * 用 Canvas 画而不是嵌套 ProgressBar：自带的环形 ProgressBar 样式改不动。
     */
    private View ringView(final Goal g) {
        final int trackColor = trackC;
        final int fillColor = g.hit() ? greenC : ACCENT;
        final int numColor = g.hit() ? text2C : textC;
        final int capColor = text3C;
        final double percent = g.done > 0 && g.total > 0 ? g.done * 100 / g.total : 0;

        return new View(this) {
            private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint cap = new Paint(Paint.ANTI_ALIAS_FLAG);
            /** 当前画出来的百分比；生长期间从 0 走到目标值。 */
            private float shown;
            /** 生长结束（或根本没播）后为真：此后数字显示原始值，不被 min(100,·) 钳掉超额部分。 */
            private boolean settled;
            private boolean started;

            @Override
            protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                if (started) {
                    return;
                }
                started = true;
                float target = (float) Math.min(100, percent);
                // 只有首屏第一张卡生长：来回滑卡时每张都从 0 长出来是纯噪音。
                boolean grow = !ringGrown && MotionPolicy.enabled(getContext()) && target > 0f;
                ringGrown = true;
                if (!grow) {
                    shown = target;
                    settled = true;
                    return;
                }
                ValueAnimator animation = ValueAnimator.ofFloat(0f, target);
                animation.setDuration(MotionPolicy.duration(getContext(), Motion.PANEL));
                animation.setInterpolator(Motion.UNFOLD);
                animation.addUpdateListener(a -> {
                    shown = (Float) a.getAnimatedValue();
                    invalidate();
                });
                animation.addListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator a) {
                        settled = true;
                        invalidate();
                    }
                });
                animation.start();
            }

            @Override
            protected void onDraw(Canvas c) {
                float w = getWidth();
                float h = getHeight();
                float cx = w / 2f;
                float cy = h / 2f;
                float stroke = dp(9);
                float r = Math.min(w, h) / 2f - stroke;

                arc.setStyle(Paint.Style.STROKE);
                arc.setStrokeWidth(stroke);
                arc.setStrokeCap(Paint.Cap.ROUND);
                arc.setColor(trackColor);
                c.drawCircle(cx, cy, r, arc);

                if (shown > 0f) {
                    arc.setColor(fillColor);
                    c.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r),
                            -90f, 360f * shown / 100f, false, arc);
                }

                num.setColor(numColor);
                num.setTextAlign(Paint.Align.CENTER);
                num.setTypeface(bold());
                num.setTextSize(dp(34));
                // 数字跟着环走；落定后回到原始文案，超额完成时仍能显示 >100%。
                c.drawText(settled ? PercentText.percent(g.done, g.total)
                                : PercentText.of(shown, 100) + "%",
                        cx, cy + dp(7), num);

                cap.setColor(capColor);
                cap.setTextAlign(Paint.Align.CENTER);
                cap.setTypeface(uiFont());
                cap.setTextSize(dp(11));
                c.drawText(T.s("已完成"), cx, cy + dp(28), cap);
            }
        };
    }

    private View emptyCard() {
        LinearLayout box = new LinearLayout(this);
        box.setTag(R.id.visual_card,Boolean.TRUE);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(24), dp(32), dp(24), dp(32));
        GradientDrawable bgd = round(cardBg, dp(look.amap?16:22));
        bgd.setStroke(dp(1), lineC);
        box.setBackground(bgd);

        TextView t = new TextView(this);
        t.setText(T.s("还没有卡片"));
        t.setTextColor(textC);
        t.setTextSize(19);
        t.setTypeface(bold());
        t.setGravity(Gravity.CENTER);
        box.addView(t);

        TextView s = new TextView(this);
        s.setText(T.s("还没有学习目标。添加一个目标，开始记录每天的进度。"));
        s.setTextColor(text2C);
        s.setTextSize(12);
        s.setGravity(Gravity.CENTER);
        s.setLineSpacing(dp(4), 1f);
        s.setPadding(0, dp(10), 0, 0);
        box.addView(s);

        // 没有电脑的人卡在这页就死路一条了：给一条不依赖 PC 的起步路径
        TextView tplBtn = new TextView(this);
        tplBtn.setText(T.s("前往守卫的卡管理添加卡片 →"));
        tplBtn.setTextColor(ACCENT);
        tplBtn.setTextSize(13);
        tplBtn.setTypeface(bold());
        tplBtn.setPadding(0, dp(16), 0, 0);
        tplBtn.setMinHeight(dp(48));
        tplBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(CheckinActivity.this,CardManagementActivity.class));
            }
        });
        box.addView(tplBtn);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(20), dp(24), dp(20), dp(24));
        box.setLayoutParams(lp);
        return box;
    }

    private void renderDots() {
        dots.removeAllViews();
        for (int i = 0; i < cards.size(); i++) {
            Entry e = cards.get(i);
            View d = new View(this);
            boolean on = i == selected;
            boolean hit = entryHit(e);
            int col;
            if (hit) {
                col = greenC;
            } else if (on) {
                // 禁忌卡选中时用黑点（深色主题反白），白卡用品牌色
                col = e.type == Entry.TABOO ? (dark ? 0xFFEDEDEF : 0xFF111114) : ACCENT;
            } else {
                col = lineC;
            }
            d.setBackground(round(col, dp(3)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    dp(on ? 16 : 6), dp(6));
            lp.rightMargin = dp(5);
            lp.leftMargin = dp(5);
            dots.addView(d, lp);
        }
    }

    /* ==================== 手势 ==================== */

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        observeVisualTouchEvent(ev);
        if(ev.getActionMasked()==MotionEvent.ACTION_DOWN){cancelCardGesture();if(!cardTouchReady(ev))return super.dispatchTouchEvent(ev);gestureArmed=true;gestureCard=card;gestureEntry=entryAt(selected);gestureDay=StudyStore.today(this);}
        else if(!gestureArmed)return super.dispatchTouchEvent(ev);
        else if(ev.getPointerCount()>1||ev.getActionMasked()==MotionEvent.ACTION_POINTER_DOWN||card!=gestureCard||entryAt(selected)!=gestureEntry||!StudyStore.today(this).equals(gestureDay)){cancelCardGesture();dropPre();spring();return true;}

        if (vt == null) {
            vt = VelocityTracker.obtain();
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getRawX();
                downY = ev.getRawY();
                vX = 0f;
                vY = 0f;
                dir = DIR_NONE;
                thrFired = false;
                longFired = false;
                vt.clear();
                vt.addMovement(ev);
                ui.removeCallbacks(longPress);
                if (card != null && !busy) {
                    // 上一段的入场动画还没走完就又按住了：先收到终点。
                    // 不然手指在改 translationX、动画也在改，两边抢 —— 摸起来像打滑
                    settle();
                    ui.postDelayed(longPress, 480);
                }
                return super.dispatchTouchEvent(ev);

            case MotionEvent.ACTION_MOVE: {
                vt.addMovement(ev);
                float dx = ev.getRawX() - downX;
                float dy = ev.getRawY() - downY;
                if (dir == DIR_NONE) {
                    // 先看往哪个方向走，再决定这个手势归谁 ——
                    // 一上来就抢会把"点一下"也吃掉
                    if (Math.abs(dx) > dp(12) || Math.abs(dy) > dp(12)) {
                        ui.removeCallbacks(longPress);
                        dir = Math.abs(dy) >= Math.abs(dx) ? DIR_VERT : DIR_HORIZ;
                        // 拖动期间停掉呼吸投影：每帧改 elevation 会让整张卡（含大位图
                        // 和阴影）重绘一遍，和拖动叠在一起就是"粘手"
                        stopHover();
                        if (dir == DIR_HORIZ) {
                            // 一判出是横推就立刻把下一张摆进场，
                            // 而不是等松手才让新卡凭空出现
                            mountPre(dx < 0 ? 1 : -1);
                        }
                    }
                }
                if (dir != DIR_NONE && card != null && !busy) {
                    onMove(dx, dy);
                    return true;
                }
                return super.dispatchTouchEvent(ev);
            }

            case MotionEvent.ACTION_UP: {
                ui.removeCallbacks(longPress);
                vt.addMovement(ev);
                vt.computeCurrentVelocity(1000);
                vX = vt.getXVelocity();
                vY = vt.getYVelocity();
                vt.recycle();
                vt = null;
                float dx = ev.getRawX() - downX;
                float dy = ev.getRawY() - downY;
                int d = dir;
                dir = DIR_NONE;gestureArmed=false;gestureCard=null;gestureEntry=null;
                if (longFired) {
                    dropPre();     // 长按已经处理过，这次抬手不算数
                    return true;
                }
                if (d != DIR_NONE && !busy) {
                    onUp(d, dx, dy);
                    return true;
                }
                dropPre();
                return super.dispatchTouchEvent(ev);
            }

            case MotionEvent.ACTION_CANCEL: {
                ui.removeCallbacks(longPress);
                int d = dir;
                dir = DIR_NONE;gestureArmed=false;gestureCard=null;gestureEntry=null;
                if (vt != null) {
                    vt.recycle();
                    vt = null;
                }
                if (d != DIR_NONE && !busy) {
                    spring();
                    return true;
                }
                dropPre();
                return super.dispatchTouchEvent(ev);
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private int stageWidth() {
        int w = stage.getWidth();
        return w > 0 ? w : getResources().getDisplayMetrics().widthPixels;
    }

    private int stageHeight() {
        int h = stage.getHeight();
        return h > 0 ? h : getResources().getDisplayMetrics().heightPixels;
    }

    private int upThreshold() {
        int h = stage.getHeight();
        if (h <= 0) {
            h = getResources().getDisplayMetrics().heightPixels;
        }
        return Math.max(dp(120), Math.min(dp(230), (int) (h * 0.26f)));
    }

    /**
     * 下滑多远算「没做」。比上滑短一截 —— 拒绝比认领轻松，
     * 而且这张卡的存在意义是"先问一句"，不是拦人。
     */
    private int downThreshold() {
        int h = stage.getHeight();
        if (h <= 0) {
            h = getResources().getDisplayMetrics().heightPixels;
        }
        return Math.max(dp(90), Math.min(dp(190), (int) (h * 0.18f)));
    }

    /**
     * 横推多远算换一张。
     *
     * 原来是屏宽的 28%（1260px 的机器上要拖 353px ≈ 三分之一屏），
     * 手指根本走不到那么远 —— 每次都是"拖半天 → 弹回去"，这是僵硬的头号原因。
     * 现在 18%，而且快甩不看距离（见 {@link #flingX()}）。
     */
    private int sideThreshold() {
        return Math.max(dp(64), (int) (stageWidth() * 0.18f));
    }

    /** 甩到多快就算数。慢拖一般 <800px/s，快甩 >2500px/s。 */
    private float flingX() {
        return dp(420);
    }

    /**
     * 把下一个目标那张卡摆进场，压在当前卡下面。
     *
     * 原来横推时只有后面那个空壳（ghost）在动，前面一张在飞、后面空空荡荡，
     * 手感像在拖一张贴纸 —— 你不知道推过去会看见什么，所以越推越小心。
     */
    private void mountPre(int step) {
        dropPre();
        if (card == null) {
            return;
        }
        int idx = nextRotatable(step);
        if (idx < 0 || idx == selected) {
            return;   // 这个方向全是打过的卡：不摆预摆，推过去就是死路（阻尼提示）
        }
        TextView keep = cardHint;            // build*Card 会改这个字段，别把当前卡带偏
        View v = buildEntryCard(cards.get(idx), idx);
        cardHint = keep;
        floatify(v, dp(20));

        // 边距必须和真卡一模一样（dp(6)）：预摆这张稍窄一点点的话，
        // 松手落定那一刻 render() 用真边距重建，卡会"啪"地涨宽 20dp，
        // 里面的卡面跟着等比放大 —— 看起来就是"切换时卡片胀大了"。
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.setMargins(dp(18), dp(18), dp(18), dp(18));
        stage.addView(v, stage.indexOfChild(card), lp);
        // 轮换式：下一张就是一整页宽地停在旁边，两者**不重叠**。
        // 早先那版让它从后面 42% 处缩着浮上来，那是"抽卡/覆盖"的手感 ——
        // 两张叠着一起动，看着糊，也看不出到底翻没翻页。
        v.setTranslationX(stageWidth() * step);
        v.setAlpha(1f);

        // 后面那个空壳在横推时没有任何意义了（旁边就有一张真卡），先隐掉
        if (ghost != null) {
            ghost.setAlpha(0f);
        }

        pre = v;
        preIndex = idx;
        preStep = step;
    }

    /* ---------- 悬浮立体 ---------- */

    /** 小幅、缓慢变化的投影，拖动时交给手势接管。 */
    private ValueAnimator hoverAnim;
    @Override protected void onSaveInstanceState(Bundle out){
        if(unverifiedRec!=null){out.putString("motion_receipt_id",unverifiedRec.id);out.putString("motion_receipt_goal",unverifiedRec.goalId);
            out.putString("motion_receipt_date",unverifiedRec.date);out.putDouble("motion_receipt_amount",unverifiedRec.amount);out.putLong("motion_receipt_ts",unverifiedRec.ts);}
        if(pendingLoveId!=null){
            out.putString("love_photo_id",pendingLoveId);
            out.putInt("love_photo_source",pendingLoveSource);
            out.putString("love_photo_file",pendingLovePhoto==null?null:pendingLovePhoto.getAbsolutePath());
            out.putString("love_photo_target",pendingLoveTarget==null?null:pendingLoveTarget.toString());
        }
        super.onSaveInstanceState(out);
    }
    private long cardVisualGeneration;
    private StudyStore.Rec unverifiedRec;
    private volatile boolean confirmingReceipt;
    private boolean cardResumed;
    private Runnable completionReveal;
    private View completionRevealView;
    @Override protected void onMotionPolicyChanged(){if(!cardMotion()){cancelCardVisual();completionAnimation=null;selected=firstPendingCard();if(stage!=null)render(false);}}
    private void cancelCardVisual() {
        cardVisualGeneration++;
        if(completionRevealView!=null&&completionReveal!=null)completionRevealView.removeCallbacks(completionReveal);
        completionReveal=null;completionRevealView=null;
        if(stage!=null)for(int i=0;i<stage.getChildCount();i++)stage.getChildAt(i).animate().setListener(null).withEndAction(null).cancel();
        settle();busy=false;
    }


    private boolean cardMotion() { return MotionPolicy.enabled(this); }

    /** 圆角轮廓 + 投影高度：elevation 的影子只有配了 outline 才是圆角的。 */
    private void floatify(View v, float elevPx) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(22));
            }
        });
        v.setClipToOutline(false);
        v.setElevation(Math.min(elevPx, dp(16)));
        v.setCameraDistance(dp(1000));
        if (Build.VERSION.SDK_INT >= 28) {
            v.setOutlineAmbientShadowColor(0x33000000);
            v.setOutlineSpotShadowColor(0x55000000);
        }
    }

    private void startHover() { stopHover(); if(card!=null)card.setElevation(dp(12)); }

    private void stopHover() {
        if (hoverAnim != null) {
            hoverAnim.cancel();
            hoverAnim = null;
        }
    }

    /** 撤掉预摆的那张。 */
    private void dropPre() {        if (pre == null) {
            preIndex = -1;
            return;
        }
        View v = pre;
        pre = null;
        preIndex = -1;
        v.animate().cancel();
        stage.removeView(v);
    }

    /**
     * 卡面提示文字：内容/颜色真变了才 setText。
     *
     * 拖动时 onMove 每帧都会调一次 —— 直接 setText 的话每帧都会 requestLayout，
     * 整张卡（含卡面 Drawable）重新测量布局一遍，横推就一顿一顿的。
     */
    private void hint(String text, int color) {
        TextView t = cardHint;
        if (t == null) {
            return;
        }
        if (!text.contentEquals(t.getText())) {
            t.setText(text);
        }
        if (t.getCurrentTextColor() != color) {
            t.setTextColor(color);
        }
    }

    /** 把卡片收到静止状态（打断还没跑完的入场动画）。 */
    private void settle() {
        if (card == null) {
            return;
        }
        card.animate().cancel();
        card.setTranslationX(0f);
        card.setTranslationY(0f);
        card.setRotation(0f);
        card.setRotationX(0f);
        card.setRotationY(0f);
        card.setScaleX(1f);
        card.setScaleY(1f);
        card.setAlpha(1f);
        if (ghost != null) {
            ghost.animate().cancel();
            ghost.setScaleX(0.94f);
            ghost.setScaleY(0.94f);
            ghost.setTranslationX(0f);
            ghost.setTranslationY(dp(12));
            ghost.setAlpha(0.6f);
        }
        dropPre();
    }

    private void onMove(float dx, float dy) {
        if (dir == DIR_VERT) {
            verticalFeedback(dy);
            Entry ent = entryAt(selected);
            if (ent != null && (ent.type == Entry.MEMORY || ent.type == Entry.QUIZ || ent.type == Entry.SUMMARY)) {
                card.setTranslationY(dy * .2f);
                hint(ent.type == Entry.SUMMARY ? T.s("上滑前往总结") : entryHandled(ent) ? T.s("目标已完成") : T.s("上滑前往学习页面"), ACCENT);
                return;
            }
            if (ent != null && ent.type == Entry.TODO) {
                // 待办卡两个方向都有效：上＝完成，下＝延时。和学习/冻结完全无关。
                float up = Math.min(dy, 0f);
                float down = Math.max(dy, 0f);
                card.setTranslationY(dy);
                float pUp = Math.min(1f, -up / upThreshold());
                float pDown = Math.min(1f, down / downThreshold());
                float p = Math.max(pUp, pDown);
                if (cardMotion()) {
                    card.setRotationX(-3f * pUp + 2f * pDown);
                    card.setElevation(dp(16 + 8 * p));
                }
                if (ghost != null) {
                    float s = 0.94f + 0.06f * p;
                    ghost.setScaleX(s);
                    ghost.setScaleY(s);
                    ghost.setTranslationY(dp(12) * (1f - p));
                    ghost.setAlpha(0.6f + 0.4f * p);
                }
                if (!busy) {
                    if (p >= 1f && !thrFired) {
                        thrFired = true;
                        buzz(10);
                    } else if (p < 1f) {
                        thrFired = false;
                    }
                }
                if (pUp >= 1f) {
                    hint(T.s("松手，完成待办"), greenC);
                } else if (pDown >= 1f) {
                    hint(T.s("松手，设置延时"), redC);
                } else {
                    hint(T.s("↑ 完成待办   ↓ 延时提醒"), text2C);
                }
                return;
            }
            if (ent != null && ent.type == Entry.TABOO) {
                // 黑卡：两个方向都有意义 —— 上＝做了（认领），下＝没做（放行）。
                // 已经认过的卡两边都重阻尼（今天这一笔已经记完了）。
                boolean claimed = tabooClaimedToday(ent.taboo);
                float up = Math.min(dy, 0f);
                float down = Math.max(dy, 0f);
                float t = (up + down) * (claimed ? 0.2f : 1f);
                card.setTranslationY(t);
                float pUp = claimed ? 0f : Math.min(1f, -up / upThreshold());
                float pDown = claimed ? 0f : Math.min(1f, down / downThreshold());
                float p = Math.max(pUp, pDown);
                if (cardMotion()) { card.setRotationX(-3f * pUp + 2f * pDown); card.setElevation(dp(16 + 8 * p)); }
                if (ghost != null) {
                    float s = 0.94f + 0.06f * p;
                    ghost.setScaleX(s);
                    ghost.setScaleY(s);
                    ghost.setTranslationY(dp(12) * (1f - p));
                    ghost.setAlpha(0.6f + 0.4f * p);
                }
                if (!busy && !claimed) {
                    if (p >= 1f && !thrFired) {
                        thrFired = true;
                        buzz(12);
                    } else if (p < 1f) {
                        thrFired = false;
                    }
                }
                if (claimed) {
                    hint(T.s("今天已认领 · 左右推换卡"), TABOO_TEXT2);
                } else if (pUp >= 1f) {
                    hint(T.s("松手，认领「") + ent.taboo + T.s("」"), 0xFFFFFFFF);
                } else if (pDown >= 1f) {
                    hint(T.s("松手，今天没做"), 0xFFC9CAD1);
                } else {
                    hint(T.s("↑ 做了   ↓ 没做"), 0xB3FFFFFF);
                }
                return;
            }
            // 目标白卡：往上推 = 打卡；开了「下滑按禁忌卡」的目标，下滑也有效。
            boolean done = entryHandled(ent);
            boolean downTaboo = !done && ent != null && ent.type == Entry.GOAL
                    && ent.goal != null && ent.goal.downTaboo;
            float up = Math.min(dy, 0f);
            float down = Math.max(dy, 0f) * (downTaboo ? 1f : 0.2f);
            float t = (up + down) * (done ? 0.2f : 1f);
            card.setTranslationY(t);
            float pUp = done ? 0f : Math.min(1f, -up / upThreshold());
            float pDown = downTaboo ? Math.min(1f, down / downThreshold()) : 0f;
            float p = Math.max(pUp, pDown);
            if (cardMotion()) { card.setRotationX(-3f * pUp + 2f * pDown); card.setElevation(dp(16 + 8 * p)); }
            // 上滑只推当前这张：不摆"下一张"跟上来（切不切目标由用户左右推决定）
            if (ghost != null) {
                float s = 0.94f + 0.06f * p;
                ghost.setScaleX(s);
                ghost.setScaleY(s);
                ghost.setTranslationY(dp(12) * (1f - p));
                ghost.setAlpha(0.6f + 0.4f * p);
            }
            if (!busy && !done) {
                if (p >= 1f && !thrFired) {
                    thrFired = true;
                    buzz(12);
                } else if (p < 1f) {
                    thrFired = false;
                }
            }
            if (done) {
                hint(T.s("已打卡 · 左右推换目标"), text3C);
            } else if (pDown >= 1f) {
                hint(T.s("松手，按禁忌认领"), redC);
            } else if (pUp >= 1f) {
                hint(ent != null && ent.type == Entry.LOVE
                        ? T.s("松手，拍照并完成热爱") : T.s("松手，打卡"), greenC);
            } else if (downTaboo) {
                hint(T.s("↑ 打卡   ↓ 按禁忌认领"), ACCENT);
            } else {
                hint(T.s("↑ 打卡"), ACCENT);
            }
        } else {
            // 这个方向没有可换的目标（只有一个目标 / 该方向的都打完了）＝ 死路：
            // 给一个很重的阻尼。拉不动比"能拉动、但结果还是自己"更诚实
            boolean alone = nextRotatable(dx < 0 ? 1 : -1) < 0;
            float eff = alone ? dx * 0.26f : dx;
            card.setTranslationX(eff);
            float p = Math.min(1f, Math.abs(eff) / sideThreshold());
            // 立体感：横推时卡随方向侧转，像绕着竖轴转过去
            card.setRotationY(-eff * 0.012f);

            if (pre != null) {
                // 两张卡同步平移：当前这张走多少，旁边那张就补多少 ——
                // 这就是"轮换"，手指下面是一条卡片带，不是两张叠着的卡
                pre.setTranslationX(stageWidth() * preStep + eff);
            }

            if (!busy && !alone && p >= 1f && !thrFired) {
                thrFired = true;
                buzz(8);
            } else if (p < 1f) {
                thrFired = false;
            }
            Entry cur = entryAt(selected);
            boolean hit = entryHit(cur);
            if (alone) {
                hint(T.s("这个方向没有可换的卡了"), hit ? text3C : ACCENT);
            } else if (p >= 1f) {
                hint(dx < 0 ? T.s("松手，看下一个 →") : T.s("← 松手，看上一个"), ACCENT);
            } else {
                hint(hit ? T.s("已处理 · 左右推换卡") : "", hit ? text3C : ACCENT);
            }
        }
    }

    private void onUp(int d, float dx, float dy) {
        if (d == DIR_VERT) {
            Entry ent = entryAt(selected);
            if (ent != null && (ent.type == Entry.MEMORY || ent.type == Entry.QUIZ || ent.type == Entry.SUMMARY)) {
                dropPre(); spring();
                if (dy < -dp(24) && (!entryHandled(ent) || ent.type == Entry.SUMMARY)) {
                    Intent learn = new Intent(this, ent.type == Entry.MEMORY ? MemoryActivity.class : ent.type == Entry.QUIZ ? QuizActivity.class : HistoryActivity.class);
                    learn.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);learn.putExtra("open_learning",true);
                    if (ent.type == Entry.SUMMARY) {learn.putExtra(HistoryActivity.EXTRA_WEEKLY, true);learn.putExtra("summary_key",ent.summary.key);}
                    startActivity(learn);
                }
                return;
            }
            if(ent!=null&&ent.type==Entry.LOVE){
                if(!entryHandled(ent)&&(dy<=-upThreshold()||(vY < -flingX()&&dy < -dp(24))))claimLove(ent);else{dropPre();spring();}return;
            }
            if (ent != null && ent.type == Entry.TODO) {
                if (dy <= -upThreshold() || (vY < -flingX() && dy < -dp(24))) {
                    completeTodo(ent);
                } else if (dy >= downThreshold() || (vY > flingX() && dy > dp(24))) {
                    deferTodo(ent);
                } else {
                    dropPre();
                    spring();
                }
                return;
            }
            if (ent != null && ent.type == Entry.TABOO) {
                if (tabooClaimedToday(ent.taboo)) {
                    dropPre();
                    spring();   // 今天认过了：竖推无效，直接弹回
                } else if (dy <= -upThreshold() || (vY < -flingX() && dy < -dp(24))) {
                    claimTabooFromCard(ent);       // 上滑 = 做了
                } else if (dy >= downThreshold() || (vY > flingX() && dy > dp(24))) {
                    declineTabooFromCard(ent);     // 下滑 = 没做
                } else {
                    dropPre();
                    spring();
                }
                return;
            }
            boolean doneNow = ent != null && ent.goal != null && ent.goal.hit();
            if (doneNow) {
                dropPre();
                spring();   // 已打卡：竖推无效，直接弹回，连提示都不弹
            } else if (dy <= -upThreshold() || (vY < -flingX() && dy < -dp(24))) {
                commit();   // 距离够或甩得够快 —— pre 留着给 commit 平移补位
            } else if (ent != null && ent.type == Entry.GOAL && ent.goal != null
                    && ent.goal.downTaboo
                    && (dy >= downThreshold() || (vY > flingX() && dy > dp(24)))) {
                claimGoalDownTaboo(ent);   // 下滑 = 按禁忌卡认领执行，但不记打卡
            } else {
                dropPre();
                spring();
            }
            return;
        }
        if (cards.isEmpty()) {
            spring();
            return;
        }
        // 距离够 —— 或者甩得够快。原来只认距离：快甩一下没拖满 28% 就弹回去，
        // 手指明明在动、卡却不认，这是"僵硬"最直接的来源。
        int step = 0;
        if (dx <= -sideThreshold() || (vX < -flingX() && dx < -dp(24))) {
            step = 1;     // 往左推 = 下一个（新卡从右边进）
        } else if (dx >= sideThreshold() || (vX > flingX() && dx > dp(24))) {
            step = -1;    // 往右推 = 上一个
        }
        // 这个方向全是打过卡的：不放行，弹回
        if (step == 0 || nextRotatable(step) < 0) {
            spring();
        } else {
            flyTo(step);
        }
    }

    private void spring() {
        if (card != null) {
            card.animate().translationX(0).translationY(0).rotation(0).alpha(1f)
                    .scaleX(1f).scaleY(1f).rotationX(0f).rotationY(0f)
                    .setInterpolator(Motion.OUT_SOFT)
                    .setDuration(MotionPolicy.duration(CheckinActivity.this,Motion.ENTER)).start();
        }
        if (ghost != null) {
            ghost.animate().scaleX(0.94f).scaleY(0.94f).translationX(0)
                    .translationY(dp(12)).alpha(0.6f)
                    .setInterpolator(Motion.OUT_SOFT)
                    .setDuration(MotionPolicy.duration(CheckinActivity.this,Motion.ENTER)).start();
        }
        if (pre != null) {
            // 没换成就滑回原来那格，不能直接删 —— 直接删等于"啪"地消失
            // preStep==0 是竖向带：滑回舞台下面；横推的滑回左右那一格
            final View v = pre;
            final int st = preStep;
            final float backX = st == 0 ? v.getTranslationX() : stageWidth() * st;
            final float backY = st == 0 ? stageHeight() : v.getTranslationY();
            pre = null;
            preIndex = -1;
            v.animate().translationX(backX).translationY(backY)
                    .setInterpolator(Motion.OUT_SOFT)
                    .setDuration(MotionPolicy.duration(CheckinActivity.this,Motion.EXIT))
                    .withEndAction(new Runnable() {
                        public void run() {
                            stage.removeView(v);
                        }
                    }).start();
        }
        Entry cur = entryAt(selected);
        if (cur != null) {
            boolean hit = entryHit(cur);
            hint(hit ? T.s("已处理 · 左右推换卡") : "",
                    cur.type == Entry.TABOO ? TABOO_TEXT2 : (hit ? text3C : ACCENT));
        }
        startHover();   // 手势结束，呼吸投影接回来
    }

    /**
     * 换目标：当前这张飞出去，预摆的那张接手。
     *
     * ★ 两张一起动。原来只有当前卡飞走，新的要等 190ms 后才从 64dp 外淡进来，
     *   中间那段空场就是"顿一下"的来源；而且 render() 自己还有一段从 y+56 的入场，
     *   两段动画叠在一起，看着是糊的。
     */
    private void flyTo(final int step) {
        if (card == null) {
            stepBy(step);
            render();
            return;
        }
        busy = true;
        final View out = card;
        final View in = pre;
        pre = null;
        preIndex = -1;

        float w = stageWidth();
        // 出去 = 整整一页宽，进来那张从整整一页宽处补位：轮换，不是盖上去
        out.animate().translationX(-step * w)
                .setInterpolator(Motion.IN_OUT)
                .setDuration(MotionPolicy.duration(CheckinActivity.this,Motion.EXIT))
                .withEndAction(new Runnable() {
                    public void run() {
                        if (in != null) {
                            stage.removeView(in);
                        }
                        stepBy(step);
                        render(false);      // 只重排，不再自带一段入场
                        busy = false;
                        if (in == null) {
                            enterFrom(step);   // 没有预摆卡时补一段入场
                        }
                    }
                }).start();

        if (in != null) {
            in.animate().translationX(0)
                    .setInterpolator(Motion.IN_OUT)
                    .setDuration(MotionPolicy.duration(CheckinActivity.this,Motion.EXIT)).start();
        }
    }

    /** 只改下标，不重排 —— 重排要等动画走到位。打过卡的不参与轮换。 */
    private void stepBy(int step) {
        int idx = nextRotatable(step);
        if (idx >= 0) {
            selected = idx;
        }
    }

    /** 沿 step 方向找下一张「还没处理」的卡（跳过打过卡的）；没有返回 -1。 */
    private int nextRotatable(int step) {
        if (cards.isEmpty()) {
            return -1;
        }
        int n = cards.size();
        for (int i = 1; i <= n; i++) {
            int idx = ((selected + step * i) % n + n) % n;
            if (!entryHandled(cards.get(idx))) {
                return idx;
            }
        }
        return -1;
    }

    /** 新卡从哪一侧补进来：和刚出去的那张相反，正好一格。 */
    private void enterFrom(int step) {
        if (card == null) {
            return;
        }
        card.setTranslationX(stageWidth() * step);
        card.animate().translationX(0)
                .setInterpolator(Motion.OUT)
                .setDuration(MotionPolicy.duration(CheckinActivity.this,Motion.ENTER)).start();
    }

    /* ==================== 提交 ==================== */

    private void commit() {
        final Goal g=current();
        if(g==null||busy){spring();return;}
        if(g.hit()){spring();toast(T.s("今天已经打过卡了"));return;}
        record(g,defaultAmount(g),()->{
            final View c=card,in=pre;pre=null;preIndex=-1;
            Runnable after=()->{busy=false;if(in!=null)stage.removeView(in);int next=cards.isEmpty()?-1:nextPendingCardFrom(selected);selected=next>=0?next:firstPendingCard();render(false);enterFromUp();};
            if(c!=null)dismissCardUp(c,after);else after.run();
        });
    }

    private void claimLove(Entry e){
        if(busy)return;
        launchLoveCamera(e.love.optString("id"),LOVE_SOURCE_CARD);
    }

    /** 完成页的可选入口：热爱卡不再每天进卡组，想领才点这里挑一张。 */
    private void addLoveEntry() {
        try {
            CardData data = CardStore.snapshot(this);
            java.util.List<String> ids = new java.util.ArrayList<>(), labels = new java.util.ArrayList<>();
            for (int i = 0; i < data.love().length(); i++) {
                org.json.JSONObject c = data.love().optJSONObject(i);
                if (c != null && !c.optBoolean("archived")) {
                    ids.add(c.optString("id"));
                    labels.add(c.optString("title"));
                }
            }
            if (ids.isEmpty()) return;
            final boolean claimed = data.earnedToday(this, System.currentTimeMillis());
            final boolean full = data.ticketLimitReached();
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.CENTER;
            LinearLayout empty=new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(24),dp(24),dp(24),dp(24));
            // 完成态必须一眼看出"做完了"：原来这里写的是「打卡」+ 日期，
            // 和 emptyCard() 的空态长得几乎一样，用户分不清"做完了"和"还没开始"。
            TextView mark = new TextView(this);
            mark.setText("✓");
            mark.setTextSize(30);
            mark.setTextColor(greenC);
            mark.setGravity(Gravity.CENTER);
            empty.addView(mark);
            TextView heading=new TextView(this);
            heading.setText(T.s("今天的卡都处理完了"));heading.setTextSize(24);heading.setTextColor(textC);
            SwissTypography.role(heading,SwissTypography.Role.TITLE);
            empty.addView(heading);
            TextView date=new TextView(this);
            date.setText(new java.text.SimpleDateFormat(T.s("M月d日 EEEE"),java.util.Locale.getDefault()).format(new java.util.Date()));
            date.setTextSize(13);date.setTextColor(text2C);date.setPadding(0,dp(8),0,dp(24));
            empty.addView(date);
            // 满 3 张后完成页不再提供领取入口，只保留完成状态。
            if (!full) {
                TextView entry = new TextView(this);
                entry.setText(claimed ? T.s("今天的热爱已领取") : T.s("＋ 添加热爱卡"));
                entry.setTextColor(claimed ? text2C : look.accent());
                entry.setTextSize(15);
                entry.setGravity(Gravity.CENTER);
                entry.setPadding(dp(24), dp(16), dp(24), dp(16));
                GradientDrawable bg = round(cardBg, dp(10));
                bg.setStroke(dp(1), lineC);
                entry.setBackground(bg);
                empty.addView(entry);
                entry.setOnClickListener(v -> chooseLove(ids, labels, claimed));
            }
            stage.addView(empty, lp);
        } catch (RuntimeException ignored) {
        }
    }

    private void chooseLove(java.util.List<String> ids, java.util.List<String> labels, boolean already) {
        if (already) { toast(T.s("今天已完成一张热爱卡")); return; }
        ThemeStore.dialog(this).setTitle(T.s("选择一张热爱卡"))
                .setItems(labels.toArray(new String[0]), (d, w) -> claimLoveFromDone(ids.get(w)))
                .setNegativeButton(T.s("取消"), null).show();
    }

    /** 从完成页直接领：台上没有卡，不走卡片滑动动画。 */
    private void claimLoveFromDone(String id) {
        if (busy) return;
        launchLoveCamera(id, LOVE_SOURCE_DONE);
    }

    private void launchLoveCamera(String id,int source){
        if(busy)return;
        if(id==null||id.isEmpty()){toast(T.s("热爱卡数据已失效"));return;}
        if(CardStore.snapshot(this).ticketLimitReached()){
            toast(T.s("热爱券最多累计 3 张，先用掉一张再领"));return;
        }
        ensureGalleryRead();
        File dir=LovePhotoProvider.dir(this);
        if(!dir.isDirectory()&&!dir.mkdirs()){toast(T.s("照片目录无法创建，请重试"));return;}
        File photo=new File(dir,java.util.UUID.randomUUID().toString()+".jpg");
        try{if(!photo.createNewFile())throw new java.io.IOException();}
        catch(Exception error){toast(T.s("照片文件无法创建，请重试"));return;}
        // ColorOS 相机不往 EXTRA_OUTPUT 写字节（真机实测返回 0 字节），改用内置 Camera2 拍照页。
        Intent camera=new Intent(this,LoveCameraActivity.class);
        camera.putExtra(LoveCameraActivity.EXTRA_OUT,photo.getAbsolutePath());
        pendingLoveId=id;pendingLoveSource=source;pendingLovePhoto=photo;
        pendingLoveTarget=null;pendingLoveCaptureAt=System.currentTimeMillis()/1000L;busy=true;
        savePendingLovePhoto();
        LoveCaptureService.hold(this);
        try{startActivityForResult(camera,RC_LOVE_PHOTO);}
        catch(ActivityNotFoundException error){
            clearPendingLovePhoto();photo.delete();busy=false;
            LoveCaptureService.release(this);
            toast(T.s("没有可用的相机，无法领取热爱券"));
        }
        catch(RuntimeException error){
            clearPendingLovePhoto();photo.delete();busy=false;
            LoveCaptureService.release(this);
            toast(T.s("相机无法打开，请重试"));
        }
    }

    /** 相机常把拍摄交给另一个 Activity，逐个授权，不能只认 resolveActivity 的第一个。 */
    private void grantLoveCaptureTarget(Intent camera,Uri target){
        int flags=Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION;
        int granted=0;
        try{
            java.util.List<android.content.pm.ResolveInfo> handlers=
                    getPackageManager().queryIntentActivities(camera,
                            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            for(android.content.pm.ResolveInfo handler:handlers){
                if(handler.activityInfo==null)continue;
                try{
                    grantUriPermission(handler.activityInfo.packageName,target,flags);
                    granted++;
                    android.util.Log.w(Guard.TAG,"love camera grant: "
                            +handler.activityInfo.packageName+" target=provider");
                }catch(RuntimeException error){
                    android.util.Log.w(Guard.TAG,"love camera grant failed: "
                            +handler.activityInfo.packageName+" "
                            +error.getClass().getSimpleName());
                }
            }
        }catch(RuntimeException error){
            android.util.Log.w(Guard.TAG,"love camera query failed: "
                    +error.getClass().getSimpleName());
        }
        if(granted==0)android.util.Log.w(Guard.TAG,"love camera grant: no handler");
    }

    /** 读相册权限：兜底要按时间找刚拍的那张。设备所有者直接代授，否则走系统弹窗。 */
    private void ensureGalleryRead(){
        String permission=Build.VERSION.SDK_INT>=33
                ?"android.permission.READ_MEDIA_IMAGES"
                :"android.permission.READ_EXTERNAL_STORAGE";
        try{
            if(checkSelfPermission(permission)==android.content.pm.PackageManager.PERMISSION_GRANTED)
                return;
        }catch(Throwable ignored){return;}
        try{
            android.app.admin.DevicePolicyManager dpm=
                    (android.app.admin.DevicePolicyManager)getSystemService(DEVICE_POLICY_SERVICE);
            if(dpm!=null&&dpm.isDeviceOwnerApp(getPackageName())
                    &&dpm.setPermissionGrantState(Guard.admin(this),getPackageName(),permission,
                    android.app.admin.DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED))
                return;
        }catch(Throwable ignored){}
        try{requestPermissions(new String[]{permission},RC_LOVE_MEDIA_READ);}
        catch(Throwable ignored){}
    }

    /** API 29+ 建一个 pending 的相册项当拍照目标，相机普遍能写；写完再拷回私有目录。 */
    private Uri createCaptureTarget(String name){
        if(Build.VERSION.SDK_INT<29)return null;
        try{
            android.content.ContentValues values=new android.content.ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME,name);
            values.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_PICTURES+"/AFS");
            values.put(MediaStore.Images.Media.IS_PENDING,1);
            return getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
        }catch(Throwable error){
            android.util.Log.w(Guard.TAG,"love media target failed: "
                    +error.getClass().getSimpleName());
            return null;
        }
    }

    private void deleteCaptureTarget(Uri target){
        if(target==null)return;
        try{getContentResolver().delete(target,null,null);}catch(RuntimeException ignored){}
    }

    /** 相机失败时也要把相册临时项落成正式照片，别让刚拍的那张消失。 */
    private void finalizeCaptureTarget(Uri target){
        if(target==null)return;
        try{
            android.content.ContentValues values=new android.content.ContentValues();
            values.put(MediaStore.Images.Media.IS_PENDING,0);
            getContentResolver().update(target,values,null,null);
        }catch(Throwable error){
            android.util.Log.w(Guard.TAG,"love finalize failed: "
                    +error.getClass().getSimpleName());
        }
    }

    /**
     * 等相机把图写完再校验。OEM 相机经常先回 RESULT_OK 再在后台写盘，
     * 立刻读会拿到 0 字节；最多等 8 秒，仍失败就直接从相机给的 Uri 导入。
     */
    private String awaitLovePhoto(File photo,Uri target){
        boolean external=target!=null
                &&!LovePhotoProvider.AUTHORITY.equals(target.getAuthority());
        if(photo==null)return external?importLovePhoto(target):null;
        for(int attempt=0;attempt<40;attempt++){
            if(external){
                if(LovePhotoProvider.decodable(getContentResolver(),target)){
                    try{LovePhotoProvider.copy(getContentResolver(),target,photo);}
                    catch(Exception error){
                        android.util.Log.w(Guard.TAG,"love copy failed: "
                                +error.getClass().getSimpleName());
                    }
                    if(LovePhotoProvider.decodable(photo))return photo.getAbsolutePath();
                }
            }else if(LovePhotoProvider.decodable(photo)){
                return photo.getAbsolutePath();
            }
            try{Thread.sleep(200L);}
            catch(InterruptedException stopped){Thread.currentThread().interrupt();break;}
        }
        if(external){
            String imported=importLovePhoto(target);
            if(imported!=null){photo.delete();return imported;}
        }
        android.util.Log.w(Guard.TAG,"love capture invalid: bytes="
                +(photo.isFile()?photo.length():-1L)
                +" target="+(external?"media":"provider"));
        return null;
    }

    /**
     * 相机返回后在工作线程里收图。相册兜底再等几秒，ColorOS 有时在相机
     * 退回应用之后才把文件插进 MediaStore；主线程不能为了这件事卡住。
     */
    private String resolveLovePhoto(File photo,Uri target,long capturedAt,
                                    int result,Intent data){
        String photoPath=null;
        if(photo!=null)photoPath=awaitLovePhoto(photo,target);
        boolean external=target!=null
                &&!LovePhotoProvider.AUTHORITY.equals(target.getAuthority());
        if(external){
            if(photoPath!=null)deleteCaptureTarget(target);
            else finalizeCaptureTarget(target);
        }
        if(photoPath==null&&capturedAt>0L){
            long since=Math.max(0L,capturedAt-2L);
            for(int attempt=0;attempt<10&&photoPath==null;attempt++){
                photoPath=importNewestCameraPhoto(since);
                if(photoPath!=null)break;
                try{Thread.sleep(300L);}
                catch(InterruptedException stopped){
                    Thread.currentThread().interrupt();break;
                }
            }
        }
        if(photoPath==null&&data!=null){
            Bitmap thumbnail=data.getParcelableExtra("data");
            if(thumbnail!=null){
                try{photoPath=saveLoveThumbnail(thumbnail);}
                catch(Exception ignored){photoPath=null;}
            }
        }
        return photoPath;
    }

    private void clearPendingLovePhoto(){
        pendingLoveId=null;pendingLoveSource=0;pendingLovePhoto=null;pendingLoveTarget=null;
        pendingLoveCaptureAt=0L;
        getSharedPreferences(LOVE_PENDING,0).edit().clear().apply();
    }

    /** 相机把 App 顶到后台时进程可能被系统回收，待领取的卡 id 不能只放在内存里。 */
    private void savePendingLovePhoto(){
        if(pendingLoveId==null||pendingLoveId.isEmpty())return;
        getSharedPreferences(LOVE_PENDING,0).edit()
                .putString("id",pendingLoveId)
                .putInt("source",pendingLoveSource)
                .putString("file",pendingLovePhoto==null?null:pendingLovePhoto.getAbsolutePath())
                .putString("target",pendingLoveTarget==null?null:pendingLoveTarget.toString())
                .putLong("at",pendingLoveCaptureAt)
                .putLong("saved",System.currentTimeMillis())
                .apply();
    }

    private void restorePendingLovePhoto(){
        android.content.SharedPreferences sp=getSharedPreferences(LOVE_PENDING,0);
        long saved=sp.getLong("saved",0L);
        if(saved<=0L||System.currentTimeMillis()-saved>LOVE_PENDING_TTL_MS){
            sp.edit().clear().apply();
            return;
        }
        String id=sp.getString("id",null);
        String path=sp.getString("file",null);
        File photo=path==null?null:new File(path);
        if(photo!=null&&!photo.isFile())photo=null;
        if(id==null||id.isEmpty()){
            sp.edit().clear().apply();
            return;
        }
        pendingLoveId=id;
        pendingLoveSource=sp.getInt("source",0);
        pendingLovePhoto=photo;
        String target=sp.getString("target",null);
        pendingLoveTarget=target==null?null:Uri.parse(target);
        pendingLoveCaptureAt=sp.getLong("at",0L);
        // 只有相机占位文件还在时才需要锁住“领取”按钮；相册兜底阶段照片为空，
        // 仍要保留 id，否则进程回收后重选相册会报“热爱卡数据已失效”。
        busy=photo!=null;
        final String watchdog=id;
        if(busy)ui.postDelayed(()->{
            // 看门狗只解除按钮锁，绝不丢待领取的卡 id：相机可能还停在前台。
            if(watchdog.equals(pendingLoveId))busy=false;
        },20000L);
    }

    /**
     * 有些相机完全忽略 EXTRA_OUTPUT，把照片存进自己的相册。
     * 这里按拍照开始时间找刚新增的那张，导入后再删掉相册副本。
     */
    private String importNewestCameraPhoto(long sinceSeconds){
        android.database.Cursor cursor=null;
        try{
            cursor=getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Images.Media._ID,MediaStore.Images.Media.SIZE},
                    MediaStore.Images.Media.DATE_ADDED+" >= ? AND "
                            +MediaStore.Images.Media.SIZE+" > 0",
                    new String[]{String.valueOf(sinceSeconds)},
                    MediaStore.Images.Media.DATE_ADDED+" DESC");
            if(cursor!=null&&cursor.moveToFirst()){
                long rowId=cursor.getLong(0);
                long bytes=cursor.getLong(1);
                Uri uri=android.content.ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,rowId);
                String path=importLovePhoto(uri);
                if(path!=null){
                    deleteCaptureTarget(uri);
                    android.util.Log.w(Guard.TAG,
                            "love capture fallback: imported gallery image bytes="+bytes);
                    return path;
                }
            }
        }catch(Throwable error){
            android.util.Log.w(Guard.TAG,"love gallery fallback failed: "
                    +error.getClass().getSimpleName()
                    +" since="+sinceSeconds);
        }finally{
            if(cursor!=null)try{cursor.close();}catch(RuntimeException ignored){}
        }
        return null;
    }

    private String saveLoveThumbnail(Bitmap bitmap)throws Exception{
        File dir=LovePhotoProvider.dir(this);
        if(!dir.isDirectory()&&!dir.mkdirs())throw new java.io.IOException();
        File out=new File(dir,java.util.UUID.randomUUID().toString()+".jpg");
        try(FileOutputStream stream=new FileOutputStream(out)){
            if(!bitmap.compress(Bitmap.CompressFormat.JPEG,90,stream))throw new java.io.IOException();
        }
        if(out.length()<=0L){out.delete();throw new java.io.IOException();}
        return out.getAbsolutePath();
    }

    /** 相机彻底不给图时的兜底：可以重拍，也可以直接挑一张本机照片。 */
    private void offerLoveFallback(String id,int source){
        if(id==null||id.isEmpty()){toast(T.s("热爱卡数据已失效"));return;}
        pendingLoveId=id;pendingLoveSource=source;
        savePendingLovePhoto();
        ThemeStore.dialog(this)
                .setTitle(T.s("相机里没有拿到照片"))
                .setMessage(T.s("可以重拍，或从相册选一张照片。"))
                .setPositiveButton(T.s("重拍"),(dialog,which)->{
                    String keepId=pendingLoveId;int keepSource=pendingLoveSource;
                    clearPendingLovePhoto();
                    launchLoveCamera(keepId,keepSource);
                })
                .setNeutralButton(T.s("从相册选"),(dialog,which)->pickLovePhoto())
                .setOnCancelListener(dialog->{
                    clearPendingLovePhoto();
                    LoveCaptureService.release(this);
                })
                .show();
    }

    private void pickLovePhoto(){
        Intent pick=new Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE);
        try{startActivityForResult(Intent.createChooser(pick,T.s("选择照片")),RC_LOVE_PICK);}
        catch(RuntimeException error){
            clearPendingLovePhoto();
            toast(T.s("没有可用的相册，无法选择照片"));
        }
    }

    private String importLovePhoto(Uri src){
        if(src==null)return null;
        File dir=LovePhotoProvider.dir(this);
        if(!dir.isDirectory()&&!dir.mkdirs())return null;
        File out=new File(dir,java.util.UUID.randomUUID().toString()+".jpg");
        try{
            LovePhotoProvider.copy(getContentResolver(),src,out);
            if(out.length()>0L&&LovePhotoProvider.decodable(out))return out.getAbsolutePath();
        }catch(Exception error){
            android.util.Log.w(Guard.TAG,"love import failed: "
                    +error.getClass().getSimpleName());
        }
        out.delete();
        return null;
    }

    private void deleteLovePhoto(String path){
        if(path==null||path.trim().isEmpty())return;
        try{new File(path).delete();}catch(RuntimeException ignored){}
    }

    private void completeLoveClaim(String id,int source,String photoPath){
        if(id==null||id.isEmpty()){
            deleteLovePhoto(photoPath);busy=false;toast(T.s("热爱卡数据已失效"));return;
        }
        if(source==LOVE_SOURCE_DONE){
            try{
                if(!CardStore.claim(this,id,photoPath)){
                    deleteLovePhoto(photoPath);busy=false;toast(T.s("这张卡今天已攒过券"));refreshAsync();return;
                }
            }catch(RuntimeException error){
                deleteLovePhoto(photoPath);busy=false;toast(error.getMessage());return;
            }
            busy=false;syncGuard();
            ThemeStore.dialog(this).setTitle(T.s("已拍照并攒一张热爱券"))
                    .setMessage(T.s("照片只保存在本机。领取满 24 小时后才能在卡管理使用；用一张立刻解冻时段冻结。"))
                    .setPositiveButton(T.s("收下"), null).show();
            refreshAsync();
            return;
        }
        try{
            if(!CardStore.claim(this,id,photoPath)){
                deleteLovePhoto(photoPath);busy=false;toast(T.s("这张卡今天已攒过券"));refreshAsync();return;
            }
        }catch(RuntimeException error){
            deleteLovePhoto(photoPath);busy=false;toast(error.getMessage());spring();return;
        }
        busy=true;dropPre();final View completed=card;syncGuard();
        ThemeStore.dialog(this).setTitle(T.s("已拍照并攒一张热爱券"))
                .setMessage(T.s("照片只保存在本机。领取满 24 小时后才能在卡管理使用。"))
                .setPositiveButton(T.s("收下"),null).show();
        Runnable after=()->{busy=false;selected=-1;refreshAsync();enterFromUp();};
        if(completed!=null)dismissCardUp(completed,after);else after.run();
    }

    /* ==================== 待办卡：完成 / 取消 ==================== */

    /** 上滑：把这条待办标成完成。只改待办自己的状态，不碰学习进度与冻结。 */
    private void completeTodo(final Entry e) {
        if (busy || e == null || e.type != Entry.TODO || e.todo == null || entryAt(selected) != e) {
            dropPre();
            spring();
            return;
        }
        TodoStore.Todo next;
        try {
            next = TodoStore.completeOccurrence(this, e.todo.id, System.currentTimeMillis());
            if (next == null) {
                toast(T.s("这条待办已经处理过"));
                refreshAsync();
                return;
            }
        } catch (RuntimeException error) {
            toast(error.getMessage() == null ? T.s("待办没能完成") : error.getMessage());
            spring();
            return;
        }
        boolean repeated = next.pending();
        if (repeated) {
            TodoReminder.schedule(this, next);
        } else {
            TodoReminder.cancel(this, e.todo.id);
        }
        busy = true;
        dropPre();
        buzz(24);
        if (repeated) {
            String when = new java.text.SimpleDateFormat(T.s("M月d日 HH:mm"), T.locale())
                    .format(new java.util.Date(next.remindAt));
            toast(T.f("已完成本次，下次 %s 继续", when));
        } else {
            toast(T.s("待办已完成"));
        }
        final View completed = card;
        Runnable after = () -> {
            busy = false;
            selected = -1;
            refreshAsync();
            enterFromUp();
        };
        if (completed != null) {
            dismissCardUp(completed, after);
        } else {
            after.run();
        }
    }

    /** 下滑只调整提醒时间，取消输入不写入。 */
    private void deferTodo(final Entry e) {
        if(busy||e==null||e.todo==null||entryAt(selected)!=e){spring();return;}
        dropPre();spring();busy=true;
        final EditText minutes=new EditText(this);
        minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
        minutes.setSingleLine(true);
        minutes.setText(String.valueOf(getSharedPreferences("afs_todo",0).getInt("defer_minutes",30)));
        minutes.selectAll();minutes.setHint(T.s("分钟"));
        final long[] customAt={0};
        final TextView custom=look.sub(T.s("自定义时间"));
        custom.setGravity(Gravity.CENTER);custom.setPadding(0,dp(12),0,dp(12));
        custom.setTextColor(ACCENT);custom.setContentDescription(T.s("自定义时间"));
        LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24),dp(8),dp(24),0);content.addView(minutes);
        LinearLayout presets=new LinearLayout(this);
        for(int value:new int[]{15,30,60}){
            TextView choice=look.sub(value+T.s(" 分钟"));choice.setGravity(Gravity.CENTER);choice.setPadding(0,dp(16),0,dp(16));
            choice.setOnClickListener(v->{customAt[0]=0;minutes.setEnabled(true);minutes.setText(String.valueOf(value));custom.setText(T.s("自定义时间"));});
            presets.addView(choice,new LinearLayout.LayoutParams(0,-2,1));
        }
        content.addView(presets);
        content.addView(custom);
        custom.setOnClickListener(v->pickDeferTime(customAt,custom,minutes));
        final boolean[] accepted={false};
        AlertDialog dialog=ThemeStore.dialog(this).setTitle(T.s("延时提醒"))
            .setView(content).setNegativeButton(T.s("取消"),null)
            .setPositiveButton(T.s("确定"),null).create();
        deferDialog=dialog;
        dialog.setOnDismissListener(d->{deferDialog=null;if(!accepted[0]){busy=false;spring();}});
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            long value;
            try{value=customAt[0]>0?0:Long.parseLong(minutes.getText().toString().trim());if(customAt[0]==0&&(value<1||value>525600))throw new NumberFormatException();}
            catch(NumberFormatException error){minutes.setError(T.s("请输入 1–525600 分钟"));return;}
            TodoStore.Todo next;
            if(customAt[0]>0&&customAt[0]<=System.currentTimeMillis()){toast(T.s("请选择未来的时间"));return;}
            try{next=customAt[0]>0?TodoStore.postponeUntil(this,e.todo.id,customAt[0],System.currentTimeMillis()):TodoStore.postpone(this,e.todo.id,value,System.currentTimeMillis());}
            catch(RuntimeException error){minutes.setError(error.getMessage());return;}
            if(next==null){minutes.setError(T.s("待办未保存，请重试"));return;}
            accepted[0]=true;dialog.dismiss();
            if(customAt[0]==0)getSharedPreferences("afs_todo",0).edit().putInt("defer_minutes",(int)value).apply();
            TodoReminder.cancel(this,next.id);TodoReminder.schedule(this,next);
            buzz(10);toast(T.s("已延时提醒"));
            Runnable after=()->{busy=false;selected=-1;refreshAsync();enterFromVertical(1);};
            if(card!=null)dismissCardVertical(card,1,after);else after.run();
        }));
        dialog.show();
    }

    private void pickDeferTime(long[] selected,TextView label,EditText minutes){
        final java.util.Calendar date=java.util.Calendar.getInstance();
        date.setTimeInMillis(selected[0]>0?selected[0]:System.currentTimeMillis()+30*60000L);
        android.app.DatePickerDialog picker=new android.app.DatePickerDialog(this,(view,year,month,day)->{
            date.set(year,month,day);
            android.app.TimePickerDialog time=new android.app.TimePickerDialog(this,(clock,hour,minute)->{
                date.set(java.util.Calendar.HOUR_OF_DAY,hour);date.set(java.util.Calendar.MINUTE,minute);
                date.set(java.util.Calendar.SECOND,0);date.set(java.util.Calendar.MILLISECOND,0);
                if(date.getTimeInMillis()<=System.currentTimeMillis()){toast(T.s("请选择未来的时间"));return;}
                selected[0]=date.getTimeInMillis();minutes.setEnabled(false);
                label.setText(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",java.util.Locale.getDefault()).format(date.getTime()));
            },date.get(java.util.Calendar.HOUR_OF_DAY),date.get(java.util.Calendar.MINUTE),true);
            deferTimePicker=time;time.show();
        },date.get(java.util.Calendar.YEAR),date.get(java.util.Calendar.MONTH),date.get(java.util.Calendar.DAY_OF_MONTH));
        picker.getDatePicker().setMinDate(System.currentTimeMillis());
        deferTimePicker=picker;picker.show();
    }

    /* ==================== 禁忌卡：认领 / 没做 ==================== */

    /** 上滑「做了」：冻结延长 + 记流水 + 碎掉黑卡，换下一张。 */
    private void claimTabooFromCard(final Entry e) {
        if (busy || e == null || e.type != Entry.TABOO || entryAt(selected) != e || tabooClaimedToday(e.taboo)) {
            dropPre();
            spring();
            return;
        }
        busy = true;
        final View c = card;
        final View in = pre;
        pre = null;
        preIndex = -1;

        performTabooClaim(e.taboo);

        Runnable after = new Runnable() {
            public void run() {
                busy = false;
                if (in != null) {
                    stage.removeView(in);
                }
                int nx = nextPendingCardFrom(selected);
                selected = nx >= 0 ? nx : firstPendingCard();
                render(false);
                enterFromUp();
            }
        };
        if (c != null) {
            dismissCardUp(c, after);
        } else {
            after.run();
        }
    }

    /**
     * 下滑「没做」：当天放行（不延长冻结），这张卡不再拦着往下推；明天照常出现。
     * 卡是往下滑出去的 —— 和「做了」（往上碎掉）方向相反，一眼能分清。
     */
    private void declineTabooFromCard(final Entry e) {
        if (busy || e == null) {
            spring();
            return;
        }
        busy = true;
        StudyGate.declineTaboo(this, e.taboo, System.currentTimeMillis());
        buzz(6);
        toast(T.s("「") + e.taboo + T.s("」今天没做"));

        final View c = card;
        final View in = pre;
        pre = null;
        preIndex = -1;
        if (in != null) {
            stage.removeView(in);
        }
        Runnable after = new Runnable() {
            public void run() {
                busy = false;
                int nx = nextPendingCardFrom(selected);
                selected = nx >= 0 ? nx : firstPendingCard();
                render(false);
                enterFromVertical(1);
            }
        };
        if (c == null) {
            after.run();
            return;
        }
        dismissCardVertical(c,1,after);
    }

    /** 真正落一笔认领：按当前开关执行惩罚 + 流水 + 立刻让守卫重算。 */
    private void performTabooClaim(String name) {
        performTabooClaim(name, name, false);
    }

    /**
     * @param logName  写进禁忌流水的名字（目标下滑带前缀，避免和真实禁忌项混淆）
     * @param shown    提示里展示的名字
     * @param goalDown true = 目标卡下滑，提示用「下滑」而不是「认领」
     */
    private void performTabooClaim(String logName, String shown, boolean goalDown) {
        long now = System.currentTimeMillis();
        TabooPenalty.Result result = TabooPenalty.apply(this, now);
        StudyGate.recordTabooClaim(this, logName, now);
        buzz(24);
        toast((goalDown ? T.f("下滑「%s」· %s", shown, result.freezeText())
                : T.f("认领「%s」· %s", shown, result.freezeText())) + result.quotaText());
        android.util.Log.i(Guard.TAG, "taboo claim: " + logName + " freeze=" + result.freeze
                + " quota=" + result.quota + " +" + result.minutes + "min, quota cells="
                + result.quotaCells + " → until=" + result.until);
        syncGuard();
    }

    /**
     * 目标卡下滑：走和禁忌卡认领完全相同的惩罚入口（同一分钟数、同一冻结/限额开关），
     * 但**不写打卡记录** —— 这张目标今天只算"已处理"，进度和 pendingToday 都不动。
     */
    private void claimGoalDownTaboo(final Entry e) {
        if (busy || e == null || e.type != Entry.GOAL || e.goal == null
                || entryAt(selected) != e || !e.goal.downTaboo || e.goal.hit()
                || StudyStore.downHandledToday(this, e.goal.id)) {
            dropPre();
            spring();
            return;
        }
        busy = true;
        final Goal goal = e.goal;
        StudyStore.markDownHandled(this, goal.id, System.currentTimeMillis());
        performTabooClaim(T.s("目标下滑：") + goal.name, goal.name, true);

        final View c = card;
        final View in = pre;
        pre = null;
        preIndex = -1;
        if (in != null) {
            stage.removeView(in);
        }
        Runnable after = new Runnable() {
            public void run() {
                busy = false;
                int nx = nextPendingCardFrom(selected);
                selected = nx >= 0 ? nx : firstPendingCard();
                render(false);
                enterFromVertical(1);
            }
        };
        if (c == null) {
            after.run();
            return;
        }
        dismissCardVertical(c, 1, after);
    }

    /** 长按黑卡：一天犯两次忌（两顿辣）时再认一次，叠加。 */
    private void askClaimTabooAgain(final String name) {
        ThemeStore.dialog(this)
                .setTitle(T.s("再认一次"))
                .setMessage(T.f("「%s」今天再认一次？\n\n本次：%s（都会叠加）。", name, tabooPenaltySummary(this)))
                .setPositiveButton(T.s("认了"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        performTabooClaim(name);
                        render(false);
                    }
                })
                .setNegativeButton(T.s("算了"), null)
                .show();
    }

    /** 整张卡沿手势方向上移离场，下层卡片接位。 */
    private void verticalFeedback(float dy){
        if(!cardMotion()||card==null)return;
        float progress=Math.min(1f,Math.abs(dy)/(dy<0?upThreshold():downThreshold()));
        card.setScaleX(1f-.045f*progress);card.setScaleY(1f-.045f*progress);
        card.setAlpha(1f-.12f*progress);
        card.setRotationX((dy<0?-1:1)*4f*progress);
    }

    private void dismissCardUp(final View v,final Runnable end) {
        dismissCardVertical(v,-1,end);
    }
    private void dismissCardVertical(final View v,int direction,final Runnable end){
        stopHover();final long generation=++cardVisualGeneration;
        if(!cardMotion()){end.run();return;}
        v.animate().setListener(null).withEndAction(null).cancel();
        v.animate().translationY(direction*stageHeight()).alpha(.15f)
            .scaleX(.92f).scaleY(.92f).rotationX(direction*7f)
            .setInterpolator(Motion.IN).setDuration(MotionPolicy.duration(this,Motion.EXIT))
            .withEndAction(()->{if(generation==cardVisualGeneration&&card==v&&!isFinishing()&&!isDestroyed())end.run();}).start();
    }

    private AlertDialog deferDialog;
    private android.app.Dialog deferTimePicker;
    private AlertDialog dlg;                     // 字体颜色弹窗
    private android.app.Dialog tabooDialog;
    private View tabooPage;
    private boolean closingTaboo;
    private boolean reopeningTaboo;
    private Typeface customFont;                 // 用户选的 ttf/otf；null=系统默认
    private boolean customFontTried;             // 只试读一次，失败不反复读盘
    private static final String FONT_KEY = "font_family";
    private static final String[] FONT_IDS = {
            "default", "asset_xiaowei", "asset_mashan"
    };
    private static final String[] FONT_NAMES = {
            "系统黑体", "小薇宋体", "马善政楷体"
    };
    private final java.util.Map<String, Typeface> bundledFonts = new java.util.HashMap<>();

    private static File fontFile(Context c) {
        return new File(c.getExternalFilesDir(null), "custom_font.ttf");
    }

    /** 打卡页自己的小偏好（模糊档等），不跟打卡数据混。 */
    private android.content.SharedPreferences ui() {
        return getSharedPreferences("afs_ui", 0);
    }

    private String fontChoice() {
        String saved = ui().getString(FONT_KEY, "");
        if ("serif".equals(saved) || "monospace".equals(saved)) return "asset_xiaowei";
        if ("casual".equals(saved)) return "asset_mashan";
        if ("sans-serif-medium".equals(saved)) return "default";
        if ("custom".equals(saved) && !fontFile(this).exists()) return "default";
        return saved.isEmpty() && fontFile(this).exists() ? "custom"
                : saved.isEmpty() ? "default" : saved;
    }

    /** 打卡页字体：系统内置字体与导入字体共用一处设置。 */
    private Typeface uiFont() {
        return fontTypeface(fontChoice());
    }

    private Typeface fontTypeface(String choice) {
        if ("custom".equals(choice)) return importedFont();
        if ("asset_xiaowei".equals(choice) || "asset_mashan".equals(choice)) {
            Typeface loaded = bundledFonts.get(choice);
            if (loaded == null) {
                try {
                    loaded = Typeface.createFromAsset(getAssets(), "fonts/"
                            + ("asset_xiaowei".equals(choice) ? "xiaowei.ttf" : "mashanzheng.ttf"));
                } catch (RuntimeException missing) {
                    // 字体包缺失/路径坏掉时宁可回默认字体，也不能把整个打卡页崩掉
                    loaded = Typeface.DEFAULT;
                }
                bundledFonts.put(choice, loaded);
            }
            return loaded;
        }
        return Typeface.DEFAULT;
    }

    private Typeface importedFont() {
        if (customFont == null && !customFontTried) {
            customFontTried = true;
            File f = fontFile(this);
            if (f.exists()) {
                try {
                    customFont = Typeface.createFromFile(f);
                } catch (Throwable t) {
                    customFont = null;   // 字体文件坏了就回落默认
                }
            }
        }
        return customFont != null ? customFont : Typeface.DEFAULT;
    }

    private void fontMenu() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(18), dp(6), dp(18), dp(12));
        scroll.addView(rows);
        final AlertDialog dialog = ThemeStore.dialog(this)
                .setTitle(T.s("打卡字体"))
                .setView(scroll)
                .setNegativeButton(T.s("取消"), null)
                .create();
        String current = fontChoice();
        for (int i = 0; i < FONT_IDS.length; i++) {
            final String id = FONT_IDS[i];
            fontMenuRow(rows, FONT_NAMES[i], id, id.equals(current), dialog);
        }
        if (fontFile(this).exists()) {
            fontMenuRow(rows, T.s("已导入的字体"), "custom", "custom".equals(current), dialog);
        }
        TextView importFile = new TextView(this);
        importFile.setText(T.s("＋  从文件导入 ttf / otf"));
        importFile.setTextSize(15);
        importFile.setTextColor(DLG_LINK);
        importFile.setPadding(dp(12), dp(18), dp(12), dp(18));
        rows.addView(importFile);
        importFile.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dialog.dismiss();
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.addCategory(Intent.CATEGORY_OPENABLE);
                pick.setType("*/*");
                try {
                    startActivityForResult(Intent.createChooser(pick, T.s("选字体文件（ttf/otf）")), RC_FONT);
                } catch (Throwable t) {
                    toast(T.s("没有能选文件的程序"));
                }
            }
        });
        dialog.show();
    }

    private void fontMenuRow(LinearLayout rows, String name, final String id,
                             boolean selected, final AlertDialog dialog) {
        TextView row = new TextView(this);
        row.setText((selected ? "✓  " : "    ") + name + T.s("\n    目标打卡 123 · 今天继续"));
        row.setTextSize(16);
        row.setTextColor(DLG_TEXT);
        row.setLineSpacing(dp(5), 1f);
        row.setPadding(dp(12), dp(12), dp(12), dp(12));
        row.setTypeface(fontTypeface(id)); ThemeStore.excludeFont(row);
        rows.addView(row);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                ui().edit().putString(FONT_KEY, id).apply();
                dialog.dismiss();
                render();
                reopenManage();
            }
        });
    }

    /** 粗体变体：自定义字体也能加粗（系统合成粗体）。 */
    private Typeface bold() {
        return "default".equals(fontChoice()) ? Typeface.DEFAULT_BOLD : uiFont();
    }

    /** 把选中的字体文件拷进 app 目录（ttf/otf 通吃）。 */
    private void saveFontFile(Uri uri) {
        InputStream in = null;
        FileOutputStream out = null;
        try {
            File f = fontFile(this);
            f.getParentFile().mkdirs();
            in = getContentResolver().openInputStream(uri);
            out = new FileOutputStream(f);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
            customFont = null;
            customFontTried = false;
            ui().edit().putString(FONT_KEY, "custom").apply();
            toast(T.s("打卡字体已更新"));
        } catch (Throwable t) {
            toast(T.s("字体没存上: ") + t.getClass().getSimpleName());
        } finally {
            closeQuietly(in);
            closeQuietly(out);
        }
    }

    /** 保存自定义字体颜色并整页重刷（0 = 恢复默认主题色）。 */
    private void saveFontColor(int c) {
        ui().edit().putInt("font_color", c).apply();
        pickColors();
        render();
    }

    /** 打卡字体颜色选择：色板直选 + 十六进制输入 + 恢复默认。 */
    private void fontColorMenu() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(22);
        box.setPadding(pad, dp(10), pad, 0);

        TextView hint = new TextView(this);
        hint.setText(T.s("点色块直接生效；或输入十六进制色值后点「用输入的颜色」。✓/数量等状态色不跟随。"));
        hint.setTextColor(DLG_TEXT2);
        hint.setTextSize(12);
        box.addView(hint);

        // 色板：两行，白/黑/粉/蓝/绿 + 黄/紫/橙/青
        final int[][] rows = {{
                0xFFFFFFFF, 0xFF1B1B1F, 0xFFFF6699, 0xFF00AEEC, 0xFF6BCB77
        }, {
                0xFFFFC94D, 0xFF9D8CFF, 0xFFFF8A65, 0xFF80DEEA
        }};
        for (int[] cols : rows) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER);
            for (final int c : cols) {
                View sw = new View(this);
                GradientDrawable gd = new GradientDrawable();
                gd.setShape(GradientDrawable.OVAL);
                gd.setColor(c);
                gd.setStroke(dp(1), 0x33000000);
                sw.setBackground(gd);
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(dp(36), dp(36));
                lp.setMargins(dp(8), dp(14), dp(8), 0);
                sw.setLayoutParams(lp);
                sw.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        saveFontColor(c);
                        dlg.dismiss();
                    }
                });
                row.addView(sw);
            }
            box.addView(row);
        }

        final EditText et = new EditText(this);
        et.setHint(T.s("#RRGGBB，如 FFD700"));
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setTextSize(14);
        et.setSingleLine(true);
        box.addView(et);

        sv.addView(box);
        dlg = ThemeStore.dialog(this)
                .setTitle(T.s("打卡字体颜色"))
                .setView(sv)
                .setPositiveButton(T.s("用输入的颜色"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        try {
                            saveFontColor(Color.parseColor(et.getText().toString().trim()));
                            toast(T.s("字体颜色已更新"));
                        } catch (Throwable t) {
                            toast(T.s("色值不对，形如 #FFD700"));
                        }
                    }
                })
                .setNeutralButton(T.s("恢复默认"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        saveFontColor(0);
                        toast(T.s("已恢复默认颜色"));
                    }
                })
                .setNegativeButton(T.s("取消"), null)
                .show();
    }

    private void enterFromUp() {enterFromVertical(-1);}

    private void enterFromVertical(int exitDirection) {
        if (card == null) {
            return;
        }
        if (!cardMotion()) return;
        card.setTranslationY(-exitDirection*dp(96));
        card.setRotationX(-exitDirection*4f);
        card.setScaleX(.94f); card.setScaleY(.94f);
        card.setAlpha(.65f);
        card.animate().translationY(0).alpha(1f).scaleX(1f).scaleY(1f).rotationX(0)
                .setInterpolator(Motion.OUT)
                .setDuration(MotionPolicy.duration(CheckinActivity.this,Motion.ENTER)).start();
    }

    /**
     * 记账：直接落本机 study.json（手机就是学习台）。
     *
     * 落盘会顺带把 Hub 的 study_dirty 打上，下一拍 kick 就把整份台账推上云；
     * 闸门由 StudyStore 的 invalidate 立刻重算，不用等网络往返。
     */
    private void record(Goal g,double amount,Runnable onSaved) {
        if(confirmingReceipt){if(cardResumed){toast(T.s("正在确认上一笔保存结果"));spring();}return;}
        StudyStore.Rec accepted=unverifiedRec;
        if(accepted!=null&&(!g.id.equals(accepted.goalId)||Double.compare(amount,accepted.amount)!=0)){
            if(cardResumed){toast(T.s("上一笔结果尚未确认，请稍后重试"));spring();}reconcileReceipt();return;
        }
        if(accepted==null){
            try{accepted=StudyStore.check(this,g.id,amount,StudyStore.today(this));unverifiedRec=accepted;}
            catch(RuntimeException error){if(cardResumed){toast(T.s("打卡未保存：")+error.getMessage());spring();}return;}
        }
        final StudyStore.Rec receipt=accepted;final View owner=card;final long generation=cardVisualGeneration;
        confirmingReceipt=true;busy=true;
        new Thread(()->{
            Boolean saved=null;try{saved=confirmedRecord(receipt);}catch(Exception unknown){}
            final Boolean result=saved;
            runOnUiThread(()->{
                confirmingReceipt=false;
                boolean ownsVisual=owner==card&&generation==cardVisualGeneration;
                if(ownsVisual)busy=false;
                if(unverifiedRec!=receipt)return;
                if(result==null){if(cardResumed&&ownsVisual){toast(T.s("暂无法确认保存结果，本次记录编号已保留；请稍后再次确认原卡片"));spring();}return;}
                unverifiedRec=null;
                if(!result){if(cardResumed&&ownsVisual){toast(T.s("打卡未保存，当前卡片保留，请检查存储后重试"));spring();}return;}
                syncGuard();
                if(!StudyStore.today(this).equals(receipt.date)){if(cardResumed&&ownsVisual){toast(T.s("上一笔已确认，日期已变化；请刷新后再记录今天的完成量"));spring();}return;}
                if(isFinishing()||isDestroyed())return;
                completeRecord(g,amount);
                if(cardResumed&&ownsVisual){busy=true;onSaved.run();}
            });
        },"afs-checkin-confirm").start();
    }
    /** Reconcile a restored receipt without blocking Activity resume or creating another record. */
    private void reconcileReceipt(){
        if(unverifiedRec==null||confirmingReceipt)return;
        final StudyStore.Rec receipt=unverifiedRec;final View owner=card;final long generation=cardVisualGeneration;confirmingReceipt=true;
        new Thread(()->{
            boolean readable=false;try{if(confirmedRecord(receipt))syncGuard();readable=true;}catch(Exception unknown){}
            final boolean resolved=readable;
            runOnUiThread(()->{confirmingReceipt=false;if(resolved&&unverifiedRec==receipt){unverifiedRec=null;if(cardResumed&&owner==card&&generation==cardVisualGeneration&&!busy&&!isFinishing()&&!isDestroyed())refreshAsync();}});
        },"afs-checkin-reconcile").start();
    }
    private void completeRecord(Goal g,double amount){
        g.localHit = true;
        if(cardResumed)buzz(24);
        if(cardResumed)toast(T.s("已打卡 ") + g.name + "  +" + fmt(amount) + " " + g.unit);
        android.util.Log.i(Guard.TAG, "checkin: " + g.name + " +" + fmt(amount)
                + " " + g.unit + " → pending=" + (pending() - 1));
        if (pending() == 0) {
            // 目标全部完成：先清缓存再重算守卫，学习联动放行（是否解锁仍看应用自己的时段）
            StudyGate.invalidate(this);
            if(cardResumed)toast(CheckinPenalty.armed(this)
                    ? T.s("今日目标已完成 · 20:00 那笔罚时还要等满")
                    : T.s("今日目标已完成，学习联动已解冻"));
        }
        if (cardResumed) AchievementCenter.announce(this);
    }

    /** Strict readback only: never invokes StudyStore.load's bad-file recovery. */
    private static String receiptString(android.util.JsonReader reader) throws java.io.IOException {
        android.util.JsonToken token=reader.peek();
        if(token==android.util.JsonToken.STRING||token==android.util.JsonToken.NUMBER)return reader.nextString();
        reader.skipValue();return "";
    }
    private boolean confirmedRecord(StudyStore.Rec accepted) throws Exception {
        java.io.File file=new java.io.File(getFilesDir(),"study.json");
        if(!file.exists())return false;
        boolean found=false;
        try(android.util.JsonReader reader=new android.util.JsonReader(new java.io.InputStreamReader(new java.io.FileInputStream(file),"UTF-8"))){
            reader.beginObject();
            while(reader.hasNext()){
                if(!"recs".equals(reader.nextName())){reader.skipValue();continue;}
                reader.beginArray();
                while(reader.hasNext()){
                    if(reader.peek()!=android.util.JsonToken.BEGIN_OBJECT){reader.skipValue();continue;}
                    String id="",goal="",date="";double amount=Double.NaN;
                    reader.beginObject();
                    while(reader.hasNext()){
                        String key=reader.nextName();
                        if("id".equals(key))id=receiptString(reader);
                        else if("goalId".equals(key))goal=receiptString(reader);
                        else if("date".equals(key))date=receiptString(reader);
                        else if("amount".equals(key)){String value=receiptString(reader);try{amount=Double.parseDouble(value);}catch(NumberFormatException invalid){amount=Double.NaN;}}
                        else reader.skipValue();
                    }
                    reader.endObject();
                    if(accepted.id.equals(id)&&accepted.goalId.equals(goal)&&accepted.date.equals(date)&&Double.compare(accepted.amount,amount)==0)found=true;
                }
                reader.endArray();
            }
            reader.endObject();
            if(reader.peek()!=android.util.JsonToken.END_DOCUMENT)throw new java.io.IOException(T.s("记录格式无效，无法确认"));
        }
        return found;
    }
    private void syncGuard() {
        final android.content.Context app=getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                try {
                    Guard.apply(app);
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    private void askAmount(final Goal g) {
        final EditText ed = new EditText(this);
        ed.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        ed.setText(fmt(defaultAmount(g)));
        ed.setSelectAllOnFocus(true);
        ed.setPadding(dp(20), dp(12), dp(20), dp(12));
        ThemeStore.dialog(this)
                .setTitle(g.name + T.s(" 记多少 ") + g.unit + T.s("？"))
                .setView(ed)
                .setPositiveButton(T.s("打卡"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        double v;
                        try {
                            v = Double.parseDouble(ed.getText().toString().trim());
                        } catch (Throwable t) {
                            toast(T.s("数量填个数字"));
                            return;
                        }
                        if (!(v > 0)) {
                            toast(T.s("数量要大于 0"));
                            return;
                        }
                        if (g.hit()) {
                            toast(T.s("「") + g.name + T.s("」今天已经打过了"));
                            return;
                        }
                        final double quantity=v;
                        record(g,quantity,()->{int next=nextPendingCardFrom(selected);if(next>=0)selected=next;render();enterFromUp();});
                    }
                })
                .setNeutralButton(T.s("存为默认并打卡"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        double v;
                        try {
                            v = Double.parseDouble(ed.getText().toString().trim());
                        } catch (Throwable t) {
                            toast(T.s("数量填个数字"));
                            return;
                        }
                        if (!(v > 0)) {
                            toast(T.s("数量要大于 0"));
                            return;
                        }
                        if (g.hit()) {
                            toast(T.s("「") + g.name + T.s("」今天已经打过了"));
                            return;
                        }
                        saveAmountOverride(g.id, v);
                        final double quantity=v;
                        record(g,quantity,()->{int next=nextPendingCardFrom(selected);if(next>=0)selected=next;render();enterFromUp();});
                    }
                })
                .setNegativeButton(T.s("取消"), null)
                .show();
    }

    /* ==================== 本机数据 ==================== */

    /**
     * 读一遍本机目标。
     *
     * 手机自带目标，本机就是学习台：没有"拉远端"这回事。
     * 老的 CheckinStore + CheckinSync（拉 study-gate.json、打完卡排队等 PC 记账）
     * 已经整体删掉了 —— 数据源只有 {@link StudyStore}，上传走 {@link Hub} 的台账。
     */
    private void loadLocal() {
        goals.clear();
        goals.addAll(StudyStore.uiGoals(this));
        // 卡组 = 禁忌黑卡（队首）+ 目标白卡
        rebuildCards();
        selected = firstPendingCard();
    }

    private int indexOf(String id) {
        for (int i = 0; i < goals.size(); i++) {
            if (goals.get(i).id.equals(id)) {
                return i;
            }
        }
        return -1;
    }

    /** 重新读本机文件（打完卡、改目标、跨天回来都走它）。 */
    private void refreshAsync() {
        String keepId = current() == null ? "" : current().id;
        goals.clear();
        goals.addAll(StudyStore.uiGoals(this));
        activeDayKey = StudyStore.today(this);
        rebuildCards();
        try {
            todoDueSignature = TodoStore.dueSignature(TodoStore.all(this), System.currentTimeMillis());
        } catch (RuntimeException ignored) {
            todoDueSignature = "";
        }
        int idx = queueIndexOfGoal(keepId);
        selected = idx >= 0 ? idx : firstPendingCard();
        render(false, false);
    }

    /** 状态行：还剩几个待打卡 + 禁忌卡待确认。 */
    private String statusLine() {
        int gp = pending();
        if (memoryProgress != null && memoryProgress.selected && !memoryProgress.complete()) gp++;
        if (quizProgress != null && quizProgress.selected && !quizProgress.complete()) gp++;
        gp+=CardStore.summariesPending(this,System.currentTimeMillis()).size();
        // 热爱卡不计入待办：不必每天领，完成页里可选添加。
        int tp = 0;
        for (String s : tabooItems(this)) {
            if (!tabooClaimedToday(s) && !tabooDeclinedToday(s)) {
                tp++;
            }
        }
        int dp = 0;
        try {
            dp = TodoStore.due(TodoStore.all(this), System.currentTimeMillis()).size();
        } catch (RuntimeException ignored) {
        }
        if (gp + tp + dp == 0) {
            return T.s("今天的卡都处理完了");
        }
        StringBuilder line = new StringBuilder();
        if (gp > 0) {
            line.append(T.s("还有 ")).append(gp).append(T.s(" 个待打卡"));
        }
        if (tp > 0) {
            if (line.length() > 0) line.append(" · ");
            line.append(T.s("禁忌 ")).append(tp).append(T.s(" 张"));
        }
        if (dp > 0) {
            if (line.length() > 0) line.append(" · ");
            line.append(T.s("待办 ")).append(dp).append(T.s(" 张"));
        }
        return line.toString();
    }

    /* ==================== 杂项 ==================== */

    private void askToken() { SyncSettings.show(this); }

    /* ==================== 目标管理（手机自己就是学习台时才有） ==================== */

    // 对话框是系统样式（白底），不跟随页面的深色主题 ——
    // 文字用页面变量的话，深色模式下近白的字打在白底上直接隐形。这里固定用深色。
    private static final int DLG_TEXT = 0xFF18191C;
    private static final int DLG_TEXT2 = 0xFF61666D;
    private static final int DLG_LINE = 0xFFE3E5E7;
    /**
     * 「点一下能改」的项用这个蓝。
     * 之前这些项跟说明文字一样是深灰（#61666D），一眼看上去全是黑的，
     * 根本分不出哪句能点 —— 而真正的按钮（＋ 新目标）又用了浅蓝 ACCENT(#00AEEC)，
     * 那玩意儿在白底上只有 2.4:1 对比度，刺眼但不清。
     * #0A6FD8 在白底上是 4.9:1，既能点得明白，也看得清楚。
     */
    private int DLG_LINK = 0xFF0A6FD8;

    /** 管理入口：目标列表 + 新建。目标一多也只是在对话框里滚。 */
    /* ==================== 禁忌卡（黑卡） ==================== */

    private static android.content.SharedPreferences tabooSp(Context c) {
        return c.getSharedPreferences(StudyGate.TABOO_SP, Context.MODE_PRIVATE);
    }

    /** 禁忌项列表（SP 里存 JSONArray 字符串，保序）。
     *  实现已在 StudyGate —— 首页的"打卡"按钮要算同一份待办，口径不能有两套。 */
    private static List<String> tabooItems(Context c) {
        return StudyGate.tabooItems(c);
    }

    private static void saveTabooItems(Context c, List<String> items) {
        TabooStore.saveItems(c, items);
    }

    /** 每次认领延长多少分钟（默认 30）。 */
    private static int tabooPenaltyMin(Context c) {
        return TabooPenalty.minutes(c);
    }

    /** 认领禁忌卡时是否执行冻结延长；旧数据默认开启，保持原行为。 */
    private static boolean tabooFreezePenaltyEnabled(Context c) {
        return TabooPenalty.freezeEnabled(c);
    }

    /** 认领禁忌卡时是否扣减当天时间限额；旧数据默认开启，保持原行为。 */
    private static boolean tabooQuotaPenaltyEnabled(Context c) {
        return TabooPenalty.quotaEnabled(c);
    }

    /** 把两个开关的当前状态压成一句人话，用于卡面和确认框。 */
    private static String tabooPenaltySummary(Context c) {
        return TabooPenalty.summary(c);
    }

    private static String hmOf(long ms) {
        Calendar u = Calendar.getInstance();
        u.setTimeInMillis(ms);
        return String.format("%02d:%02d",
                u.get(Calendar.HOUR_OF_DAY), u.get(Calendar.MINUTE));
    }

    private static String hmsOf(long ms) {
        Calendar u = Calendar.getInstance();
        u.setTimeInMillis(ms);
        return String.format("%02d:%02d:%02d",
                u.get(Calendar.HOUR_OF_DAY), u.get(Calendar.MINUTE), u.get(Calendar.SECOND));
    }

    /** 禁忌卡管理页：逐张显示状态，认领和设置分开。 */
    private void tabooManage() {
        boolean animatePage = tabooDialog == null;
        if (tabooDialog != null) {
            reopeningTaboo = true;
            tabooDialog.dismiss();
            tabooDialog = null;
            reopeningTaboo = false;
        }
        ScrollView sc = new ScrollView(this);
        sc.setBackgroundColor(manageBg());
        sc.setFillViewport(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(24), dp(20), dp(32));

        TextView back = look.sub(T.s("‹  返回"));
        back.setTextColor(look.accent());
        back.setPadding(0, dp(6), 0, dp(4));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { closeTabooPage(); }   // 单独进来时这里直接回卡管理
        });
        box.addView(back);

        TextView title = look.sub(T.s("禁忌卡"));
        title.setTextSize(22);
        title.setTextColor(look.text());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER_VERTICAL);
        box.addView(title, new LinearLayout.LayoutParams(-1, dp(42)));
        TextView subtitle = look.sub(T.s("每天核对每张卡，记录做了还是没做"));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = dp(12);
        box.addView(subtitle, subLp);

        long until = StudyGate.tabooUntil(this);
        List<String> items = tabooItems(this);
        int pending = StudyGate.tabooPendingToday(this);
        boolean holding = StudyGate.tabooActive(this);
        LinearLayout overview = look.card();
        LinearLayout.LayoutParams overviewLp = new LinearLayout.LayoutParams(-1, -2);
        overviewLp.topMargin = dp(20);
        box.addView(overview, overviewLp);
        overview.addView(look.sub(T.s("今日禁忌")));
        TextView count = look.title(items.isEmpty() ? T.s("还没有禁忌卡")
                : pending == 0 ? T.s("今天已确认") : T.s("还有 ") + pending + T.s(" 张待确认"));
        count.setTextSize(22);
        count.setTextColor(pending == 0 ? look.green() : look.red());
        overview.addView(count);
        TextView summary = look.sub(holding
                ? T.s("延时冻结生效中 · 实际结束于 ") + hmsOf(until)
                : (until>System.currentTimeMillis()?T.s("已安排待接续罚时，各应用时间见冻结页"):T.s("当前没有禁忌卡带来的延长冻结")));
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(-1, -2);
        sumLp.topMargin = dp(6);
        overview.addView(summary, sumLp);

        LinearLayout section = look.section("■", Ui.RUST, T.s("禁忌卡列表"), null, null);
        LinearLayout.LayoutParams sectionLp = new LinearLayout.LayoutParams(-1, -2);
        sectionLp.topMargin = dp(24);
        sectionLp.bottomMargin = dp(10);
        box.addView(section, sectionLp);
        if (items.isEmpty()) {
            LinearLayout empty = look.card();
            empty.addView(look.sub(T.s("添加一张禁忌卡后，每天都可以单独确认它。")));
            box.addView(empty);
        }
        for (final String name : items) {
            boolean claimed = tabooClaimedToday(name);
            boolean declined = !claimed && tabooDeclinedToday(name);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(18), dp(17), dp(18), dp(17));
            card.setBackground(look.round(TABOO_CARD, 20f));
            card.setElevation(dp(5));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
            cardLp.bottomMargin = dp(12);
            box.addView(card, cardLp);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView tag = new TextView(this);
            tag.setText(T.s("禁忌卡  /  每日确认"));
            tag.setTextSize(11);
            tag.setTextColor(TABOO_TEXT2);
            top.addView(tag, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView remove = new TextView(this);
            remove.setText(T.s("删除"));
            remove.setTextSize(12);
            remove.setTextColor(TABOO_TEXT2);
            remove.setPadding(dp(10), dp(6), 0, dp(6));
            remove.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { confirmRemoveTaboo(name); }
            });
            top.addView(remove);
            card.addView(top);

            TextView nameText = new TextView(this);
            nameText.setText(name);
            nameText.setTextSize(22);
            nameText.setTypeface(Typeface.DEFAULT_BOLD);
            nameText.setTextColor(TABOO_TEXT);
            LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(-1, -2);
            nameLp.topMargin = dp(10);
            card.addView(nameText, nameLp);
            TextView state = new TextView(this);
            state.setText(claimed ? T.s("今天已认领 · 按认领时开关执行") : declined ? T.s("今天没做 · 无额外冻结") : T.s("今天还未确认"));
            state.setTextColor(claimed ? RED_D : declined ? GREEN_D : TABOO_TEXT2);
            state.setTextSize(13);
            LinearLayout.LayoutParams stateLp = new LinearLayout.LayoutParams(-1, -2);
            stateLp.topMargin = dp(5);
            card.addView(state, stateLp);

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-1, dp(42));
            actionsLp.topMargin = dp(17);
            card.addView(actions, actionsLp);
            TextView claim = manageButton(claimed ? T.s("再次认领") : T.s("认领"), 0xFF34363D, TABOO_TEXT);
            claim.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { claimTaboo(name); }
            });
            actions.addView(claim, new LinearLayout.LayoutParams(0, -1, 1f));
            if (!claimed && !declined) {
                TextView no = manageButton(T.s("今天没做"), 0xFF23262D, TABOO_TEXT);
                LinearLayout.LayoutParams noLp = new LinearLayout.LayoutParams(0, -1, 1f);
                noLp.leftMargin = dp(8);
                actions.addView(no, noLp);
                no.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        StudyGate.declineTaboo(CheckinActivity.this, name, System.currentTimeMillis());
                        tabooManage();
                        render(false);
                    }
                });
            }
        }

        TextView add = manageButton(T.s("＋  添加禁忌卡"), look.accent(), look.onAccent());
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-1, dp(48));
        addLp.topMargin = dp(4);
        box.addView(add, addLp);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                askAddTaboo();
            }
        });

        LinearLayout rules = look.section("⚙", Ui.PURPLE, T.s("冻结规则"), null, null);
        LinearLayout.LayoutParams rulesLp = new LinearLayout.LayoutParams(-1, -2);
        rulesLp.topMargin = dp(26);
        rulesLp.bottomMargin = dp(10);
        box.addView(rules, rulesLp);
        final boolean penaltyEditable = DailyQuotaStore.editable(this);
        manageOption(box, T.s("认领惩罚时长"), T.f("%d 分钟 · 冻结与限额共用", tabooPenaltyMin(this)),
                new View.OnClickListener() {
                    public void onClick(View v) { askTabooPenalty(); }
                });
        LinearLayout manual = look.card(14f, 13f);
        LinearLayout.LayoutParams manualLp = new LinearLayout.LayoutParams(-1, -2);
        manualLp.bottomMargin = dp(8);
        box.addView(manual, manualLp);
        TextView caption = look.sub(T.s("认领时生效"));
        caption.setTextSize(15);
        caption.setTextColor(look.text());
        caption.setTypeface(Typeface.DEFAULT_BOLD);
        manual.addView(caption);
        manual.addView(look.sub(penaltyEditable
                ? T.s("开关只决定之后认领时是否执行，不会立即改动当前时长。")
                : T.f("现在只能查看。开关和时长只在调整时段 %s 内修改。", TimeWindow.label(this))));
        final TextView preview = look.sub(T.f("下次认领：%s", tabooPenaltySummary(this)));
        preview.setTextSize(13);
        preview.setPadding(0, dp(8), 0, 0);
        manual.addView(preview);
        addTabooPenaltySwitch(manual, T.s("延长冻结时段"), T.f("%d 分钟", tabooPenaltyMin(this)),
                "taboo_switch_freeze", tabooFreezePenaltyEnabled(this), "penalty_freeze", penaltyEditable, preview);
        addTabooPenaltySwitch(manual, T.s("减少时间限额"), T.f("%d 分钟", tabooPenaltyMin(this)),
                "taboo_switch_quota", tabooQuotaPenaltyEnabled(this), "penalty_quota", penaltyEditable, preview);

        // 定时专注番茄钟也收进「认领时生效」：番茄钟的排期和认领设置放在同一块，不再单列一页。
        View scheduleDivider = new View(this);
        scheduleDivider.setBackgroundColor(look.line());
        LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(-1, dp(1));
        dividerLp.topMargin = dp(14);
        manual.addView(scheduleDivider, dividerLp);
        LinearLayout scheduleRow = new LinearLayout(this);
        scheduleRow.setOrientation(LinearLayout.HORIZONTAL);
        scheduleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams scheduleLp = new LinearLayout.LayoutParams(-1, -2);
        scheduleLp.topMargin = dp(12);
        manual.addView(scheduleRow, scheduleLp);
        LinearLayout scheduleWords = new LinearLayout(this);
        scheduleWords.setOrientation(LinearLayout.VERTICAL);
        TextView scheduleTitle = new TextView(this);
        scheduleTitle.setText(T.s("定时专注番茄钟"));
        scheduleTitle.setTextSize(14);
        scheduleTitle.setTextColor(look.text());
        scheduleWords.addView(scheduleTitle);
        TextView scheduleDetail = new TextView(this);
        scheduleDetail.setText(FocusSchedule.enabled(this)
                ? FocusSchedule.summary(this) + T.s(" · 到点自动开始专注")
                : T.s("未开启 · 到点自动打开番茄钟并开始专注"));
        scheduleDetail.setTextSize(12);
        scheduleDetail.setTextColor(look.text3());
        scheduleDetail.setPadding(0, dp(3), 0, 0);
        scheduleWords.addView(scheduleDetail);
        scheduleRow.addView(scheduleWords, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView scheduleArrow = new TextView(this);
        scheduleArrow.setText("›");
        scheduleArrow.setTextSize(23);
        scheduleArrow.setTextColor(look.accent());
        scheduleRow.addView(scheduleArrow);
        scheduleRow.setContentDescription(T.s("定时专注番茄钟") + " "
                + (FocusSchedule.enabled(this) ? FocusSchedule.summary(this) : T.s("未开启")));
        scheduleRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                FocusScheduleDialog.show(CheckinActivity.this, look, CheckinActivity.this::tabooManage);
            }
        });
        // 打卡那条规则只在旁边说明，不在这里改：它和打卡完成度绑定，改数字会让人以为能关掉
        LinearLayout checkinRule = look.card(14f, 13f);
        LinearLayout.LayoutParams checkinLp = new LinearLayout.LayoutParams(-1, -2);
        checkinLp.bottomMargin = dp(8);
        box.addView(checkinRule, checkinLp);
        TextView checkinText = look.sub(T.s("打卡没完成 · 20:00 判断点") + "\n" + CheckinPenalty.describe(this));
        checkinText.setTextSize(13);
        checkinText.setLineSpacing(dp(3), 1f);
        checkinRule.addView(checkinText);

        sc.addView(box);
        final android.app.Dialog shown = new android.app.Dialog(this,
                android.R.style.Theme_Material_Light_NoActionBar_Fullscreen) {
            @Override public void onBackPressed() { closeTabooPage(); }
        };
        shown.setContentView(sc);
        shown.show();
        ThemeStore.typography(sc);
        tabooDialog = shown;
        tabooPage = sc;
        closingTaboo = false;
        styleFullScreenDialog(shown);
        if (animatePage) {
            sc.setAlpha(0f);
            sc.animate().translationX(0f).alpha(1f).setDuration(MotionPolicy.duration(CheckinActivity.this,Motion.ENTER))
                    .setInterpolator(Motion.OUT).start();
        }
        shown.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface ignored) {
                if (tabooDialog != shown) return;
                tabooDialog = null;
                tabooPage = null;
                if ("taboo".equals(getIntent().getStringExtra(EXTRA_OPEN))
                        && !reopeningTaboo && !isFinishing()) finish();
            }
        });
    }

    private void closeTabooPage() {
        final android.app.Dialog shown = tabooDialog;
        if (shown == null || closingTaboo) return;
        closingTaboo = true;
        // 从卡管理单独进来的：直接关掉回卡管理，不播淡出。
        // 淡出那 180ms 里露出的就是底下的页面，用户会以为自己被扔到了打卡界面。
        if (tabooPage == null || "taboo".equals(getIntent().getStringExtra(EXTRA_OPEN))) {
            closingTaboo = false;
            shown.dismiss();
            return;
        }
        tabooPage.animate().alpha(0f).setDuration(MotionPolicy.duration(CheckinActivity.this,Motion.EXIT))
                .setInterpolator(Motion.IN)
                .withEndAction(new Runnable() {
                    public void run() { closingTaboo = false; shown.dismiss(); }
                }).start();
    }

    /** 认领禁忌卡：确认后冻结立刻延长一段惩罚时长。 */
    private void claimTaboo(final String name) {
        ThemeStore.dialog(this)
                .setTitle(T.s("认领禁忌卡"))
                .setMessage(T.f("「%s」认领一次？\n\n本次：%s（可叠加）。", name, tabooPenaltySummary(this)))
                .setPositiveButton(T.s("认了"), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        performTabooClaim(name);
                        tabooManage();   // 刷新弹窗状态行
                        render(false);   // 卡组里的那张黑卡也要变成"今天认了"
                    }
                })
                .setNegativeButton(T.s("算了"), null)
                .show();
    }

    private void askAddTaboo() {
        final EditText et = new EditText(this);
        et.setHint(T.s("禁忌名称，如：吃辣、吃甜"));
        et.setSingleLine(true);
        ThemeStore.dialog(this)
                .setTitle(T.s("添加禁忌卡"))
                .setView(et)
                .setPositiveButton(T.s("添加"), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        String name = et.getText().toString().trim();
                        if (name.isEmpty()) {
                            toast(T.s("名字不能为空"));
                            return;
                        }
                        List<String> items = tabooItems(CheckinActivity.this);
                        if (items.contains(name)) {
                            toast(T.s("已经有这张禁忌卡了"));
                            return;
                        }
                        items.add(name);
                        saveTabooItems(CheckinActivity.this, items);
                        tabooManage();
                        render(false);
                    }
                })
                .setNegativeButton(T.s("取消"), null)
                .show();
    }

    private void confirmRemoveTaboo(final String name) {
        ThemeStore.dialog(this)
                .setTitle(T.s("删除禁忌卡"))
                .setMessage(T.s("删掉「") + name + T.s("」？"))
                .setPositiveButton(T.s("删除"), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        List<String> items = tabooItems(CheckinActivity.this);
                        items.remove(name);
                        saveTabooItems(CheckinActivity.this, items);
                        tabooManage();
                        render(false);
                    }
                })
                .setNegativeButton(T.s("取消"), null)
                .show();
    }

    private void askTabooPenalty() {
        if (!DailyQuotaStore.editable(this)) {
            toast(T.f("认领惩罚设置只在调整时段 %s 内修改", TimeWindow.label(this)));
            return;
        }
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setHint(T.s("分钟数，如 30、60、120"));
        et.setText(String.valueOf(tabooPenaltyMin(this)));
        ThemeStore.dialog(this)
                .setTitle(T.s("每次认领延长冻结"))
                .setView(et)
                .setPositiveButton(T.s("保存"), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        try {
                            int min = Integer.parseInt(et.getText().toString().trim());
                            if (min <= 0 || min > 24 * 60) {
                                toast(T.s("填 1~1440 之间的分钟数"));
                                return;
                            }
                            TabooStore.saveMinutes(CheckinActivity.this, min);
                            tabooManage();
                            render(false);   // 卡面上的"延长 N 分钟"要跟着改
                        } catch (Throwable t) {
                            toast(T.s("没看懂，填个分钟数"));
                        }
                    }
                })
                .setNegativeButton(T.s("取消"), null)
                .show();
    }

    private void manage() {
        ScrollView sc = new ScrollView(this);
        sc.setBackgroundColor(manageBg());
        sc.setFillViewport(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(24), dp(20), dp(32));

        TextView brand = look.sub(T.s("学习目标"));
        brand.setTextSize(22);
        brand.setTextColor(look.text());
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        SwissTypography.role(brand,SwissTypography.Role.TITLE);
        brand.setMinimumHeight(dp(48));
        box.addView(brand, new LinearLayout.LayoutParams(-1, -2));

        TextView subtitle = look.sub(T.s("管理进度、默认完成量和打卡设置"));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = dp(12);
        box.addView(subtitle, subLp);

        int pendingGoals = StudyStore.pendingToday(this);
        LinearLayout overview = look.card();
        LinearLayout.LayoutParams overviewLp = new LinearLayout.LayoutParams(-1, -2);
        overviewLp.topMargin = dp(20);
        box.addView(overview, overviewLp);
        TextView overviewCaption = look.sub(T.s("今日进度"));
        overview.addView(overviewCaption);
        TextView overviewValue = look.title(pendingGoals == 0 ? T.s("今天已完成") : T.s("还有 ") + pendingGoals + T.s(" 个目标"));
        overviewValue.setTextSize(22);
        overviewValue.setTextColor(pendingGoals == 0 ? look.green() : look.accent());
        overview.addView(overviewValue);
        TextView overviewHint = look.sub(T.s("共 ") + goals.size() + T.s(" 个学习目标 · 点目标卡可修改"));
        LinearLayout.LayoutParams overviewHintLp = new LinearLayout.LayoutParams(-1, -2);
        overviewHintLp.topMargin = dp(6);
        overview.addView(overviewHint, overviewHintLp);

        // 打卡与冻结的关系就写在这一页，省得去冻结页猜「为什么今天多冻了半小时」
        TextView penaltyHint = look.sub(CheckinPenalty.describe(this));
        penaltyHint.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams penaltyLp = new LinearLayout.LayoutParams(-1, -2);
        penaltyLp.topMargin = dp(10);
        overview.addView(penaltyHint, penaltyLp);

        LinearLayout section = look.section("◎", Ui.TEAL, T.s("目标列表"), null, null);
        LinearLayout.LayoutParams sectionLp = new LinearLayout.LayoutParams(-1, -2);
        sectionLp.topMargin = dp(24);
        sectionLp.bottomMargin = dp(10);
        box.addView(section, sectionLp);

        if (goals.isEmpty()) {
            LinearLayout empty = look.card();
            TextView emptyText = look.sub(T.s("还没有学习目标。添加一个目标，开始记录每天的进度。"));
            emptyText.setLineSpacing(dp(4), 1f);
            empty.addView(emptyText);
            box.addView(empty);
        }

        for (final Goal g : goals) {
            StudyStore.G src = StudyStore.find(this, g.id);
            String due = src == null ? "" : src.due;
            LinearLayout goalCard = look.card();
            LinearLayout.LayoutParams goalLp = new LinearLayout.LayoutParams(-1, -2);
            goalLp.bottomMargin = dp(10);
            box.addView(goalCard, goalLp);
            LinearLayout goalHead = new LinearLayout(this);
            goalHead.setOrientation(LinearLayout.HORIZONTAL);
            goalHead.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = look.sub(g.name);
            name.setTextSize(17);
            name.setTextColor(look.text());
            name.setTypeface(Typeface.DEFAULT_BOLD);
            goalHead.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            if (g.paused) {
                TextView pausedTag = look.sub(T.s("已暂停"));
                pausedTag.setTextColor(look.accent());
                goalHead.addView(pausedTag);
            }
            TextView edit = look.sub(T.s("修改  ›"));
            edit.setTextColor(look.accent());
            goalHead.addView(edit);
            goalCard.addView(goalHead);
            TextView dueText = look.sub(due.isEmpty() ? T.s("不限期") : due + T.s(" 截止"));
            LinearLayout.LayoutParams dueLp = new LinearLayout.LayoutParams(-1, -2);
            dueLp.topMargin = dp(4);
            goalCard.addView(dueText, dueLp);
            TextView progress = look.sub(fmt(g.done) + " / " + fmt(g.total) + " " + g.unit);
            progress.setTextSize(14);
            progress.setTextColor(look.text());
            LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(-1, -2);
            progressLp.topMargin = dp(14);
            goalCard.addView(progress, progressLp);
            float ratio = (float) Math.max(0, Math.min(1,
                    g.total <= 0 ? 0 : g.done / g.total));
            LinearLayout track = new LinearLayout(this);
            track.setBackground(look.round(look.surface2(), 99f));
            View fill = new View(this);
            fill.setBackground(look.round(ratio >= 1f ? look.green() : look.accent(), 99f));
            track.addView(fill, new LinearLayout.LayoutParams(0, dp(7), Math.max(0.001f, ratio)));
            track.addView(new View(this), new LinearLayout.LayoutParams(
                    0, dp(7), Math.max(0.001f, 1f - ratio)));
            LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(-1, dp(7));
            trackLp.topMargin = dp(8);
            goalCard.addView(track, trackLp);
            TextView amount = look.sub(T.s("每次默认 +") + fmt(defaultAmount(g))
                    + (hasAmountOverride(g.id) ? T.s(" · 已自定义") : ""));
            LinearLayout.LayoutParams amountLp = new LinearLayout.LayoutParams(-1, -2);
            amountLp.topMargin = dp(10);
            goalCard.addView(amount, amountLp);
            TextView downSetting = look.sub(g.downTaboo
                    ? T.s("下滑：按禁忌卡认领执行")
                    : T.s("下滑：无动作"));
            downSetting.setTextColor(g.downTaboo ? look.accent() : look.text3());
            LinearLayout.LayoutParams downLp = new LinearLayout.LayoutParams(-1, -2);
            downLp.topMargin = dp(4);
            goalCard.addView(downSetting, downLp);
            goalCard.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    manageOne(g.id);
                }
            });
        }

        List<StudyStore.G> deleted = StudyStore.deletedGoals(this);
        if (!deleted.isEmpty()) {
            TextView deletedHint = look.sub(T.s("最近删除 · 可撤回目标和原有打卡记录"));
            LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-1, -2);
            hintLp.topMargin = dp(10);
            hintLp.bottomMargin = dp(8);
            box.addView(deletedHint, hintLp);
            for (final StudyStore.G removed : deleted) {
                TextView undo = manageButton(T.s("撤回删除「") + removed.name + T.s("」"), look.surface(), look.accent());
                LinearLayout.LayoutParams undoLp = new LinearLayout.LayoutParams(-1, dp(44));
                undoLp.bottomMargin = dp(7);
                box.addView(undo, undoLp);
                undo.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (StudyStore.restore(CheckinActivity.this, removed.id)) {
                            refreshAsync();
                            reopenManage();
                            toast(T.s("已恢复目标和打卡记录"));
                        }
                    }
                });
            }
        }

        TextView add = manageButton(T.s("＋  新目标"), look.accent(), look.onAccent());
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                askGoal(null);
            }
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-1, dp(48));
        addLp.topMargin = dp(4);
        box.addView(add, addLp);

        TextView tpl = manageButton(T.s("从模板新建  ›"), look.surface(), look.text());
        tpl.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showTemplates(true);
            }
        });
        LinearLayout.LayoutParams tplLp = new LinearLayout.LayoutParams(-1, dp(48));
        tplLp.topMargin = dp(8);
        box.addView(tpl, tplLp);

        LinearLayout optionsHead = look.section("⚙", Ui.PURPLE, T.s("更多设置"), null, null);
        LinearLayout.LayoutParams optionsHeadLp = new LinearLayout.LayoutParams(-1, -2);
        optionsHeadLp.topMargin = dp(26);
        optionsHeadLp.bottomMargin = dp(10);
        box.addView(optionsHead, optionsHeadLp);

        String chosenFont = fontChoice();
        String chosenName = T.s("已导入的字体");
        for (int i = 0; i < FONT_IDS.length; i++) {
            if (FONT_IDS[i].equals(chosenFont)) chosenName = FONT_NAMES[i];
        }
        manageOption(box, T.s("打卡字体"), chosenName + T.s(" · 点此选择或导入"), new View.OnClickListener() {
            public void onClick(View v) { fontMenu(); }
        });

        // 打卡字体颜色：色板直选 / 十六进制输入
        int fcNow = ui().getInt("font_color", 0);
        manageOption(box, T.s("字体颜色"), fcNow == 0 ? T.s("默认颜色")
                : String.format("#%06X", fcNow & 0xFFFFFF), new View.OnClickListener() {
            public void onClick(View v) {
                fontColorMenu();
            }
        });



        sc.addView(box);
        android.app.Dialog d = new android.app.Dialog(this,
                android.R.style.Theme_Material_Light_NoActionBar_Fullscreen);
        d.setContentView(sc);
        d.show();
        ThemeStore.typography(sc);
        manageDialog = d;
        styleFullScreenDialog(d);
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface ignored) {
                manageDialog = null;
                if (!reopeningManage) {
                    // 单独进来的（卡管理点「目标卡」）：直接回卡管理，不先重画一遍打卡页，
                    // 否则关掉弹窗的瞬间会闪一眼打卡界面。
                    boolean standalone = "manage".equals(getIntent().getStringExtra(EXTRA_OPEN));
                    loadLocal();
                    if (!standalone) render();
                    if (standalone && !isFinishing()) finish();
                }
            }
        });
    }

    /** 禁忌惩罚开关：只保存「之后认领是否执行」，不会立刻改冻结或限额。 */
    private void addTabooPenaltySwitch(LinearLayout parent, String title, String detail,
                                       String tag, boolean checked, final String prefKey,
                                       boolean editable, final TextView preview) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
        rowLp.topMargin = dp(10);
        parent.addView(row, rowLp);
        TextView labels = new TextView(this);
        labels.setText(title + "\n" + detail);
        labels.setTextColor(look.text());
        labels.setTextSize(14);
        labels.setLineSpacing(dp(3), 1f);
        labels.setAlpha(editable ? 1f : 0.55f);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        android.widget.Switch toggle = new android.widget.Switch(this);
        toggle.setTag(tag);
        toggle.setChecked(checked);
        toggle.setContentDescription(title);
        toggle.setEnabled(editable);
        toggle.setAlpha(editable ? 1f : 0.55f);
        toggle.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                TabooStore.saveSwitch(CheckinActivity.this, prefKey, isChecked);
                if (preview != null) {
                    preview.setText(T.f("下次认领：%s", tabooPenaltySummary(CheckinActivity.this)));
                }
                render(false);
            }
        });
        row.addView(toggle);
    }

    private TextView manageButton(String title, int bgColor, int textColor) {
        TextView button = new TextView(this);
        button.setText(title);
        button.setTextSize(14);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setTextColor(textColor);
        button.setGravity(Gravity.CENTER);
        button.setBackground(look.round(bgColor, 14f));
        return button;
    }

    private void manageOption(LinearLayout parent, String title, String detail,
                              View.OnClickListener click) {
        LinearLayout card = look.card(14f, 13f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        parent.addView(card, lp);
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView labels = new TextView(this);
        labels.setText(title + "\n" + detail);
        labels.setTextColor(look.text());
        labels.setTextSize(14);
        labels.setLineSpacing(dp(3), 1f);
        line.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView arrow = look.sub("›");
        arrow.setTextSize(23);
        arrow.setTextColor(look.accent());
        line.addView(arrow);
        card.addView(line);
        card.setOnClickListener(click);
    }

    private int manageBg() {
        return look.bg();
    }

    /** Dialog 也要像 Activity 一样铺进状态栏区域，避免顶部露出一条灰色底。 */
    private void styleFullScreenDialog(android.app.Dialog d) {
        android.view.Window w = d.getWindow();
        if (w == null) return;
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        if(android.os.Build.VERSION.SDK_INT>=28){android.view.WindowManager.LayoutParams attributes=w.getAttributes();attributes.layoutInDisplayCutoutMode=android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;w.setAttributes(attributes);}
        w.setWindowAnimations(0);
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(manageBg()));
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
                | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        w.setStatusBarColor(manageBg());
        w.setFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
                android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    /** 数据变了：把管理对话框关掉重开一份，列表才会反映最新状态。 */
    private void reopenManage() {
        if (manageDialog != null) {
            reopeningManage = true;
            manageDialog.dismiss();
            manageDialog = null;
        }
        manage();
        reopeningManage = false;
    }

    /** 单个目标的操作：编辑 / 改默认完成量 / 删除。 */
    private void manageOne(final String id) {
        String name = id;
        String unit = "";
        boolean paused = false;
        StudyStore.G src = StudyStore.find(this, id);
        if (src != null) {
            name = src.name;
            unit = src.unit;
            paused = src.paused;
        }
        final String fName = name;
        final String fUnit = unit;
        final boolean fPaused = paused;
        ThemeStore.dialog(this)
                .setItems(new CharSequence[]{T.s("编辑"), T.s("改每次默认完成量"),
                                fPaused ? T.s("恢复目标") : T.s("暂停目标"), T.s("删除目标…")},
                        new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (w == 0) {
                            askGoal(StudyStore.find(CheckinActivity.this, id));
                        } else if (w == 1) {
                            askDefaultAmount(id, fName, fUnit);
                        } else if (w == 2) {
                            if (!TimeWindow.canEdit(CheckinActivity.this)) {
                                toast(String.format(T.s("暂停 / 恢复目标只能在调整时段 %s 内进行"),
                                        TimeWindow.label(CheckinActivity.this)));
                                return;
                            }
                            boolean next = !fPaused;
                            if (StudyStore.setPaused(CheckinActivity.this, id, next)) {
                                refreshAsync();
                                reopenManage();
                                toast(next ? T.s("已暂停目标，不再计入今日待打卡")
                                        : T.s("已恢复目标"));
                            } else {
                                toast(T.s("目标状态保存失败，请重试"));
                            }
                        } else {
                            final AlertDialog confirm = ThemeStore.dialog(CheckinActivity.this)
                                    .setTitle(T.s("删除目标？"))
                                    .setMessage(T.s("将「") + fName + T.s("」及其打卡记录移到最近删除。可在目标列表中撤回。"))
                                    .setNegativeButton(T.s("取消"), null)
                                    .setPositiveButton(T.s("确认删除"), new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface dialog, int which) {
                                            StudyStore.remove(CheckinActivity.this, id);
                                            refreshAsync();
                                            reopenManage();
                                            toast(T.s("已移到最近删除，可在下方撤回"));
                                        }
                                    })
                                    .create();
                            confirm.setOnShowListener(new DialogInterface.OnShowListener() {
                                public void onShow(DialogInterface ignored) {
                                    final android.widget.Button button = confirm.getButton(AlertDialog.BUTTON_POSITIVE);
                                    button.setTextColor(look.red());
                                    button.setEnabled(false);
                                    ui.postDelayed(new Runnable() {
                                        public void run() {
                                            if (confirm.isShowing()) button.setEnabled(true);
                                        }
                                    }, 1500);
                                }
                            });
                            confirm.show();
                        }
                    }
                })
                .show();
    }

    /** 新建 / 编辑一个目标。old 为 null 表示新建。 */
    private void askGoal(final StudyStore.G old) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(6), dp(20), dp(4));

        final EditText name = field(T.s("名字，如：读论文"), false);
        final EditText unit = field(T.s("单位（篇 / 小时 / 个）"), false);
        final EditText total = field(T.s("总量"), true);
        final EditText due = field(T.s("截止日 yyyy-MM-dd（空 = 不限期）"), false);
        box.addView(name);
        box.addView(unit);
        box.addView(total);
        box.addView(due);
        final android.widget.CheckBox downTaboo = new android.widget.CheckBox(this);
        downTaboo.setText(T.s("下滑按禁忌卡认领处理"));
        downTaboo.setTextSize(15);
        downTaboo.setTextColor(DLG_TEXT);
        downTaboo.setPadding(0, dp(12), 0, 0);
        downTaboo.setChecked(old == null || old.downTaboo);
        box.addView(downTaboo);
        TextView downHint = new TextView(this);
        downHint.setText(T.s("开启后，下滑这张目标卡会延长冻结并按开关减少时间限额；不会记为已打卡。"));
        downHint.setTextSize(12);
        downHint.setTextColor(DLG_TEXT2);
        downHint.setLineSpacing(dp(3), 1f);
        downHint.setPadding(0, dp(4), 0, dp(8));
        box.addView(downHint);

        if (old != null) {
            name.setText(old.name);
            unit.setText(old.unit);
            total.setText(old.total % 1 == 0
                    ? String.valueOf((long) old.total) : String.valueOf(old.total));
            due.setText(old.due);
        } else {
            due.setHint(T.s("截止日（空 = 30 天后自动）"));
        }

        ThemeStore.dialog(this)
                .setTitle(old == null ? T.s("新目标") : T.s("编辑目标"))
                .setView(box)
                .setPositiveButton(T.s("保存"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String n = name.getText().toString().trim();
                        double t;
                        try {
                            t = Double.parseDouble(total.getText().toString().trim());
                        } catch (Throwable x) {
                            t = 0;
                        }
                        if (n.isEmpty() || !(t > 0)) {
                            toast(T.s("名字和总量都得填"));
                            return;
                        }
                        StudyStore.G g = old == null ? new StudyStore.G() : old;
                        g.name = n;
                        g.unit = unit.getText().toString().trim();
                        if (g.unit.isEmpty()) {
                            g.unit = T.s("个");
                        }
                        g.total = t;
                        String dd = due.getText().toString().trim();
                        g.due = dd.isEmpty() ? StudyStore.plusDays(30) : dd;
                        g.downTaboo = downTaboo.isChecked();
                        StudyStore.upsert(CheckinActivity.this, g);
                        refreshAsync();
                        reopenManage();
                    }
                })
                .setNegativeButton(T.s("取消"), null)
                .show();
    }

    /** 内置模板：给没耐心填表单的人一键起步（总量按常见 30 天计划估的）。 */
    private static final String[][] TEMPLATES = {
            {"背单词", "词", "1500"},
            {T.s("读书"), T.s("页"), "300"},
            {T.s("刷题"), T.s("题"), "600"},
            {T.s("运动"), T.s("分钟"), "1200"},
            {T.s("听网课"), T.s("分钟"), "900"},
            {T.s("俯卧撑"), T.s("个"), "1000"},
    };

    /** 从模板新建：点一下就建好（30 天期限），想改细节再去编辑。 */
    private void showTemplates(final boolean backToManage) {
        CharSequence[] items = new CharSequence[TEMPLATES.length + 1];
        for (int i = 0; i < TEMPLATES.length; i++) {
            String[] t = TEMPLATES[i];
            double total;
            try {
                total = Double.parseDouble(t[2]);
            } catch (Throwable x) {
                total = 0;
            }
            items[i] = t[0] + T.s(" · 总量 ") + fmt(total) + " " + t[1] + T.s(" · 30 天");
        }
        items[TEMPLATES.length] = T.s("自定义…");
        ThemeStore.dialog(this)
                .setTitle(T.s("从模板新建"))
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (w >= TEMPLATES.length) {
                            askGoal(null);   // 自定义：沿用完整表单
                            return;
                        }
                        String[] t = TEMPLATES[w];
                        StudyStore.G g = new StudyStore.G();
                        g.id = "g" + System.currentTimeMillis();
                        g.name = t[0];
                        g.unit = t[1];
                        try {
                            g.total = Double.parseDouble(t[2]);
                        } catch (Throwable x) {
                            g.total = 100;
                        }
                        g.due = StudyStore.plusDays(30);
                        StudyStore.upsert(CheckinActivity.this, g);
                        loadLocal();
                        render();
                        syncGuard();
                        toast(T.s("已创建：") + g.name + T.s(" · 目标 ") + fmt(g.total) + " " + g.unit);
                        if (backToManage) {
                            reopenManage();
                        }
                    }
                })
                .show();
    }

    /** 备份 / 恢复：走系统文件选择器（SAF），不用申请任何存储权限。 */
    private void backupMenu() {
        ThemeStore.dialog(this)
                .setTitle(T.s("备份 / 恢复"))
                .setItems(new CharSequence[]{
                        T.s("导出到文件（目标 + 打卡记录全在里面）"),
                        T.s("从文件恢复（覆盖现有数据）")}, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (w == 0) {
                            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            i.addCategory(Intent.CATEGORY_OPENABLE);
                            i.setType("application/json");
                            i.putExtra(Intent.EXTRA_TITLE,
                                    "afs-study-" + StudyStore.today(CheckinActivity.this) + ".json");
                            startActivityForResult(i, RC_EXPORT);
                        } else {
                            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            i.addCategory(Intent.CATEGORY_OPENABLE);
                            i.setType("*/*");
                            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                                    "application/json", "text/plain",
                                    "application/octet-stream"});
                            startActivityForResult(i, RC_IMPORT);
                        }
                    }
                })
                .show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if(req==RC_LOVE_PHOTO){
            final String id=pendingLoveId;final int source=pendingLoveSource;
            final File photo=pendingLovePhoto;final Uri target=pendingLoveTarget;
            final long capturedAt=pendingLoveCaptureAt;final int result=res;
            final Intent resultData=data;
            clearPendingLovePhoto();
            LoveCaptureService.release(this);
            new Thread(()->{
                final String photoPath=resolveLovePhoto(photo,target,capturedAt,
                        result,resultData);
                runOnUiThread(()->{
                    if(isFinishing()||isDestroyed()){
                        deleteLovePhoto(photoPath);
                        if(photo!=null)photo.delete();
                        return;
                    }
                    if(photoPath!=null){
                        if(photo!=null&&!photoPath.equals(photo.getAbsolutePath()))
                            photo.delete();
                        if(result!=RESULT_OK)android.util.Log.w(Guard.TAG,
                                "love capture accepted despite result="+result);
                        completeLoveClaim(id,source,photoPath);
                        return;
                    }
                    if(photo!=null)photo.delete();
                    busy=false;
                    android.util.Log.w(Guard.TAG,"love capture empty: result="+result
                            +" data="+(resultData==null?"null"
                            :(resultData.getParcelableExtra("data")==null
                            ?"no-bitmap":"bitmap")));
                    spring();
                    offerLoveFallback(id,source);
                });
            },"love-photo-result").start();
            return;
        }
        if(req==RC_LOVE_PICK){
            String id=pendingLoveId;int source=pendingLoveSource;
            clearPendingLovePhoto();
            LoveCaptureService.release(this);
            String photoPath=res==RESULT_OK&&data!=null?importLovePhoto(data.getData()):null;
            if(photoPath!=null){completeLoveClaim(id,source,photoPath);return;}
            busy=false;
            toast(T.s("没有选到照片，未领取热爱券"));
            spring();
            return;
        }
        if (req == RC_BG) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                String err = Backdrop.importImage(this, data.getData());
                if (err == null) {
                    toast(T.s("背景已换"));
                    reloadBackdrop();
                } else {
                    toast(err);
                }
            }
            return;
        }
        if (req == RC_FONT) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                saveFontFile(data.getData());
                render();
                reopenManage();
            }
            return;
        }
        if (res != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        if (req == RC_EXPORT) {
            java.io.OutputStream os = null;
            try {
                os = getContentResolver().openOutputStream(data.getData());
                os.write(StudyStore.exportJson(this).getBytes("UTF-8"));
                os.close();
                os = null;
                toast(T.s("已导出"));
            } catch (Throwable t) {
                toast(T.s("导出失败 ") + t.getClass().getSimpleName());
            } finally {
                try {
                    if (os != null) {
                        os.close();
                    }
                } catch (Throwable ignored) {
                }
            }
        } else if (req == RC_IMPORT) {
            java.io.InputStream is = null;
            try {
                is = getContentResolver().openInputStream(data.getData());
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                }
                is.close();
                is = null;
                if (StudyStore.importJson(this, bo.toString("UTF-8"))) {
                    toast(T.s("已恢复 · 打卡页和闸门都用新数据"));
                    loadLocal();
                    render();
                    syncGuard();
                    reopenManage();
                } else {
                    toast(T.s("不是有效的备份文件，现有数据没动"));
                }
            } catch (Throwable t) {
                toast(T.s("恢复失败 ") + t.getClass().getSimpleName());
            } finally {
                try {
                    if (is != null) {
                        is.close();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private EditText field(String hint, boolean number) {
        EditText ed = new EditText(this);
        ed.setHint(hint);
        ed.setSingleLine(true);
        if (number) {
            ed.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        }
        ed.setPadding(0, dp(10), 0, dp(10));
        return ed;
    }

    private View line() {
        View v = new View(this);
        v.setBackgroundColor(DLG_LINE);
        return v;
    }

    private Goal current() {
        Entry e = entryAt(selected);
        return e == null ? null : e.goal;
    }

    /* ---------- 卡组（禁忌黑卡在前 + 目标白卡在后） ---------- */

    /**
     * 重建卡组。顺序是硬口径：禁忌卡**永远排在队首**（每天都有、先问犯忌没有），
     * 目标卡跟在后面。内部只读 SP / goals，随时重建都是幂等的。
     */
    private void rebuildCards() {
        cards.clear();
        for (String s : tabooItems(this)) {
            cards.add(new Entry(Entry.TABOO, s, null, -1));
        }
        for (int i = 0; i < goals.size(); i++) {
            if (goals.get(i).paused) continue;   // 暂停的目标不出现卡，也不催打卡
            cards.add(new Entry(Entry.GOAL, null, goals.get(i), i));
        }
        try {
            for (TodoStore.Todo todo : TodoStore.due(TodoStore.all(this), System.currentTimeMillis())) {
                cards.add(new Entry(todo));
            }
        } catch (RuntimeException error) {
            android.util.Log.w(Guard.TAG, "Todo cards unavailable", error);
        }
        memoryProgress = LearningLink.memory(this);
        if (memoryProgress.available && memoryProgress.selected) cards.add(new Entry(Entry.MEMORY, null, null, -1));
        quizProgress = LearningLink.quiz(this);
        if (quizProgress.available && quizProgress.selected) cards.add(new Entry(Entry.QUIZ, null, null, -1));
        try{
            cardData=CardStore.snapshot(this);long now=System.currentTimeMillis();
            // 热爱卡不再每天进卡组：完成页里由用户选择添加，见 addLoveEntry()。
            CycleSummary summary=cardData.summary(now);for(CycleSummary.Period pending:summary.allPending(now))cards.add(new Entry(pending));
            if(completionAnimation!=null&&completionAnimation.startsWith("summary:")){CycleSummary.Period completed=summary.recorded(completionAnimation.substring(8));if(completed!=null)cards.add(new Entry(completed));}
        }catch(RuntimeException error){cardData=null;android.util.Log.w(Guard.TAG,"Card settings unavailable",error);}
    }

    private Entry entryAt(int i) {
        return (i >= 0 && i < cards.size()) ? cards.get(i) : null;
    }

    /** 卡的身份（重建队列后按它找回同一张卡）。 */
    private static String entryKey(Entry e) {
        if (e == null) {
            return null;
        }
        if (e.type == Entry.MEMORY) return "memory";
        if (e.type == Entry.QUIZ) return "quiz";
        if (e.type == Entry.SUMMARY) return "summary:"+e.summary.key;
        if (e.type == Entry.LOVE) return "love:"+e.love.optString("id");
        if (e.type == Entry.TODO) return e.todo == null ? null : "todo:"+e.todo.id;
        return e.type == Entry.TABOO ? "T:" + e.taboo : "G:" + e.goal.id;
    }

    private int indexOfKey(String key) {
        for (int i = 0; i < cards.size(); i++) {
            if (key.equals(entryKey(cards.get(i)))) {
                return i;
            }
        }
        return -1;
    }

    /** 这一张今天算不算"做完了"：目标打卡 / 禁忌今天认过。 */
    private boolean entryHit(Entry e) {
        if (e == null) {
            return false;
        }
        if (e.type == Entry.TABOO) {
            return tabooClaimedToday(e.taboo);
        }
        if (e.type == Entry.MEMORY) return memoryProgress.complete();
        if (e.type == Entry.QUIZ) return quizProgress.complete();
        if (e.type == Entry.SUMMARY) return e.summary.complete;
        if (e.type == Entry.LOVE) return cardData!=null&&cardData.claimed(this,e.love.optString("id"),System.currentTimeMillis());
        if (e.type == Entry.TODO) return e.todo == null || !e.todo.pending();
        return e.goal != null && e.goal.hit();
    }

    /** 今天处理过了（认了 / 明确没做 / 目标已打卡 / 目标下滑按禁忌卡处理过）—— 轮换时跳过。 */
    private boolean entryHandled(Entry e) {
        if (e == null) {
            return true;
        }
        if (e.type == Entry.TABOO) {
            return tabooClaimedToday(e.taboo) || tabooDeclinedToday(e.taboo);
        }
        if (e.type == Entry.MEMORY) return memoryProgress.complete();
        if (e.type == Entry.QUIZ) return quizProgress.complete();
        if (e.type == Entry.SUMMARY) return e.summary.complete;
        if (e.type == Entry.LOVE) return cardData!=null&&cardData.earnedToday(this,System.currentTimeMillis());
        if (e.type == Entry.TODO) return e.todo == null || !e.todo.pending();
        return e.goal != null && (e.goal.hit()
                || (e.goal.downTaboo && StudyStore.downHandledToday(this, e.goal.id)));
    }

    /** 今天还没处理完的卡张数（禁忌待确认 + 目标待打卡）。 */
    private int pendingCards() {
        int n = 0;
        for (Entry e : cards) {
            if (!entryHandled(e)) {
                n++;
            }
        }
        return n;
    }

    private void scheduleWeeklyRefresh() {
        ui.removeCallbacks(weeklyTick);
        // 跟随「每日重置时间」（默认 23:00），不要再固定到自然零点。
        long next = CheckinDay.nextResetMs(this, GuardClock.now(this).getTimeInMillis());
        long delay = next - System.currentTimeMillis();
        ui.postDelayed(weeklyTick, Math.max(1000L, delay));
    }

    private int firstPendingCard() {
        for (int i = 0; i < cards.size(); i++) {
            if (!entryHandled(cards.get(i))) {
                return i;
            }
        }
        return cards.isEmpty() ? -1 : 0;
    }

    private int nextPendingCardFrom(int from) {
        for (int k = 1; k <= cards.size(); k++) {
            int i = (from + k) % cards.size();
            if (!entryHandled(cards.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private int queueIndexOfGoal(String id) {
        for (int i = 0; i < cards.size(); i++) {
            Entry e = cards.get(i);
            if (e.goal != null && e.goal.id.equals(id)) {
                return i;
            }
        }
        return -1;
    }

    /* ---------- 禁忌卡：按天算"认了 / 没做" ---------- */

    private boolean tabooClaimedToday(String name) {
        long now = System.currentTimeMillis();
        return StudyGate.tabooClaimedOn(this, name, dayStartMs(now), dayEndMs(now));
    }

    private boolean tabooDeclinedToday(String name) {
        long now = System.currentTimeMillis();
        return StudyGate.tabooDeclinedOn(this, name, dayStartMs(now), dayEndMs(now));
    }

    /** 打卡日界：跟随「每日重置时间」，禁忌卡的"每天"从这里翻页。 */
    private long dayStartMs(long now) {
        return StudyGate.dayStartMs(this, now);
    }

    private long dayEndMs(long now) {
        return StudyGate.dayEndMs(this, now);
    }

    private int pending() {
        int n = 0;
        for (Goal g : goals) {
            if (!g.hit() && !(g.downTaboo && StudyStore.downHandledToday(this, g.id))) {
                n++;
            }
        }
        return n;
    }

    private int firstPending() {
        for (int i = 0; i < goals.size(); i++) {
            if (!goals.get(i).hit()) {
                return i;
            }
        }
        return goals.isEmpty() ? -1 : 0;
    }

    /** 从 from 之后找下一个没打的；找不到返回 -1（都打完了，停在原地）。 */
    private int nextPendingFrom(int from) {
        for (int k = 1; k <= goals.size(); k++) {
            int i = (from + k) % goals.size();
            if (!goals.get(i).hit()) {
                return i;
            }
        }
        return -1;
    }

    static double suggestOf(Goal g) {
        if (g.suggest > 0) {
            return g.suggest;
        }
        double remain = g.total - g.done;
        return remain > 0 ? Math.ceil(remain) : 1;
    }

    /* ==================== 每目标默认完成量（用户自定义，持久化） ==================== */

    private android.content.SharedPreferences amtPrefs() {
        return getSharedPreferences("afs_amt", Context.MODE_PRIVATE);
    }

    /** 打卡默认量：用户改过的优先，没改过用自动建议。 */
    private double defaultAmount(Goal g) {
        float o = amtPrefs().getFloat("amt_" + g.id, -1f);
        return o > 0 ? o : suggestOf(g);
    }

    private boolean hasAmountOverride(String id) {
        return amtPrefs().getFloat("amt_" + id, -1f) > 0;
    }

    private void saveAmountOverride(String id, double v) {
        amtPrefs().edit().putFloat("amt_" + id, (float) v).apply();
    }

    private void clearAmountOverride(String id) {
        amtPrefs().edit().remove("amt_" + id).apply();
    }

    /** 改某目标的默认完成量：留空＝恢复自动建议。 */
    private void askDefaultAmount(final String id, final String name, final String unit) {
        Goal cur = null;
        for (Goal g : goals) {
            if (g.id.equals(id)) {
                cur = g;
                break;
            }
        }
        if (cur == null) {
            return;
        }
        final EditText ed = new EditText(this);
        ed.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        ed.setText(fmt(defaultAmount(cur)));
        ed.setSelectAllOnFocus(true);
        ed.setPadding(dp(20), dp(12), dp(20), dp(12));
        ThemeStore.dialog(this)
                .setTitle(name + T.s(" · 每次默认完成量"))
                .setMessage(T.s("现在默认记 ") + fmt(defaultAmount(cur)) + " " + unit
                        + (hasAmountOverride(id) ? T.s("（自定义）") : T.s("（自动）"))
                        + T.s("\n填新数字保存；清空＝恢复自动建议。"))
                .setView(ed)
                .setPositiveButton(T.s("保存"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String t = ed.getText().toString().trim();
                        if (t.isEmpty()) {
                            clearAmountOverride(id);
                            toast(T.s("已恢复自动建议量"));
                        } else {
                            try {
                                double v = Double.parseDouble(t);
                                if (!(v > 0)) {
                                    toast(T.s("数量要大于 0"));
                                    return;
                                }
                                saveAmountOverride(id, v);
                                toast(T.s("默认量已存：每次 ") + fmt(v) + " " + unit);
                            } catch (Throwable tt) {
                                toast(T.s("数量填个数字"));
                                return;
                            }
                        }
                        reopenManage();
                    }
                })
                .setNegativeButton(T.s("取消"), null)
                .show();
    }

    static String fmt(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.001) {
            return String.valueOf((long) Math.rint(v));
        }
        String s = String.format(java.util.Locale.US, "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    private void buzz(int ms) {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) {
                return;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(ms, 140));
            } else {
                v.vibrate(ms);
            }
        } catch (Throwable ignored) {
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 顶栏小胶囊：Voyage 里那种浅一档的圆角标签，比裸文字链更像"能点"。 */
    private TextView pill(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTextColor(textC);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(13), dp(7), dp(13), dp(7));
        tv.setBackground(round(ghostBg, dp(99)));
        return tv;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        // 自绘的圆角也吃风格：空间立体是近方角硬边，其余风格用各自的圆角。
        // 只有大圆角才折算成卡片圆角，胶囊（半径 ≥ 40dp）必须保持原样，否则会被压成方块。
        float radiusDp = radius / Math.max(1f, getResources().getDisplayMetrics().density);
        d.setCornerRadius(radiusDp >= 16 && radiusDp < 40
                ? dp(StyleMood.cardRadius(look.style(), radiusDp)) : radius);
        return d;
    }

    /* ==================== 卡片背景 ==================== */

    /**
     * 卡片背景：一块纯色面 + 一圈描边（打完的目标描边转绿）。
     *
     * 以前这里会给每个目标铺一张背景照片，连着解码缓存、高斯模糊衬底、
     * 后台预热线程一整套；那套视觉已经清掉了，卡面就是卡面，不铺照片。
     */
    private Drawable cardBackground(boolean done) {
        return StudyCardSurface.background(look,cardBg,done?greenC:lineC);
    }

    private static void closeQuietly(java.io.Closeable c) {
        try {
            if (c != null) {
                c.close();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 供首页调用：带主题跳过来，免得从浅色页面点进去闪一下深色。 */
    static void open(Activity from, boolean dark) {
        Intent it = new Intent(from, CheckinActivity.class);
        it.putExtra(EXTRA_DARK, dark);
        from.startActivity(it);
    }
}
