package com.afs.guard;

import android.content.Intent;
import android.os.Bundle;

/**
 * 冻结应用管理页的兼容入口。
 *
 * 这个页面早就被 {@link FreezeBoardActivity} 取代了：冻结应用列表、时段编辑、
 * 批量设时段、按包名添加、关键应用名单现在都在那一页里。这里只留一个转发守卫 ——
 * 万一还有旧版本的快捷方式、通知或残留 Intent 指到这个类名，仍然能正确落到冻结板，
 * 而不是直接崩。
 *
 * 曾经这里有 1700 多行完整实现。它只在 intent 带 {@code legacy=true} 时才会执行，
 * 而全工程没有任何地方传这个 extra，本 Activity 又是 {@code exported="false"}，
 * 所以整段不可达，已删除。唯一还会拉起本页的是
 * {@code dpc/test/device/AppPluginUiDeviceTest}，它只断言「旧入口可达并重定向」。
 *
 * 注意：删掉实现后，{@code legacy=true} 也会走转发（不再有旧界面可显示）。
 * 没有任何调用方传这个 extra，所以行为上没有变化。
 */
public class AppListActivity extends ThemedActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!com.afs.guard.plugins.DockPages.isEnabled(this,
                com.afs.guard.plugins.DockPages.FREEZE)) {
            BackToHome.open(this);
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        startActivity(new Intent(this, FreezeBoardActivity.class));
        finish();
        overridePendingTransition(0, 0);
    }
}
