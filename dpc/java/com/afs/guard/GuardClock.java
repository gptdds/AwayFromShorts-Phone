package com.afs.guard;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.util.Calendar;
import java.util.TimeZone;
import com.afs.guard.style.BundledStyles;
import com.afs.guard.data.AfsDatabase;

/** Android 7/8 cannot prohibit timezone edits. Their schedules use a pinned zone. */
public final class GuardClock extends Application {
    @Override public void onTrimMemory(int level){super.onTrimMemory(level);if(level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)AppIcons.trim();}
    @Override public void onLowMemory(){super.onLowMemory();AppIcons.trim();}
    @Override public void onCreate() { super.onCreate();
        /* 杩欎竴灞傚湪**绗竴甯т箣鍓?*璺戯紝浠讳綍鍑犲崄姣鐨勬椿閮戒細鍙樻垚鐧藉睆/鍗￠】銆?
           鎵€浠ュ悓姝ュ仛鐨勫彧鏈夈€屽繀椤荤珛鍒诲氨瀵广€嶇殑涓や欢锛氳瑷€寮€鍏筹紙鍐冲畾 T.s 鐨勮涓猴級鍜?
           澶囦唤鍥炴粴锛堢壍鎵暟鎹纭€э紝鏅氫竴姝ュ氨鍙兘璇诲埌鍗婃埅鏁版嵁锛夈€?
           缈昏瘧琛ㄣ€侀搴﹁縼绉汇€佸悇绫荤紦瀛樺叏閮ㄤ涪鍒板悗鍙般€?*/
        try{T.refresh(this);}catch(RuntimeException ignored){}
        LocalBackup.startup(this);
        pin(this);
        try{MasterSwitch.applyCodeForceOff(this);}
        catch(RuntimeException error){android.util.Log.w("AFS","code force-off failed: "
                + error.getClass().getSimpleName());}
        try{MasterSwitch.rescheduleAutoOn(this);}
        catch(RuntimeException error){android.util.Log.w("AFS","auto-on reschedule failed: "
                + error.getClass().getSimpleName());}
        AfsDatabase.runAsync(() -> LegacyDatabaseMigration.run(GuardClock.this));
        // 涓枃鐢ㄦ埛鍗犵粷澶у鏁帮紝缈昏瘧琛ㄥ浠栧畬鍏ㄦ病鐢?鈥斺€?涓㈠悗鍙帮紱
        // 閫変簡 English 鐨勫繀椤诲厛鎶婅〃璇昏繘鏉ワ紝鍚﹀垯绗竴甯т細鍏堥棯涓€涓嬩腑鏂囥€?
        boolean english = false;
        try{english = T.english();}catch(RuntimeException ignored){}
        if (english) {
            try{T.init(this);}catch(RuntimeException ignored){}
        } else {
            runAsync("afs-i18n", () -> { try{T.init(GuardClock.this);}catch(RuntimeException ignored){} });
        }
        runAsync("afs-quota-migrate", () -> {
            // 鏃х殑鍏ㄥぉ棰濆害骞惰繘姣忔棩闄愰鏍煎瓙锛屽彧璺戜竴娆★紱鎷夸笉鍒扮敤閲忔椂鐣欏埌涓嬫銆?
            try{DailyQuotaStore.migrateLegacy(GuardClock.this);}
            catch(RuntimeException error){android.util.Log.w("AFS","legacy quota migration: "+error.getClass().getSimpleName());}
        });
        runAsync("afs-page-rule-migrate", () -> {
            // 鏃х増鍐呯疆鐨勫井淇￠〉闈㈣鍒欐槸鎸夋枃瀛楀啓鐨勶紝寰俊涓嶇粰鏂囧瓧 鈫?鎹㈡垚鎸夌獥鍙ｇ被鍚嶇殑鐗堟湰銆?
            try{PageRuleStore.seedBuiltins(GuardClock.this);}catch(RuntimeException ignored){}
        });
        Startup.prewarm(this);
        registerStyles();
    }
    /** Open registry; core code never hard-codes a specific style beyond the fallback id. */
    private void registerStyles(){
        BundledStyles.register();
    }

    /** 鍚庡彴璺戜竴浠?澶辫触浜嗕篃涓嶈褰卞搷鍚姩"鐨勪簨銆?*/
    private static void runAsync(String name, Runnable work) {
        Thread thread = new Thread(work, name);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    static synchronized TimeZone pin(Context c) {
        if (Build.VERSION.SDK_INT >= 28) return TimeZone.getDefault();
        SharedPreferences p = c.getSharedPreferences("afs_guard", Context.MODE_PRIVATE);
        String id = p.getString("schedule_timezone", "");
        if (id.isEmpty()) {
            id = TimeZone.getDefault().getID();
            if (!p.edit().putString("schedule_timezone", id).commit())
                throw new IllegalStateException(T.s("鏃犳硶淇濆瓨鍐荤粨鏃跺尯"));
        }
        TimeZone zone = TimeZone.getTimeZone(id);
        // Also keep learning-day boundaries and their UI consistent with schedules.
        TimeZone.setDefault(zone);
        return zone;
    }

    static Calendar now(Context c) { return Calendar.getInstance(pin(c)); }
}
