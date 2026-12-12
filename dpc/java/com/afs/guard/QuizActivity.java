package com.afs.guard;

import android.app.*;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Native offline math practice; imports are explicitly previewed before committing. */
public class QuizActivity extends ThemedActivity {
    private static final int IMPORT=71,EXPORT=72,TEMPLATE=73,TEMPLATE_CSV=74,TEMPLATE_TXT=75;
    private Ui ui; private QuizData data;
    private LinearLayout body,stickyActions; private ScrollView scroll;
    private String page="home",subject=T.s("高数"),chapter="",mode="all",search="",importSubject=T.s("高数"),lastDeleted="";
    private EditText notes;
    private boolean busy, draftDirty, pageActive;
    private final ArrayList<Runnable> deferredUi=new ArrayList<>();
    private void deliverUi(Runnable action){runOnUiThread(()->{
        if(isFinishing()||isDestroyed())return;
        if(pageActive)action.run();else deferredUi.add(action);
    });}
    private boolean managementMode;
    /** 已经播过入场的页面：按页面记，切页才重播，做题翻页这类同页重建不重播。 */
    private final java.util.Set<String> entrancePlayed=new java.util.HashSet<>();
    private long homeRevision=-1;
    private String homeDate="";
    private String homeLink="";
    private String linkState(){return LearningLink.quizEnabled(this)+":"+LearningLink.quizTarget(this);}
    private ProgressDialog importProgress;
    private final Handler handler=new Handler();
    private final ArrayList<QuizMathView> mathViews=new ArrayList<>();
    private final Runnable saveDraft=()->{try{save();}catch(Exception e){error(e);}};
    private final Runnable reviewWake=()->{if(pageActive&&"practice".equals(page)&&data!=null)act(()->{persistReview(()->data.next(System.currentTimeMillis()));practice();});};

    @Override protected void onCreate(Bundle saved) {
        if(Ui.isDark(this))setTheme(getResources().getIdentifier("NavThemeDark","style",getPackageName()));
        super.onCreate(saved);ui=new Ui(this);if(saved!=null)bankPage=Math.max(0,saved.getInt("bankPage",0));
        managementMode=getIntent().getBooleanExtra(CardManagementActivity.EXTRA_MANAGE,false);
        if(saved!=null){subject=saved.getString("subject","高数");chapter=saved.getString("chapter","");
            mode=saved.getString("mode","all");page=saved.getString("page","home");search=saved.getString("search","");importSubject=saved.getString("importSubject","高数");lastDeleted=saved.getString("lastDeleted","");}
        try{data=QuizStore.snapshot(this);if("practice".equals(page))practice();else if("bank".equals(page))bank();else home();}
        catch(Exception e){base(T.s("刷题"),T.s("本地题库暂时无法读取"));error(e);}
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("page",page);out.putString("subject",subject);out.putString("chapter",chapter);out.putString("mode",mode);out.putString("search",search);
        out.putString("importSubject",importSubject);out.putString("lastDeleted",lastDeleted);
        out.putInt("bankPage",bankPage);
        super.onSaveInstanceState(out);
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);
        if(intent.getBooleanExtra("from_bottom_nav",false)||intent.getBooleanExtra("open_learning",false)){
            boolean reuse="home".equals(page)&&!managementMode&&homeRevision==QuizStore.revision()
                &&homeDate.equals(date("yyyy-MM-dd"))&&homeLink.equals(linkState());
            resetPageScroll();managementMode=false;handler.removeCallbacksAndMessages(null);if(!reuse)home();
        }else if(intent.getBooleanExtra(CardManagementActivity.EXTRA_MANAGE,false)){managementMode=true;home();}
    }
    @Override protected void onResume(){
        super.onResume();
        if(ui!=null && ui.dark!=Ui.isDark(this)){recreate();return;}
        FloatingNav.fullscreen(this);
        pageActive=true;
        if(busy&&importProgress!=null&&deferredUi.isEmpty())importProgress.show();
        if("home".equals(page)&&(homeRevision!=QuizStore.revision()||!homeDate.equals(date("yyyy-MM-dd"))||!homeLink.equals(linkState()))){
            try{if(!draftDirty)data=QuizStore.snapshot(this);home();}catch(Exception e){error(e);}
        }
        if("practice".equals(page)&&data!=null&&data.session().optBoolean("review")&&data.current()==null)act(()->{persistReview(()->data.next(System.currentTimeMillis()));practice();});
        for(QuizMathView v:mathViews)v.setPageActive(true);
        ArrayList<Runnable> ready=new ArrayList<>(deferredUi);deferredUi.clear();for(Runnable r:ready)r.run();
    }
    @Override protected void onPause(){pageActive=false;for(QuizMathView v:mathViews)v.setPageActive(false);if(importProgress!=null)importProgress.hide();super.onPause();handler.removeCallbacks(reviewWake);handler.removeCallbacks(saveDraft);if(data!=null && draftDirty)flushDraft();}
    @Override protected void onDestroy(){deferredUi.clear();handler.removeCallbacks(reviewWake);handler.removeCallbacks(saveDraft);if(importProgress!=null)importProgress.dismiss();destroyMath();super.onDestroy();}
    @Override public void onBackPressed(){
        if(busy)return;
        if("home".equals(page)){if(BackToHome.open(this))return;super.onBackPressed();return;}
        if(!flushDraft())return;   // 保存失败时留在原页，输入和脏标记都保留，可再次返回重试
        home();
    }
    private void save(){QuizStore.commit(this,data);draftDirty=false;}
    /** 离开页面或重建前统一落盘；失败只提示，不清脏标记、不切换页面。 */
    private boolean flushDraft(){
        if(data==null||!draftDirty)return true;
        try{save();return true;}
        catch(Exception e){draftError(e);return false;}
    }
    private void draftError(Exception e){
        if(isFinishing()||isDestroyed())return;
        String detail=e.getMessage()==null?T.s("请稍后重试"):e.getMessage();
        ThemeStore.dialog(this).setTitle(T.s("草稿尚未保存"))
            .setMessage(detail+T.s("\n\n当前页面和输入已保留。请检查存储空间后，再按返回重试。"))
            .setPositiveButton(T.s("知道了"),null).show();
    }
    private void error(Exception e){if(!isFinishing())ThemeStore.dialog(this).setTitle(T.s("暂未完成"))
        .setMessage(e.getMessage()==null?T.s("请稍后重试"):e.getMessage()).setPositiveButton(T.s("知道了"),null).show();}
    private void act(Runnable r){try{r.run();}catch(Exception e){error(e);}}
    private void destroyMath(){for(QuizMathView v:mathViews){if(v.getParent() instanceof ViewGroup)((ViewGroup)v.getParent()).removeView(v);v.stopLoading();v.removeAllViews();v.destroy();}mathViews.clear();}
    private void base(String title,String subtitle){
        handler.removeCallbacks(reviewWake);
        handler.removeCallbacks(saveDraft);
        if(!flushDraft())return;   // 落盘失败时保留原页面与原输入，避免用下一页覆盖
        destroyMath();notes=null;
        scroll=new ScrollView(this);scroll.setFillViewport(true);ui.page(scroll);
        body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        int topPad=("home".equals(page)&&!managementMode)?ui.dp(16):ui.dp(24);
        body.setPadding(ui.dp(20),topPad,ui.dp(20),ui.dp(32));scroll.addView(body);
        FrameLayout stage=new FrameLayout(this);
        stage.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        stickyActions=new LinearLayout(this);stickyActions.setOrientation(LinearLayout.HORIZONTAL);
        stickyActions.setGravity(Gravity.CENTER);int stickyPad=ui.dp(6);stickyActions.setPadding(stickyPad,stickyPad,stickyPad,stickyPad);
        stickyActions.setBackground(ui.round(ui.surface(),20f,ui.mix(ui.line(),ui.surface(),.45f),.7f));
        stickyActions.setElevation(ui.dp(8));stickyActions.setVisibility(View.GONE);
        FrameLayout.LayoutParams stickyLp=new FrameLayout.LayoutParams(-1,-2);
        stickyLp.gravity=Gravity.BOTTOM;stickyLp.setMargins(ui.dp(20),0,ui.dp(20),ui.dp(16));
        stage.addView(stickyActions,stickyLp);
        setContentView(NavPolicy.quizShowsNav(managementMode,page) ? FloatingNav.wrap(this,stage,1,scroll) : FloatingNav.plain(this,stage));getWindow().setStatusBarColor(ui.bg());getWindow().setNavigationBarColor(ui.bg());
        FloatingNav.fullscreen(this);
        if(!"home".equals(page)||managementMode){
        TextView back=text(managementMode&&"home".equals(page)?T.s("‹  卡管理"):T.s("‹  刷题"),14,ui.accent());
        back.setPadding(0,ui.dp(10),0,ui.dp(18));back.setOnClickListener(v->onBackPressed());body.addView(back);
        }
        if(managementMode||!"home".equals(page)){body.addView(ui.title(title));hint(body,subtitle);}
        scheduleEntrance();
    }
    /**
     * 各页面都在 base() 之后才往 body 里填内容，没有统一的「填完」回调，
     * 所以挂到首帧之前：那时这一页的同步内容已经全部就位。
     * skip 取此刻的子项数 —— 返回行、标题、说明行由 base() 固定在最前面，是骨架不是内容。
     */
    private void scheduleEntrance(){
        final String key=page+"|"+managementMode;
        if(!entrancePlayed.add(key))return;
        final LinearLayout target=body;final int skip=target.getChildCount();
        target.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener(){
            @Override public boolean onPreDraw(){
                android.view.ViewTreeObserver observer=target.getViewTreeObserver();
                if(observer.isAlive())observer.removeOnPreDrawListener(this);
                if(!isFinishing()&&target.getParent()!=null)Entrance.stagger(target,skip);
                return true;
            }
        });
    }
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setLineSpacing(ui.dp(3),1);return t;}
    private void hint(LinearLayout parent,String s){TextView t=text(s,13,ui.text2());t.setPadding(0,ui.dp(8),0,ui.dp(14));parent.addView(t);}
    private TextView actionButton(String label,boolean primary,Runnable action){
        TextView t=text(label,15,primary?ui.onAccent():ui.accent());t.setGravity(Gravity.CENTER);
        SwissTypography.role(t,SwissTypography.Role.BUTTON);
        t.setTypeface(Typeface.DEFAULT_BOLD);t.setMinHeight(ui.dp(48));t.setPadding(ui.dp(12),ui.dp(12),ui.dp(12),ui.dp(12));
        ActionFeedback.bind(t,ui,primary?ui.accent():ui.amap?ui.surface():ui.surface2(),ui.amap?99:13,primary?ui.onAccent():ui.accent());
        t.setOnClickListener(v->{if(!busy)act(action);});return t;
    }
    private TextView button(LinearLayout parent,String label,boolean primary,Runnable action){
        TextView t=actionButton(label,primary,action);
        parent.addView(t,ui.gap(8));return t;
    }
    private void revealStickyActions(){
        if(stickyActions==null)return;
        stickyActions.setVisibility(View.VISIBLE);stickyActions.setAlpha(0f);stickyActions.setTranslationY(ui.dp(12));
        int duration=MotionPolicy.enabled(this)?180:0;
        stickyActions.animate().alpha(1f).translationY(0f).setDuration(duration).start();
        body.setPadding(ui.dp(20),ui.dp(24),ui.dp(20),ui.dp(104));
    }
    private void showStickyAction(String label,Runnable action){
        if(stickyActions==null)return;
        stickyActions.animate().cancel();stickyActions.removeAllViews();
        TextView next=actionButton(label,true,action);
        stickyActions.addView(next,new LinearLayout.LayoutParams(-1,ui.dp(52)));
        revealStickyActions();
    }
    private void showStickyReviewActions(){
        if(stickyActions==null||data.current()==null)return;
        stickyActions.animate().cancel();stickyActions.removeAllViews();
        final String id=data.current().optString("id"),day=MemoryData.date(System.currentTimeMillis());
        long now=System.currentTimeMillis();
        if(!QuizData.objective(data.current())) {
            // 主观题自评是二元的：做对了＝认识，需复习＝忘记；FSRS 档位由自评推导。
            stickyButtons(new int[]{3,1},new Boolean[]{true,false},id,day,now);
        } else if(!data.answerCorrect()) {
            stickyButtons(new int[]{1},new Boolean[]{null},id,day,now);
        } else stickyButtons(new int[]{3,2,1},new Boolean[]{null,null,null},id,day,now);
        revealStickyActions();
    }
    private void stickyButtons(int[] ratings,Boolean[] correct,String id,String day,long now) {
        for(int i=0;i<ratings.length;i++) {
            final int rating=ratings[i];final Boolean self=correct[i];
            String label=rating==3?T.s("认识"):rating==2?T.s("模糊"):T.s("忘记");
            final long due=QuizReview.preview(data,id,rating,now).due;
            label+="\n"+new SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(new Date(due));
            TextView action=actionButton(label,rating==3,()->grade(self,rating,id,day));
            action.setTextSize(13);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,ui.dp(64),1f);
            if(i!=ratings.length-1)lp.rightMargin=ui.dp(6);
            stickyActions.addView(action,lp);
        }
    }
    private LinearLayout card(){LinearLayout c=ui.card();body.addView(c,ui.gap(12));return c;}
    private void math(LinearLayout parent,String value){QuizMathView v=new QuizMathView(this,ui,value);mathViews.add(v);parent.addView(v);}
    private String date(String format){return new SimpleDateFormat(format,Locale.ROOT).format(new Date());}
    private String accuracy(int[] stat){return stat[0]==0?"—":Math.round(stat[1]*100f/stat[0])+"%";}
    private void home(){
        if(!flushDraft())return;   // 先确认草稿已保存，再改变页面状态
        if(managementMode){settingsHome();return;}
        if(!draftDirty&&homeRevision!=QuizStore.revision())data=QuizStore.snapshot(this);
        page="home";homeRevision=QuizStore.revision();homeDate=date("yyyy-MM-dd");homeLink=linkState();
        List<String> available=data.subjects();
        if(!available.contains(subject)){subject=available.isEmpty()?"":available.get(0);chapter="";}
        base(T.s("刷题"),T.s("自定义科目与题库，按自己的节奏练习。"));
        int[] today=data.stats(date("yyyy-MM-dd")),all=data.stats("");
        int todayDays=data.statsDays(date("yyyy-MM-dd")),monthDays=data.statsDays(date("yyyy-MM")),allDays=data.statsDays("");
        homeHeader(subject,today,todayDays);
        LinearLayout stats=card();TextView n=text(T.f("累计学习 %d 天",allDays),32,ui.text());n.setTypeface(Typeface.DEFAULT_BOLD);stats.addView(n);
        hint(stats,T.f("%s · 累计正确率 %s",todayDays>0?T.s("今天已学习"):T.s("今天未学习"),accuracy(all)));
        stats.addView(text(T.f("本月学习 %d 天 / 累计学习 %d 天",monthDays,allDays),12,ui.text2()));
        if(LearningLink.quizEnabled(this))hint(stats,T.s("今日目标 ")+today[0]+" / "+LearningLink.quizTarget(this)+T.s(" 题"));
        if(data.current()!=null){JSONObject q=data.current();button(body,T.s("继续上次 · ")+q.optString("subject")+T.s(" · 第 ")+(data.session().optInt("index")+1)+T.s(" 题"),true,()->practice());}
        HorizontalScrollView subjectScroll=new HorizontalScrollView(this);subjectScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout subjects=new LinearLayout(this);subjects.setGravity(Gravity.CENTER_VERTICAL);subjectScroll.addView(subjects);
        subjectScroll.setClipToPadding(false);subjectScroll.setPadding(0,ui.dp(8),0,ui.dp(8));
        for(String s:data.subjects()){
            TextView t=text(s,17,s.equals(subject)?ui.onAccent():ui.text2());t.setGravity(Gravity.CENTER);t.setPadding(ui.dp(18),ui.dp(13),ui.dp(18),ui.dp(13));
            t.setBackground(ui.round(s.equals(subject)?ui.accent():ui.surface(),14));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);lp.setMargins(0,0,ui.dp(8),0);subjects.addView(t,lp);
            if(s.equals(subject))subjectScroll.post(()->subjectScroll.scrollTo(Math.max(0,t.getLeft()-ui.dp(8)),0));
            t.setOnClickListener(v->{subject=s;chapter="";home();});
        }
        if(subject.isEmpty()){
            hint(body,T.s("暂无学科。请到守卫 → 卡管理 → 刷题卡添加学科、导入题库或恢复学科。"));
            body.addView(subjectScroll,ui.gap(12));return;
        }
        LinearLayout practice=card();int total=data.filter(subject,"","all","").size(),wrong=data.filter(subject,"","wrong","").size(),star=data.filter(subject,"","star","").size();
        TextView heading=text(subject.equals("高数")?T.s("高等数学"):subject.equals("线代")?T.s("线性代数"):subject,21,ui.text());heading.setTypeface(Typeface.DEFAULT_BOLD);practice.addView(heading);
        hint(practice,total+T.s(" 题 · 待复习错题 ")+wrong+T.s(" · 收藏 ")+star);
        QuizReview.Progress load=QuizReview.progress(new QuizData(data.db.toString()),System.currentTimeMillis());
        hint(practice,T.s("今日队列 ")+load.done+" / "+load.total+T.s(" · 每天最多新学 ")+QuizReview.newLimit(data)+T.s(" 题"));
        hint(practice,T.s("与记忆一致：到期旧题按遗忘风险优先，新题按入库顺序补位；未学稳的题到点继续巩固。"));
        button(practice,T.s("今日刷题"),true,()->beginDailyReview());
        button(practice,T.s("抽取与复习设置"),false,()->reviewSettings());
        button(practice,T.s("错题本 · ")+wrong+T.s(" 题"),false,()->{mode="wrong";chapter="";search="";bank();});
        button(practice,T.s("收藏夹 · ")+star+T.s(" 题"),false,()->{mode="star";chapter="";search="";bank();});
        LinkedHashMap<String,Integer> chapters=new LinkedHashMap<>();
        for(JSONObject q:data.filter(subject,"","all","")){String c=q.optString("chapter");chapters.put(c,chapters.containsKey(c)?chapters.get(c)+1:1);}
        body.addView(text(T.s("按章节练习"),17,ui.text()));
        for(Map.Entry<String,Integer> entry:chapters.entrySet()){
            String c=entry.getKey();button(body,c+"   "+entry.getValue()+T.s(" 题  ›"),false,()->{chapter=c;mode="all";search="";bank();});
        }
        button(body,T.s("题库浏览与搜索"),false,()->{mode="all";chapter="";search="";bank();});
        body.addView(subjectScroll,ui.gap(12));
        // 管理学科跟着页面走，放在最下面：不再占着首屏的固定位置
        hint(body,T.s("学科、题库与每日目标设置在守卫 → 卡管理 → 刷题卡。选择题自动判分；其他题目查看解析后自行核对。"));
    }
    private void homeHeader(String subject,int[] today,int todayDays){
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(new View(this),new LinearLayout.LayoutParams(0,1,1f));
        TextView tools=ui.iconButton("•••",ui.text2(),ui.surface());
        tools.setContentDescription(T.s("刷题设置"));
        tools.setOnClickListener(v->settingsHome());
        head.addView(tools,new LinearLayout.LayoutParams(ui.dp(48),ui.dp(48)));
        LinearLayout.LayoutParams headLp=new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        headLp.bottomMargin=ui.dp(8);
        body.addView(head,headLp);

        LinearLayout chips=new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        TextView current=ui.chip(subject.isEmpty()?T.s("暂无学科"):subject,
                ui.accent(),(ui.accent()&0x00FFFFFF)|0x26000000);
        TextView answered=ui.chip(todayDays>0?T.s("今天已学习"):T.s("今天未学习"),
                ui.text2(),ui.surface());
        answered.setBackground(ui.round(ui.surface(),99f,
                ui.mix(ui.line(),ui.surface(),.35f),.7f));
        TextView rate=ui.chip(T.s("正确率 ")+accuracy(today),
                ui.green(),(ui.green()&0x00FFFFFF)|0x1F000000);
        chips.addView(current);
        LinearLayout.LayoutParams chipLp=new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.leftMargin=ui.dp(8);
        chips.addView(answered,chipLp);
        LinearLayout.LayoutParams rateLp=new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        rateLp.leftMargin=ui.dp(8);
        chips.addView(rate,rateLp);
        LinearLayout.LayoutParams chipsLp=new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        chipsLp.topMargin=ui.dp(6);
        chipsLp.bottomMargin=ui.dp(14);
        body.addView(chips,chipsLp);
    }
    private void settingsHome(){
        page="home";base(T.s("刷题卡设置"),T.s("每日目标、学习联动、学科与题库。"));
        button(body,LearningLink.quizEnabled(this)?T.s("学习联动 · 每日 ")+LearningLink.quizTarget(this)+T.s(" 题"):T.s("每日题数与学习联动"),true,()->linkSettings());
        button(body,T.s("抽取与复习设置"),false,()->reviewSettings());
        button(body,T.s("＋ 添加学科"),false,()->newSubject(()->home()));
        button(body,T.s("导入题库"),false,()->importMenu());
        button(body,T.s("模板 / 导出题库 / 格式说明"),false,()->toolsMenu());
        for(String name:data.subjects()){
            LinearLayout box=card();box.addView(text(name,20,ui.text()));hint(box,data.subjectCount(name)+T.s(" 道题目"));
            button(box,T.s("浏览题库"),false,()->{subject=name;chapter="";search="";mode="all";bank();});
            button(box,T.s("移入回收站"),false,()->deleteSubject(name));
        }
        if(!lastDeleted.isEmpty()&&data.deleted(lastDeleted))button(body,T.s("已移入回收站 · 撤回"),false,()->restoreSubject(lastDeleted));
        button(body,T.s("学科回收站 · ")+data.deletedSubjects().size(),false,()->subjectTrash());
    }
    private void manageSubjects(){
        List<String> available=data.subjects();
        if(available.isEmpty()){subjectTrash();return;}
        String[] names=new String[available.size()];for(int i=0;i<names.length;i++)names[i]=T.s("删除「")+available.get(i)+T.s("」");
        ThemeStore.dialog(this).setTitle(T.s("管理学科")).setItems(names,(d,w)->deleteSubject(available.get(w)))
            .setNeutralButton(T.s("回收站"),(d,w)->subjectTrash()).setNegativeButton(T.s("关闭"),null).show();
    }
    private void deleteSubject(String name){
        SubjectDeletion.confirm(this,ui,name,data.subjectCount(name)+T.s(" 道题目"),()->act(()->{
            QuizData next=new QuizData(data.db.toString());next.deleteSubject(name);QuizStore.commit(this,next);data=next;lastDeleted=name;home();
        }));
    }
    private void restoreSubject(String name){
        act(()->{QuizData next=new QuizData(data.db.toString());next.restoreSubject(name);QuizStore.commit(this,next);data=next;subject=name;lastDeleted="";home();Toast.makeText(this,T.s("学科与题目已恢复"),Toast.LENGTH_SHORT).show();});
    }
    private void subjectTrash(){
        List<String> trash=data.deletedSubjects();
        if(trash.isEmpty()){Toast.makeText(this,T.s("回收站为空"),Toast.LENGTH_SHORT).show();return;}
        String[] names=new String[trash.size()];for(int i=0;i<names.length;i++)names[i]=T.s("恢复「")+trash.get(i)+T.s("」 · ")+data.subjectCount(trash.get(i))+T.s(" 道题目");
        ThemeStore.dialog(this).setTitle(T.s("学科回收站")).setItems(names,(d,w)->restoreSubject(trash.get(w))).setNegativeButton(T.s("关闭"),null).show();
    }
    private void persistReview(Runnable mutation) {
        QuizData before=new QuizData(data.db.toString());
        try{mutation.run();save();}catch(RuntimeException e){data=before;throw e;}
    }
    private void beginDailyReview(){
        long now=System.currentTimeMillis();
        if(data.current()!=null&&data.session().optBoolean("review")&&MemoryData.date(now).equals(data.session().optString("date"))){practice();return;}
        persistReview(()->data.startReview(now));practice();
    }
    private EditText reviewNumber(LinearLayout box,String label,String value) {
        hint(box,label);EditText input=new EditText(this);input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);input.setTextColor(ui.text());input.setText(value);box.addView(input);return input;
    }
    private void reviewSettings(){
        List<String> subjects=data.subjects();if(subjects.isEmpty()){Toast.makeText(this,T.s("暂无学科"),Toast.LENGTH_SHORT).show();return;}
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(ui.dp(20),ui.dp(8),ui.dp(20),0);
        hint(box,T.s("与记忆共用 FSRS；认识后按步骤巩固，模糊或忘记后当天重学。重排保留今日进度与新学额度。"));
        Set<String> selected=LearningRules.strings(QuizReview.subjects(data));ArrayList<CheckBox> choices=new ArrayList<>();
        for(String name:subjects){CheckBox b=new CheckBox(this);b.setText(name);b.setTextColor(ui.text());b.setChecked(selected.contains(name));choices.add(b);box.addView(b);}
        JSONObject cfg=QuizReview.settings(data);
        EditText count=reviewNumber(box,T.s("抽取数量（1–1000）"),String.valueOf(QuizReview.count(data)));
        EditText newLimit=reviewNumber(box,T.s("每天新学上限（0–1000）"),String.valueOf(QuizReview.newLimit(data)));
        EditText retention=reviewNumber(box,T.s("目标记忆率（70–97%）"),String.valueOf(Math.round(MemoryData.retention(cfg)*100)));
        EditText max=reviewNumber(box,T.s("单次上限间隔（1–36500 天）"),String.valueOf(MemoryData.maxInterval(cfg)));
        button(box,T.s("复习方案"),false,()->{
            MemoryPlan.Preset[] presets=MemoryPlan.presets();String[] labels=new String[presets.length];for(int i=0;i<labels.length;i++)labels[i]=presets[i].label;
            ThemeStore.dialog(this).setTitle(T.s("复习方案")).setItems(labels,(d,w)->{MemoryPlan.Preset p=presets[w];count.setText(String.valueOf(p.target));newLimit.setText(String.valueOf(p.newLimit));retention.setText(String.valueOf(Math.round(p.retention*100)));max.setText(String.valueOf(p.maxInterval));}).show();
        });
        ScrollView form=new ScrollView(this);form.addView(box);
        AlertDialog dialog=ThemeStore.dialog(this).setTitle(T.s("抽取与复习设置")).setView(form).setPositiveButton(T.s("保存"),null).setNegativeButton(T.s("取消"),null).create();
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->act(()->{
            JSONArray chosen=new JSONArray();for(int i=0;i<choices.size();i++)if(choices.get(i).isChecked())chosen.put(subjects.get(i));
            long now=System.currentTimeMillis();persistReview(()->{
                QuizReview.configure(data,chosen,Integer.parseInt(count.getText().toString()),Integer.parseInt(newLimit.getText().toString()),Double.parseDouble(retention.getText().toString())/100,Integer.parseInt(max.getText().toString()),now);
                // Reset only the pending view; the shared daily ledger and all answer history remain.
                data.startReview(now);
            });dialog.dismiss();home();
        })));dialog.show();
    }
    private void reviewWaiting(long now) {
        QuizReview.Progress p=QuizReview.progress(data,now);
        base(p.nextDue>0?T.s("等待巩固"):T.s("今日刷题完成"),T.s("与记忆使用相同的到期规则，未学稳的题会到点返回。"));
        hint(body,T.s("完成学习步骤 ")+p.done+" / "+p.total+T.s(" 题 · 今日已处理 ")+p.processed+T.s(" 题"));
        if(p.nextDue>0)hint(body,T.s("下次复习：")+new SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(new Date(p.nextDue)));
        button(body,T.s("返回首页"),true,()->home());
        // One foreground wake-up, at the earliest minute-step or the next local day. No background polling.
        long midnight=LearningRules.endOfDay(now)+1;
        long wake=p.nextDue>0?Math.min(midnight,p.nextDue):midnight;
        handler.postDelayed(reviewWake,Math.max(100,wake-now));
    }
    private void practice(){
        if(managementMode){managementMode=false;getIntent().removeExtra(CardManagementActivity.EXTRA_MANAGE);}
        page="practice";
        long now=System.currentTimeMillis();
        if(data.session().optBoolean("review")&&!MemoryData.date(now).equals(data.session().optString("date")))persistReview(()->data.startReview(now));
        JSONObject q=data.current();
        if(q==null){
            if(data.session().optBoolean("review"))reviewWaiting(now);else finished();return;
        }
        JSONObject s=data.session();JSONArray ids=s.optJSONArray("ids");
        base(q.optString("subject")+" · "+q.optString("chapter"),T.s("第 ")+(s.optInt("index")+1)+" / "+ids.length()+T.s(" 题   ·   ")+QuizData.typeName(q.optString("type")));
        String id=q.optString("id");
        TextView favorite=button(body,data.progress(id).optBoolean("star")?T.s("★ 已收藏"):T.s("☆ 收藏本题"),false,()->{});favorite.setTextSize(13);
        favorite.setOnClickListener(v->act(()->{data.star(id);save();favorite.setText(data.progress(id).optBoolean("star")?T.s("★ 已收藏"):T.s("☆ 收藏本题"));}));
        LinearLayout paper=card();
        StringBuilder content=new StringBuilder(q.optString("stem"));
        if(QuizData.objective(q)){
            JSONArray opts=q.optJSONArray("options");
            for(int i=0;i<opts.length();i++)content.append(i==0?"\n\n":"\n").append((char)('A'+i)).append(".  ").append(opts.optString(i));
        }
        math(paper,content.toString());
        if(!q.optString("source").isEmpty())hint(paper,T.s("来源：")+q.optString("source"));
        boolean graded=s.optBoolean("graded"),revealed=s.optBoolean("revealed");
        if(QuizData.objective(q)){
            if(!graded&&!revealed){
                hint(body,"multiple".equals(q.optString("type"))?T.s("选择所有正确选项后提交"):T.s("选择一个答案后提交"));
                LinearLayout row=new LinearLayout(this);body.addView(row,ui.gap(12));
                ArrayList<TextView> choices=new ArrayList<>();
                for(int i=0;i<q.optJSONArray("options").length();i++){
                    final String letter=""+(char)('A'+i);boolean selected=s.optString("selected").contains(letter);
                    TextView option=text(letter,17,selected?ui.onAccent():ui.text());option.setGravity(Gravity.CENTER);option.setMinHeight(ui.dp(50));
                    option.setBackground(ui.round(selected?ui.accent():ui.surface(),12));
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,ui.dp(50),1);if(i>0)lp.leftMargin=ui.dp(6);row.addView(option,lp);
                    option.setContentDescription(T.s("选项 ")+letter+(selected?T.s(" 已选择"):""));
                    choices.add(option);
                    option.setOnClickListener(v->act(()->{
                        String value=s.optString("selected");
                        if("multiple".equals(q.optString("type")))value=value.contains(letter)?value.replace(letter,""):QuizData.letters(value+letter);else value=letter;
                        data.draft(value,s.optString("input"));save();
                        for(int n=0;n<choices.size();n++){
                            TextView choice=choices.get(n);String key=""+(char)('A'+n);boolean checked=value.contains(key);
                            choice.setTextColor(checked?ui.onAccent():ui.text());choice.setBackground(ui.round(checked?ui.accent():ui.surface(),12));
                            choice.setContentDescription(T.s("选项 ")+key+(checked?T.s(" 已选择"):""));
                        }
                    }));
                }
                button(body,T.s("提交答案"),true,()->{persistReview(()->data.checkAnswer());practice();});
            }
        } else {
            hint(body,T.s("先在纸上演算，也可以在下方记录思路。数学表达式由你核对，不作字符串判分。"));
            notes=new EditText(this);notes.setTextColor(ui.text());notes.setHintTextColor(ui.text3());notes.setTextSize(15);
            notes.setGravity(Gravity.TOP);notes.setMinLines(3);notes.setHint(T.s("我的答案 / 解题思路（选填）"));
            notes.setBackground(ui.round(ui.surface(),12));notes.setPadding(ui.dp(14),ui.dp(12),ui.dp(14),ui.dp(12));
            notes.setText(s.optString("input"));notes.setEnabled(!graded);body.addView(notes,ui.gap(12));
            notes.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence v,int a,int c,int n){}public void onTextChanged(CharSequence v,int a,int b,int c){
                data.draft(s.optString("selected"),v.toString());draftDirty=true;handler.removeCallbacks(saveDraft);handler.postDelayed(saveDraft,700);
            }public void afterTextChanged(Editable e){}});
            if(!revealed)button(body,T.s("查看答案与解析"),true,()->{data.reveal();save();practice();});
        }
        if(revealed||graded){
            if(graded||s.has("checkedCorrect")){boolean correct=s.optBoolean(graded?"correct":"checkedCorrect");TextView result=text(correct?T.s("✓ 回答正确"):T.s("需要复习"),18,correct?ui.green():ui.red());body.addView(result,ui.gap(12));}
            LinearLayout analysis=card();analysis.addView(text(T.s("答案与解析"),17,ui.text()));
            String solution=T.s("参考答案：")+q.optString("answer");
            if(QuizData.objective(q))solution=T.s("你的答案：")+s.optString("selected")+"\n"+solution;
            solution+="\n\n"+(q.optString("analysis").isEmpty()?T.s("本题未提供解析。"):q.optString("analysis"));math(analysis,solution);
            if(!graded)showStickyReviewActions();
            else showStickyAction(T.s("下一题"),()->{persistReview(()->data.next(System.currentTimeMillis()));practice();});
        }
        hint(body,T.s("本轮已完成 ")+s.optInt("done")+T.s(" 题 · 做对 ")+s.optInt("right")+T.s(" 题。返回后可继续。"));
    }
    private void grade(Boolean self,int rating,String expectedId,String expectedDate){
        QuizData before=new QuizData(data.db.toString());
        LearningLink.Progress old = LearningLink.quiz(this);
        try{data.grade(self,rating,System.currentTimeMillis(),expectedId,expectedDate);save();}
        catch(Exception e){data=before;throw e;}
        StudyGate.invalidate(this);syncGuard();
        LearningLink.Progress updated = LearningLink.quiz(this);
        if (old.target > 0 && !old.complete() && updated.complete()) {
            Intent done = new Intent(this, CheckinActivity.class);
            done.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            done.putExtra(CheckinActivity.EXTRA_LEARNING_COMPLETE, "quiz");
            startActivity(done);overridePendingTransition(0,0);
        } else practice();
    }

    private void syncGuard() {
        final android.content.Context c = getApplicationContext();
        new Thread(() -> { try { Guard.apply(c); } catch (RuntimeException ignored) { } }, "afs-quiz-gate").start();
    }
    private void linkSettings() {
        LinearLayout box = new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ui.dp(24),ui.dp(8),ui.dp(24),0);
        CheckBox enabled = new CheckBox(this);enabled.setText(T.s("参与学习联动"));
        enabled.setTextColor(ui.text());enabled.setChecked(LearningLink.quizEnabled(this));box.addView(enabled);
        EditText target = new EditText(this);target.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        target.setText(String.valueOf(LearningLink.quizTarget(this)));target.setHint(T.s("每日题数（1–1000）"));box.addView(target);
        hint(box,T.s("开启后，打卡页显示刷题卡；在刷题页面完成每日题数。当天未完成时参与学习联动，从应用冻结结束点继续冻结。"));
        AlertDialog dialog=ThemeStore.dialog(this).setTitle(T.s("刷题目标")).setView(box)
                .setPositiveButton(T.s("保存"),null).setNegativeButton(T.s("取消"),null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(-1).setOnClickListener(v -> {
            try { LearningLink.configureQuiz(this,enabled.isChecked(),Integer.parseInt(target.getText().toString()));
                dialog.dismiss();syncGuard();home(); }
            catch(RuntimeException e){Toast.makeText(this,T.s("请填写 1–1000 的每日题数"),Toast.LENGTH_SHORT).show();}
        }));dialog.show();
    }
    private void finished(){
        page="practice";base(T.s("本轮完成"),T.s("这次练习的记录已经保存在本机。"));JSONObject s=data.session();
        LinearLayout c=card();c.addView(text(s.optInt("done")+T.s(" 题完成"),28,ui.text()));
        hint(c,T.s("正确 ")+s.optInt("right")+T.s(" 题 · 需要复习 ")+(s.optInt("done")-s.optInt("right"))+T.s(" 题"));
        button(body,T.s("回到刷题"),true,()->home());
        button(body,T.s("复习错题"),false,()->{mode="wrong";chapter="";search="";bank();});
    }
    private int bankPage;
    private void bank(){
        page="bank";String title="wrong".equals(mode)?T.s("错题本"):"star".equals(mode)?T.s("收藏夹"):T.s("题库");
        base(subject+" · "+title,T.s("错题答对后会移出待复习列表，历史答题次数仍保留。"));
        EditText query=new EditText(this);query.setSingleLine(true);query.setText(search);query.setTextColor(ui.text());query.setHintTextColor(ui.text3());query.setHint(T.s("搜索题干、章节或来源"));body.addView(query,ui.gap(8));
        button(body,T.s("搜索"),false,()->{search=query.getText().toString().trim();bankPage=0;bank();});
        List<JSONObject> list=data.filter(subject,chapter,mode,search);
        hint(body,T.s("共 ")+list.size()+T.s(" 题"));
        if(list.isEmpty()){hint(body,T.s("这里还没有题目，可以切换科目、搜索条件，或导入题库。"));return;}
        button(body,T.s("练习这些题"),true,()->startFiltered(list));
        int pages=(list.size()+19)/20;bankPage=Math.min(bankPage,pages-1);
        for(int i=bankPage*20;i<Math.min(list.size(),(bankPage+1)*20);i++){
            JSONObject q=list.get(i);LinearLayout c=card();
            c.addView(text(q.optString("chapter")+" · "+QuizData.typeName(q.optString("type")),12,ui.accent()));
            String stem=q.optString("stem");TextView preview=text(stem.length()>150?stem.substring(0,150)+"…":stem,15,ui.text());preview.setPadding(0,ui.dp(9),0,ui.dp(9));c.addView(preview);
            JSONObject p=data.progress(q.optString("id"));hint(c,T.s("练习 ")+p.optInt("attempts")+T.s(" 次")+(p.optBoolean("star")?T.s(" · ★ 已收藏"):""));
            button(c,T.s("练习本题"),false,()->startFiltered(Collections.singletonList(q)));
        }
        if(bankPage>0)button(body,T.s("上一页"),false,()->{bankPage--;bank();});
        hint(body,T.s("第 ")+(bankPage+1)+" / "+pages+T.s(" 页"));
        if(bankPage+1<pages)button(body,T.s("下一页"),false,()->{bankPage++;bank();});
    }
    private void startFiltered(List<JSONObject> list){
        Runnable go=()->act(()->{data.start(list,false);save();practice();});
        if(data.current()!=null)ThemeStore.dialog(this).setTitle(T.s("替换未完成的练习队列？"))
            .setMessage(T.s("已经提交的答题记录会保留。"))
            .setNegativeButton(T.s("取消"),null).setPositiveButton(T.s("开始"),(d,w)->go.run()).show();else go.run();
    }
    private void importMenu(){
        ThemeStore.dialog(this).setTitle(T.s("导入题库"))
            .setItems(new String[]{T.s("选择题库文件（可多选）"),T.s("粘贴题库内容"),T.s("支持格式与模板")},(d,w)->{
                if(w==2){toolsMenu();return;}
                List<String> names=new ArrayList<>(data.subjects());names.add(T.s("＋ 新建科目"));
                ThemeStore.dialog(this).setTitle(T.s("题目未填写科目时，归入"))
                    .setItems(names.toArray(new String[0]),(dialog,which)->{
                        Runnable next=()->{importSubject=subject;if(w==0){Intent it=new Intent(Intent.ACTION_OPEN_DOCUMENT);it.addCategory(Intent.CATEGORY_OPENABLE);it.setType("*/*");it.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);startActivityForResult(it,IMPORT);}else paste();};
                        if(which==names.size()-1)newSubject(next);else {subject=names.get(which);next.run();}
                    }).show();
            }).show();
    }
    private void newSubject(Runnable next){
        EditText input=new EditText(this);input.setSingleLine(true);input.setHint(T.s("例如：电路、材料力学、信号与系统"));
        AlertDialog dialog=ThemeStore.dialog(this).setTitle(T.s("新建科目")).setView(input).setNegativeButton(T.s("取消"),null).setPositiveButton(T.s("添加"),null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{String name=QuizData.subject(input.getText().toString());data.addSubject(name);save();subject=name;chapter="";dialog.dismiss();next.run();}
            catch(Exception e){input.setError(e.getMessage());}
        }));dialog.show();
    }
    private void paste(){
        EditText input=new EditText(this);input.setGravity(Gravity.TOP);input.setMinLines(8);input.setMaxLines(15);input.setHint(T.s("粘贴 JSON、带表头的 CSV/TSV，或用 [题目]、[答案] 标记的文本"));
        AlertDialog dialog=ThemeStore.dialog(this).setTitle(T.s("粘贴题库")).setView(input).setNegativeButton(T.s("取消"),null).setPositiveButton(T.s("检查并预览"),null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=input.getText().toString();if(value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>QuizStore.IMPORT_LIMIT){input.setError(T.s("最多 4MB"));return;}
            dialog.dismiss();preview(value);
        }));dialog.show();
    }
    private void preview(String value){
        busy=true;ProgressDialog progress=ProgressDialog.show(this,T.s("检查题库"),T.s("正在校验题目与重复项…"),true,false);importProgress=progress;
        QuizData snapshot=new QuizData(data.db.toString());String fallback=importSubject;
        new Thread(()->{
            try{
                final String converted=QuizImport.text(value,"",fallback);
                QuizData.ImportResult result=snapshot.prepareImport(converted,fallback,T.s("导入题库"));
                deliverUi(()->{progress.dismiss();busy=false;if(isFinishing()||isDestroyed())return;
                    if(result.added==0){ThemeStore.dialog(this).setTitle(T.s("没有新题目")).setMessage(T.s("重复 ")+result.duplicates+T.s(" 题，现有进度已保留。")).setPositiveButton(T.s("知道了"),null).show();return;}
                    Map<String,Integer> counts=new LinkedHashMap<>();JSONArray qs=result.candidate.questions();StringBuilder example=new StringBuilder();
                    for(int i=data.questions().length();i<qs.length();i++){
                        JSONObject q=qs.optJSONObject(i);String name=q.optString("subject");counts.put(name,counts.containsKey(name)?counts.get(name)+1:1);
                        if(i<data.questions().length()+3){String stem=q.optString("stem");example.append("\n\n").append(q.optString("subject")).append(" · ").append(q.optString("chapter")).append("\n").append(stem.length()>100?stem.substring(0,100)+"…":stem);}
                    }
                    String message=T.s("新增 ")+result.added+T.s(" 题（")+counts.toString()+T.s("）\n跳过重复 ")+result.duplicates+T.s(" 题。\n已有答题记录与收藏保留。")+example;
                    ThemeStore.dialog(this).setTitle(T.s("确认导入预览")).setMessage(message).setNegativeButton(T.s("取消"),null)
                        .setPositiveButton(T.s("导入 ")+result.added+T.s(" 题"),(d,w)->act(()->{
                            // Rebuild against the latest model in case a draft was saved while the picker was open.
                            QuizData.ImportResult latest=data.prepareImport(converted,fallback,T.s("导入题库"));QuizStore.commit(this,latest.candidate);data=latest.candidate;if(latest.added>0)subject=data.questions().optJSONObject(data.questions().length()-1).optString("subject");home();
                            Toast.makeText(this,T.s("已导入 ")+latest.added+T.s(" 题"),Toast.LENGTH_SHORT).show();
                        })).show();
                });
            }catch(Exception e){deliverUi(()->{progress.dismiss();busy=false;if(!isFinishing()&&!isDestroyed())error(e);});}
        },"afs-quiz-import").start();
    }
    private void toolsMenu(){
        ThemeStore.dialog(this).setTitle(T.s("题库工具")).setItems(new String[]{T.s("导出示例模板（JSON）"),T.s("导出当前全部题目（JSON）"),T.s("导入格式说明"),T.s("导出填表模板（CSV）"),T.s("导出文本模板（TXT）")},(d,w)->{
            if(w==2){ThemeStore.dialog(this).setTitle(T.s("导入格式"))
                .setMessage(T.s("直接选择 JSON、CSV、TSV、Excel（.xlsx）、带标记的 TXT/MD 文件，支持多选合并；每个源文件最多 16MB，转换后合计最多 4MB、5000 题。\n\n表格首行使用：科目、章节、题型、题干、A、B、C、D、答案、解析、来源。题干、答案必填；Excel 读取第一个工作表，公式单元格须先粘贴为值。CSV/TSV 支持 UTF-8、GB18030 和带 BOM 的 UTF-16。\n\nJSON：数组，或 {name, subject, questions:[…]}。题目使用 stem、answer、options、analysis 等字段。选择题答案为 B 或 AC，判断题为正确/错误。\n\nTXT/MD 使用 [科目]、[章节]、[题目]、[答案]、[解析] 标记；选项写 A. …，两题之间单独一行 ---。可在此页导出模板。\n\n公式用 $…$ 或 $$…$$ 包围；JSON 中反斜杠双写。\n重复题跳过，格式错误整批不写入；确认预览后才导入。PDF、Word、图片和旧式 .xls 需先整理。导出题库不含答题进度。"))
                .setPositiveButton(T.s("知道了"),null).show();return;}
            Intent it=new Intent(Intent.ACTION_CREATE_DOCUMENT);it.addCategory(Intent.CATEGORY_OPENABLE);it.setType(w==3?"text/csv":w==4?"text/plain":"application/json");
            it.putExtra(Intent.EXTRA_TITLE,w==0?"afs-quiz-template.json":w==3?"afs-quiz-template.csv":w==4?"afs-quiz-template.txt":"afs-quiz-bank-"+date("yyyyMMdd")+".json");startActivityForResult(it,w==0?TEMPLATE:w==3?TEMPLATE_CSV:w==4?TEMPLATE_TXT:EXPORT);
        }).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent intent){
        super.onActivityResult(request,result,intent);if(result!=RESULT_OK||intent==null)return;
        Uri uri=intent.getData();
        if(request==IMPORT){
            List<Uri> selected=new ArrayList<>();android.content.ClipData clips=intent.getClipData();
            if(clips!=null){for(int i=0;i<clips.getItemCount();i++){Uri item=clips.getItemAt(i).getUri();if(item!=null&&!selected.contains(item))selected.add(item);}}
            else if(uri!=null)selected.add(uri);
            if(selected.isEmpty())return;if(selected.size()>20){error(new IllegalArgumentException(T.s("一次最多选择 20 个文件")));return;}
            busy=true;ProgressDialog progress=ProgressDialog.show(this,T.s("读取题库"),T.s("正在转换文件，稍后显示导入预览…"),true,false);importProgress=progress;String fallback=importSubject;
            new Thread(()->{try{
                List<String> files=new ArrayList<>();
                for(Uri item:selected){String name=importFileName(item);try(InputStream in=getContentResolver().openInputStream(item)){files.add(QuizImport.read(in,name,fallback));}}
                String value=QuizImport.combine(files);deliverUi(()->{progress.dismiss();busy=false;if(!isFinishing()&&!isDestroyed())preview(value);});
            }catch(Exception e){deliverUi(()->{progress.dismiss();busy=false;if(!isFinishing()&&!isDestroyed())error(e);});}},"afs-quiz-read").start();
        }else if(request==EXPORT||request==TEMPLATE||request==TEMPLATE_CSV||request==TEMPLATE_TXT){
            if(uri==null)return;
            act(()->{try{
                String value;if(request!=EXPORT){try(InputStream in=getAssets().open(request==TEMPLATE_CSV?"quiz/import-template.csv":request==TEMPLATE_TXT?"quiz/import-template.txt":"quiz/template.json")){value=QuizStore.read(in,QuizStore.IMPORT_LIMIT);}}
                else {JSONObject root=new JSONObject();QuizData.put(root,"name","我的题库");JSONArray active=new JSONArray();for(JSONObject q:data.filter("","","all",""))active.put(q);QuizData.put(root,"questions",active);value=root.toString(2);}
                try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException(T.s("无法写入文件"));out.write(value.getBytes("UTF-8"));}
                Toast.makeText(this,T.s("已导出"),Toast.LENGTH_SHORT).show();
            }catch(Exception e){throw new IllegalArgumentException(T.s("导出失败：")+e.getMessage(),e);}});
        }
    }
    private String importFileName(Uri uri){
        try(android.database.Cursor cursor=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst()){String name=cursor.getString(0);if(name!=null)return name;}
        }catch(Exception ignored){}
        return uri.getLastPathSegment()==null?"":uri.getLastPathSegment();
    }
}
