package com.afs.guard;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/** 透明中转页：只解挂目标应用，并交给系统卸载确认页；确认框关闭后立刻恢复冻结。 */
public class DesktopUninstallActivity extends Activity {
    static final String EXTRA_PACKAGE = "pkg";
    private static final int REQUEST_UNINSTALL = 7301;
    private String pkg;
    private boolean finished;

    /** 应用详情面板里的「卸载应用」入口。 */
    static void start(Activity host, String packageName) {
        if (host == null || packageName == null || packageName.isEmpty()) return;
        host.startActivity(new Intent(host, DesktopUninstallActivity.class)
                .putExtra(EXTRA_PACKAGE, packageName));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        pkg = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_PACKAGE);
        if (!Guard.prepareUninstallTarget(this, pkg)) {
            Guard.clearUninstallHold(this, pkg);
            finish();
            return;
        }
        try {
            Intent uninstall = new Intent(Intent.ACTION_UNINSTALL_PACKAGE,
                    Uri.parse("package:" + pkg));
            uninstall.putExtra(Intent.EXTRA_RETURN_RESULT, true);
            startActivityForResult(uninstall, REQUEST_UNINSTALL);
        } catch (RuntimeException error) {
            Guard.clearUninstallHold(this, pkg);
            Guard.applyAsync(this);
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_UNINSTALL) {
            finished = true;
            Guard.clearUninstallHold(this, pkg);
            Guard.applyAsync(this);
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        // 用户按返回或页面被系统收走时不一定走到 onActivityResult：这里兜底清掉放行标记，
        // 否则这个应用会在标记过期前一直保持解挂。
        if (!finished) {
            Guard.clearUninstallHold(this, pkg);
            Guard.applyAsync(this);
        }
        super.onDestroy();
    }
}
