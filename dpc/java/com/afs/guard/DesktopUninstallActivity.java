package com.afs.guard;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/** 透明中转页：桌面长按后只解挂目标应用，并交给系统卸载确认页。 */
public class DesktopUninstallActivity extends Activity {
    static final String EXTRA_PACKAGE = "pkg";
    private static final int REQUEST_UNINSTALL = 7301;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String pkg = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_PACKAGE);
        if (!Guard.prepareUninstallTarget(this, pkg)) {
            finish();
            return;
        }
        try {
            Intent uninstall = new Intent(Intent.ACTION_UNINSTALL_PACKAGE,
                    Uri.parse("package:" + pkg));
            uninstall.putExtra(Intent.EXTRA_RETURN_RESULT, true);
            startActivityForResult(uninstall, REQUEST_UNINSTALL);
        } catch (RuntimeException error) {
            Guard.applyAsync(this);
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_UNINSTALL) {
            Guard.applyAsync(this);
            finish();
        }
    }
}
