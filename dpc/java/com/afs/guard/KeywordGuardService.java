package com.afs.guard;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 关键词拦截：读当前窗口的文字，在本地比关键词，命中就遮住并退出。
 *
 * 三条自我约束（都会影响误拦和耗电，必须守）：
 *   1. 只在「目标应用」里读屏 —— 其它应用的事件直接返回，不读内容。
 *   2. 节流：最快 800 毫秒看一次，且单次最多遍历 240 个节点 / 6000 字。
 *      短视频一屏几十个节点，认真遍历会明显拖慢滑动手感。
 *   3. 同一个应用 4 秒内只遮一次：连点下一条会连续触发事件，
 *      每次都弹遮罩就是刷屏，第二次起只按返回键把人送出去。
 *
 * 屏幕内容只在内存里比一遍，立刻丢掉 —— 落盘的只有「哪个应用、哪个词、什么时候」。
 */
public class KeywordGuardService extends AccessibilityService {

    private static volatile boolean live;
    static boolean connected() { return live; }

    @Override public boolean onUnbind(Intent intent) { live = false; return super.onUnbind(intent); }
    @Override public void onDestroy() { live = false; super.onDestroy(); }

    private static final long SCAN_GAP_MS = 800L;
    private static final long BLOCK_GAP_MS = 4000L;
    private static final int MAX_NODES = 240;
    private static final int MAX_CHARS = 6000;

    /**
     * 连续读到几次「零个字」就认这个应用不给文字。
     * 取 2 而不是 3：微信这种应用一屏只发一个事件，阈值再高要开好几次才记上。
     * 误判代价很小（只多一句提示），而且一旦读到字立刻撤销。
     */
    private static final int SILENT_SCANS = 2;

    private long lastScanAt;
    private long lastBlockAt;
    private long lastDiagAt;
    private String lastBlockPkg = "";
    private long lastUninstallAt;
    private String lastUninstallPkg = "";
    private long lastLauncherLogAt;
    private long lastPopupCheckAt;
    private long lastPopupLogAt;
    private long uninstallOpeningUntil;
    private String lastLongClickPkg = "";
    private long lastLongClickAt;
    /** 桌面/文件夹里见过的受管图标位置；挂起应用的弹窗里没有应用名，只能靠长按前缓存的位置对。 */
    private final List<Object[]> launcherIcons = new ArrayList<Object[]>();
    private long launcherIconsAt;

    /** 每个应用连续读到「零个字」的次数，到 3 次就记为「这个应用不给文字」。 */
    private final java.util.HashMap<String, Integer> emptyScans = new java.util.HashMap<String, Integer>();

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        live = true;
        Log.i(Guard.TAG, "keyword service connected");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            if (!MasterSwitch.enabled(this)) return;
            if (event == null) return;
            int type = event.getEventType();
            if (type == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED) {
                CharSequence source = event.getPackageName();
                String fromPkg = source == null ? "" : source.toString();
                boolean launcher = fromPkg.toLowerCase(java.util.Locale.ROOT).contains("launcher");
                AccessibilityNodeInfo sourceNode = event.getSource();
                String sourceLabel = nodeLabel(sourceNode, 0);
                if (sourceLabel.isEmpty()) sourceLabel = eventText(event);
                if (sourceLabel.isEmpty()) sourceLabel = selectedLauncherLabel();
                lastLongClickPkg = launcher ? focusedManagedPackage() : "";
                lastLongClickAt = System.currentTimeMillis();
                if (sourceNode != null) {
                    android.graphics.Rect bounds = new android.graphics.Rect();
                    sourceNode.getBoundsInScreen(bounds);
                    Log.i(Guard.TAG, "a11y long-click from=" + source + " label=" + sourceLabel
                            + " class=" + sourceNode.getClassName()
                            + " children=" + sourceNode.getChildCount()
                            + " bounds=" + bounds
                            + " focusedPkg=" + lastLongClickPkg);
                    sourceNode.recycle();
                } else {
                    Log.i(Guard.TAG, "a11y long-click from=" + source + " label=" + sourceLabel
                            + " focusedPkg=" + lastLongClickPkg);
                }
                if (launcher) logLongClickContext(event);
                maybeDesktopUninstall(event);
                return;
            }
            if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                    && type != AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                return;
            }
            CharSequence name = event.getPackageName();
            String pkg = name == null ? "" : name.toString();
            if (pkg.isEmpty() || pkg.equals(getPackageName())) return;
            if (pkg.toLowerCase(java.util.Locale.ROOT).contains("launcher")) {
                long now = System.currentTimeMillis();
                if (now - lastLauncherLogAt >= 500L) {
                    lastLauncherLogAt = now;
                    Log.i(Guard.TAG, "a11y launcher event type=" + type
                            + " changes=" + event.getContentChangeTypes());
                }
                rememberLauncherIcons();
                maybeFrozenPopupUninstall(now, event.getWindowId());
            }

            // 两套规则在同一个服务里跑：页面拦截按"应用+凭据"精确命中，关键词按词兜底。
            // 先按包名筛，别的应用连规则都不用比。
            List<PageRule.Rule> pageRules = PageRuleStore.active(this)
                    ? PageRule.forPackage(PageRuleStore.rules(this), pkg)
                    : Collections.<PageRule.Rule>emptyList();
            boolean keywordHere = KeywordStore.active(this)
                    && KeywordRule.inspect(pkg, KeywordStore.targets(this));
            if (pageRules.isEmpty() && !keywordHere) return;

            maybeRecordDiag(pkg, event);

            long now = System.currentTimeMillis();
            String className = event.getClassName() == null ? "" : event.getClassName().toString();

            // 类名规则要在「读屏节流」之前判：进新页面的 TYPE_WINDOW_STATE_CHANGED 往往紧跟
            // 在一次内容变化之后，被 800ms 节流丢掉就永远拦不到（微信视频号实测就是这样漏掉的）。
            // 类名匹配不读视图树，代价可以忽略，不必走节流。
            PageRule.Rule pageByClass = PageRule.hitByClass(pageRules, pkg, className);
            if (pageByClass != null) {
                blockPage(pkg, pageByClass, now);
                return;
            }

            if (now - lastScanAt < SCAN_GAP_MS) return;
            lastScanAt = now;

            // 要文字的规则（页面文字 / 关键词）才读一次树，两边共用这一份。
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return;
            // 事件是上一个应用发的、窗口已经切走时，两者对不上：拿别人的字去比就是误判。
            CharSequence rootPkg = root.getPackageName();
            if (rootPkg != null && !pkg.contentEquals(rootPkg)) return;
            List<String> blocks = new ArrayList<String>();
            collect(root, blocks, 0, new int[]{0});
            trackSilent(pkg, pageRules, blocks);

            PageRule.Rule pageHit = PageRule.hitByText(pageRules, pkg, blocks);
            if (pageHit != null) {
                blockPage(pkg, pageHit, now);
                return;
            }

            if (!keywordHere) return;
            String hit = KeywordRule.matchIn(blocks, KeywordStore.keywords(this));
            if (hit == null) return;
            block(pkg, hit, now);
        } catch (Throwable error) {
            // 无障碍回调里抛异常会被系统直接解绑服务，任何情况都必须吞掉
            Log.w(Guard.TAG, "keyword scan failed: " + error.getClass().getSimpleName());
        }
    }

    /**
     * 桌面图标长按：ColorOS 对已挂起应用会隐藏自己的卸载项。读图标名称映射到唯一
     * 受管包，再只解挂这个包并打开系统卸载页；取消后 Guard.applyAsync 会重新冻结。
     */
    private void maybeDesktopUninstall(AccessibilityEvent event) {
        CharSequence source = event.getPackageName();
        String from = source == null ? "" : source.toString();
        if (!from.toLowerCase(java.util.Locale.ROOT).contains("launcher")) return;

        AccessibilityNodeInfo node = event.getSource();
        String label = nodeLabel(node, 0);
        if (node != null) node.recycle();
        // ColorOS 的长按事件常常不带 source；和上面的日志路径一样退回事件文字/当前选中图标名。
        if (label.isEmpty()) label = eventText(event);
        if (label.isEmpty()) label = selectedLauncherLabel();
        String pkg = label.isEmpty() ? null : Guard.managedPackageForLabel(this, label);
        // 大文件夹里的图标没有可读标签；长按瞬间抓到的 focused 包名也可以直接用。
        if (pkg == null && !lastLongClickPkg.isEmpty()
                && System.currentTimeMillis() - lastLongClickAt <= 4000L) {
            pkg = lastLongClickPkg;
        }
        if (pkg == null) return;
        openDesktopUninstall(pkg);
    }

    private String nodeLabel(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 4) return "";
        CharSequence text = node.getText();
        if (text != null && text.toString().trim().length() > 0) return text.toString().trim();
        CharSequence desc = node.getContentDescription();
        if (desc != null && desc.toString().trim().length() > 0) return desc.toString().trim();
        int children = Math.min(node.getChildCount(), 8);
        for (int i = 0; i < children; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) {
            }
            String found = nodeLabel(child, depth + 1);
            if (child != null) child.recycle();
            if (!found.isEmpty()) return found;
        }
        AccessibilityNodeInfo parent = node.getParent();
        String found = nodeLabel(parent, depth + 1);
        if (parent != null) parent.recycle();
        return found;
    }

    private String eventText(AccessibilityEvent event) {
        if (event == null) return "";
        List<CharSequence> texts = event.getText();
        if (texts == null) return "";
        for (CharSequence text : texts) {
            if (text != null && text.toString().trim().length() > 0) return text.toString().trim();
        }
        return "";
    }

    /** ColorOS 的长按事件不带 source；此时取当前桌面里 selected / focused 的图标名。 */
    private String selectedLauncherLabel() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "";
        CharSequence pkg = root.getPackageName();
        String pkgName = pkg == null ? "" : pkg.toString().toLowerCase(java.util.Locale.ROOT);
        if (!pkgName.isEmpty() && !pkgName.contains("launcher")) {
            root.recycle();
            return "";
        }
        String label = selectedLabel(root, 0, new int[] { 0 });
        root.recycle();
        return label;
    }

    /** 把当前桌面窗口里带名字的受管图标位置记下来（弹窗一开图标就不可见了）。 */
    private void rememberLauncherIcons() {
        long now = System.currentTimeMillis();
        if (now - launcherIconsAt < 300L) return;
        launcherIconsAt = now;
        java.util.Map<String, String> labels = managedLabels();
        if (labels.isEmpty()) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        List<Object[]> found = new ArrayList<Object[]>();
        collectIconSpots(root, labels, found, 0, new int[] { 0 });
        root.recycle();
        if (!found.isEmpty()) {
            launcherIcons.clear();
            launcherIcons.addAll(found);
        }
    }

    private void collectIconSpots(AccessibilityNodeInfo node, java.util.Map<String, String> labels,
                                  List<Object[]> found, int depth, int[] visited) {
        if (node == null || depth > 14 || visited[0] > 900 || found.size() > 80) return;
        visited[0]++;
        String label = plainLabel(ownLabel(node));
        String pkg = labels.get(label);
        if (pkg != null) {
            android.graphics.Rect rect = new android.graphics.Rect();
            node.getBoundsInScreen(rect);
            if (!rect.isEmpty()) found.add(new Object[] { pkg, new android.graphics.Rect(rect) });
        }
        int count = Math.min(node.getChildCount(), 24);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try { child = node.getChild(i); } catch (Throwable ignored) { }
            collectIconSpots(child, labels, found, depth + 1, visited);
            if (child != null) child.recycle();
        }
    }

    /** 弹窗紧挨着被长按的图标；按边缘距离找最近的缓存图标。 */
    private String nearestCachedIcon(android.graphics.Rect popup) {
        if (launcherIcons.isEmpty() || System.currentTimeMillis() - launcherIconsAt > 60000L) return null;
        String bestPkg = null;
        long bestScore = Long.MAX_VALUE;
        for (Object[] spot : launcherIcons) {
            android.graphics.Rect icon = (android.graphics.Rect) spot[1];
            int hGap = Math.max(0, Math.max(popup.left - icon.right, icon.left - popup.right));
            if (hGap > 120) continue;
            int vGap = Math.min(Math.abs(icon.bottom - popup.top), Math.abs(icon.top - popup.bottom));
            long score = hGap * 3L + vGap;
            if (score < bestScore) { bestScore = score; bestPkg = (String) spot[0]; }
        }
        return bestScore <= 280L ? bestPkg : null;
    }

    /**
     * 挂起应用的桌面菜单没有“卸载”，只剩“应用锁”等残项。这里从弹窗位置反推
     * 后台桌面中它正下方的图标；只有该图标属于唯一受管包时才接系统卸载页。
     */
    private void maybeFrozenPopupUninstall(long now, int eventWindowId) {
        if (now < uninstallOpeningUntil) return;
        if (now - lastPopupCheckAt < 180L) return;
        lastPopupCheckAt = now;

        List<android.view.accessibility.AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
        } catch (Throwable ignored) {
        }
        if (windows == null || windows.isEmpty()) return;

        android.view.accessibility.AccessibilityWindowInfo popupWindow = null;
        AccessibilityNodeInfo popupRoot = null;
        android.graphics.Rect popupBounds = new android.graphics.Rect();
        boolean menu = false;
        boolean uninstall = false;

        for (android.view.accessibility.AccessibilityWindowInfo window : windows) {
            AccessibilityNodeInfo root = null;
            try {
                root = window.getRoot();
            } catch (Throwable ignored) {
            }
            if (root == null) {
                if (window != null) window.recycle();
                continue;
            }
            CharSequence rootPkg = root.getPackageName();
            String rootPkgName = rootPkg == null
                    ? "" : rootPkg.toString().toLowerCase(java.util.Locale.ROOT);
            // ColorOS 的 getWindows() 根节点经常报不出包名（null），只有在明确是别的应用时才跳过。
            if (!rootPkgName.isEmpty() && !rootPkgName.contains("launcher")) {
                root.recycle();
                if (window != null) window.recycle();
                continue;
            }
            AccessibilityNodeInfo popupWrapper = findByViewId(root,
                    "com.android.launcher:id/coui_popup_wrapper", 0, new int[] { 0 });
            boolean hasPopupWrapper = popupWrapper != null;
            if (popupWrapper != null) popupWrapper.recycle();
            boolean hasMenuText = containsAnyText(root, 0, new int[] { 0 },
                    "应用锁", "卸载", "应用信息", "应用详情", "更多功能");
            if (!hasMenuText && !hasPopupWrapper) {
                root.recycle();
                if (window != null) window.recycle();
                continue;
            }

            android.graphics.Rect bounds = new android.graphics.Rect();
            AccessibilityNodeInfo wrapper = findByViewId(root,
                    "com.android.launcher:id/coui_popup_wrapper", 0, new int[] { 0 });
            if (wrapper != null) {
                wrapper.getBoundsInScreen(bounds);
                wrapper.recycle();
            }
            android.graphics.Rect textBounds = new android.graphics.Rect();
            collectMenuBounds(root, textBounds, 0, new int[] { 0 });
            if (!textBounds.isEmpty()) {
                int pad = (int) (24 * getResources().getDisplayMetrics().density);
                textBounds.inset(-pad, -pad);
                if (bounds.isEmpty()) bounds.set(textBounds);
                else bounds.union(textBounds);
            }
            if (bounds.isEmpty()) root.getBoundsInScreen(bounds);

            popupWindow = window;
            popupRoot = root;
            popupBounds.set(bounds);
            menu = true;
            uninstall = containsAnyText(root, 0, new int[] { 0 }, "卸载");
            break;
        }

        if (!menu || uninstall || popupRoot == null) {
            if (popupRoot != null) popupRoot.recycle();
            if (popupWindow != null) popupWindow.recycle();
            return;
        }

        java.util.Map<String, String> labels = managedLabels();
        int[] best = new int[] { Integer.MAX_VALUE };
        String[] found = new String[] { null };
        java.util.List<String> nearby = new java.util.ArrayList<String>();
        scoreIcon(popupRoot, popupBounds, labels, best, found, nearby, 0, new int[] { 0 });

        List<android.view.accessibility.AccessibilityWindowInfo> scanWindows = null;
        try {
            scanWindows = getWindows();
        } catch (Throwable ignored) {
        }
        if (scanWindows != null) {
            for (android.view.accessibility.AccessibilityWindowInfo window : scanWindows) {
                if (window == null) continue;
                if (popupWindow != null && window.getId() == popupWindow.getId()) {
                    window.recycle();
                    continue;
                }
                AccessibilityNodeInfo root = null;
                try {
                    root = window.getRoot();
                } catch (Throwable ignored) {
                }
                if (root != null) {
                    CharSequence pkg = root.getPackageName();
                    String pkgName = pkg == null ? "" : pkg.toString().toLowerCase(java.util.Locale.ROOT);
                    if (pkgName.isEmpty() || pkgName.contains("launcher")) {
                        scoreIcon(root, popupBounds, labels, best, found, nearby, 0, new int[] { 0 });
                    }
                    root.recycle();
                }
                window.recycle();
            }
        }

        String bestPkg = found[0];
        if (bestPkg == null) {
            bestPkg = nearestCachedIcon(popupBounds);
            if (bestPkg != null) best[0] = 8888;
        }
        if (bestPkg == null && !lastLongClickPkg.isEmpty()
                && now - lastLongClickAt <= 4000L
                && labels.containsValue(lastLongClickPkg)) {
            bestPkg = lastLongClickPkg;
            best[0] = 9999;
            Log.i(Guard.TAG, "desktop popup uses long-click focus pkg=" + lastLongClickPkg);
        }
        logPopupDiagnostics(now, eventWindowId, popupWindow, popupBounds,
                bestPkg, best[0], nearby);

        popupRoot.recycle();
        if (popupWindow != null) popupWindow.recycle();
        if (bestPkg == null) return;

        Log.i(Guard.TAG, "desktop popup uninstall target=" + bestPkg + " score=" + best[0]);
        uninstallOpeningUntil = now + 3000L;
        openDesktopUninstall(bestPkg);
    }

    private void openDesktopUninstall(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (pkg.equals(lastUninstallPkg) && now - lastUninstallAt < 2500L) return;
        lastUninstallPkg = pkg;
        lastUninstallAt = now;
        Intent intent = new Intent(this, DesktopUninstallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(DesktopUninstallActivity.EXTRA_PACKAGE, pkg);
        try {
            startActivity(intent);
        } catch (Throwable error) {
            Log.w(Guard.TAG, "desktop uninstall launch failed: " + error.getClass().getSimpleName());
        }
    }

    private static String plainLabel(String label) {
        return Guard.unmarkedIconLabel(label);
    }

    private java.util.Map<String, String> managedLabels() {
        java.util.HashMap<String, String> unique = new java.util.HashMap<String, String>();
        java.util.HashSet<String> duplicate = new java.util.HashSet<String>();
        for (String pkg : Guard.enforcedRules(this).keySet()) {
            if (pkg.equals(getPackageName())) continue;
            String label = plainLabel(Guard.labelOf(getPackageManager(), pkg));
            if (label.isEmpty()) continue;
            String old = unique.put(label, pkg);
            if (old != null && !old.equals(pkg)) duplicate.add(label);
        }
        for (String label : duplicate) unique.remove(label);
        return unique;
    }

    private void scoreIcon(AccessibilityNodeInfo node, android.graphics.Rect popup,
                           java.util.Map<String, String> labels, int[] bestScore,
                           String[] bestPkg, java.util.List<String> nearby,
                           int depth, int[] visited) {
        if (node == null || depth > 14 || visited[0] > 900) return;
        visited[0]++;
        String label = plainLabel(ownLabel(node));
        if (!label.isEmpty()) {
            android.graphics.Rect icon = new android.graphics.Rect();
            node.getBoundsInScreen(icon);
            if (!icon.isEmpty()) {
                int popupCx = popup.centerX();
                int iconCx = icon.centerX();
                int gap;
                if (icon.top >= popup.bottom) gap = icon.top - popup.bottom;
                else if (icon.bottom <= popup.top) gap = popup.top - icon.bottom;
                else gap = 0;
                int dx = Math.abs(iconCx - popupCx);
                String pkg = labels.get(label);
                if (pkg != null && dx <= 260 && gap <= 320) {
                    int score = gap + dx * 2;
                    if (score < bestScore[0]) {
                        bestScore[0] = score;
                        bestPkg[0] = pkg;
                    }
                }
                if (nearby.size() < 10 && label.length() <= 24
                        && dx <= 320 && gap <= 400) {
                    nearby.add(label + "@" + icon.centerX() + "," + icon.centerY()
                            + " gap=" + gap + " dx=" + dx);
                }
            }
        }
        int count = Math.min(node.getChildCount(), 24);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) {
            }
            scoreIcon(child, popup, labels, bestScore, bestPkg, nearby, depth + 1, visited);
            if (child != null) child.recycle();
        }
    }

    private String ownLabel(AccessibilityNodeInfo node) {
        if (node == null) return "";
        CharSequence text = node.getText();
        if (text != null && text.toString().trim().length() > 0) {
            return text.toString().trim();
        }
        CharSequence desc = node.getContentDescription();
        return desc == null ? "" : desc.toString().trim();
    }

    private void collectMenuBounds(AccessibilityNodeInfo node, android.graphics.Rect out,
                                   int depth, int[] visited) {
        if (node == null || depth > 12 || visited[0] > 700) return;
        visited[0]++;
        String label = ownLabel(node);
        if (label.length() > 0 && (label.contains("应用锁") || label.contains("卸载")
                || label.contains("应用信息") || label.contains("应用详情")
                || label.contains("更多功能"))) {
            android.graphics.Rect bounds = new android.graphics.Rect();
            node.getBoundsInScreen(bounds);
            if (!bounds.isEmpty()) {
                if (out.isEmpty()) out.set(bounds);
                else out.union(bounds);
            }
        }
        int count = Math.min(node.getChildCount(), 20);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) {
            }
            collectMenuBounds(child, out, depth + 1, visited);
            if (child != null) child.recycle();
        }
    }

    private void logPopupDiagnostics(long now, int eventWindowId,
                                     android.view.accessibility.AccessibilityWindowInfo popupWindow,
                                     android.graphics.Rect popupBounds, String bestPkg,
                                     int bestScore, java.util.List<String> nearby) {
        if (now - lastPopupLogAt < 1200L) return;
        lastPopupLogAt = now;
        StringBuilder line = new StringBuilder("desktop popup win=")
                .append(popupWindow == null ? "-" : popupWindow.getId())
                .append(" event=").append(eventWindowId)
                .append(" bounds=").append(popupBounds)
                .append(" target=").append(bestPkg == null ? "-" : bestPkg)
                .append(" score=").append(bestScore)
                .append(" near=").append(nearby);
        List<android.view.accessibility.AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
        } catch (Throwable ignored) {
        }
        line.append(" wins=").append(windows == null ? 0 : windows.size());
        if (windows != null) {
            for (int i = 0; i < windows.size() && i < 6; i++) {
                android.view.accessibility.AccessibilityWindowInfo window = windows.get(i);
                if (window == null) continue;
                android.graphics.Rect bounds = new android.graphics.Rect();
                window.getBoundsInScreen(bounds);
                AccessibilityNodeInfo root = null;
                try {
                    root = window.getRoot();
                } catch (Throwable ignored) {
                }
                line.append(" [").append(window.getId())
                        .append(" t=").append(window.getType())
                        .append(" p=").append(root == null ? "-" : clip(root.getPackageName()))
                        .append(" c=").append(root == null ? "-" : clip(root.getClassName()))
                        .append(" b=").append(bounds)
                        .append(" tx=").append(nodeTextSample(root))
                        .append(']');
                if (root != null) root.recycle();
                window.recycle();
            }
        }
        Log.i(Guard.TAG, line.toString());
    }

    private String nodeTextSample(AccessibilityNodeInfo root) {
        if (root == null) return "-";
        StringBuilder out = new StringBuilder();
        collectTextSample(root, out, 0, new int[] { 0 });
        return out.length() == 0 ? "-" : out.toString();
    }

    private void collectTextSample(AccessibilityNodeInfo node, StringBuilder out,
                                   int depth, int[] visited) {
        if (node == null || depth > 10 || visited[0] > 260 || out.length() > 180) return;
        visited[0]++;
        String label = ownLabel(node);
        if (label.length() > 0 && out.indexOf(label) < 0) {
            if (out.length() > 0) out.append('|');
            out.append(label.length() > 24 ? label.substring(0, 24) : label);
        }
        int count = Math.min(node.getChildCount(), 20);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) {
            }
            collectTextSample(child, out, depth + 1, visited);
            if (child != null) child.recycle();
        }
    }

    private void logLongClickContext(AccessibilityEvent event) {
        try {
            StringBuilder line = new StringBuilder("a11y long-click ctx win=")
                    .append(event.getWindowId());
            AccessibilityNodeInfo active = getRootInActiveWindow();
            if (active != null) {
                line.append(" active=").append(clip(active.getPackageName()))
                        .append('/').append(clip(active.getClassName()));
                active.recycle();
            }
            List<android.view.accessibility.AccessibilityWindowInfo> windows = null;
            try {
                windows = getWindows();
            } catch (Throwable ignored) {
            }
            line.append(" wins=").append(windows == null ? 0 : windows.size());
            if (windows != null) {
                for (int i = 0; i < windows.size() && i < 6; i++) {
                    android.view.accessibility.AccessibilityWindowInfo window = windows.get(i);
                    if (window == null) continue;
                    android.graphics.Rect bounds = new android.graphics.Rect();
                    window.getBoundsInScreen(bounds);
                    AccessibilityNodeInfo root = null;
                    try {
                        root = window.getRoot();
                    } catch (Throwable ignored) {
                    }
                    line.append(" [").append(window.getId())
                            .append(" t=").append(window.getType())
                            .append(" p=").append(root == null ? "-" : clip(root.getPackageName()))
                            .append(" b=").append(bounds)
                            .append(']');
                    if (root != null) root.recycle();
                    window.recycle();
                }
            }
            Log.i(Guard.TAG, line.toString());
        } catch (Throwable ignored) {
        }
    }

    /**
     * 长按瞬间记录桌面里 selected/focused 的图标。ColorOS 不给 source 时，
     * 这个包名只在随后出现「应用锁」弹窗时才作为兜底，避免把普通长按当卸载。
     */
    private String focusedManagedPackage() {
        java.util.Map<String, String> labels = managedLabels();
        java.util.HashSet<String> found = new java.util.HashSet<String>();
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null) {
            collectFocusedPackages(active, labels, found, 0, new int[] { 0 });
            active.recycle();
        }
        List<android.view.accessibility.AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
        } catch (Throwable ignored) {
        }
        if (windows != null) {
            for (android.view.accessibility.AccessibilityWindowInfo window : windows) {
                if (window == null) continue;
                AccessibilityNodeInfo root = null;
                try {
                    root = window.getRoot();
                } catch (Throwable ignored) {
                }
                if (root != null) {
                    CharSequence pkg = root.getPackageName();
                    String pkgName = pkg == null ? "" : pkg.toString().toLowerCase(java.util.Locale.ROOT);
                    if (pkgName.isEmpty() || pkgName.contains("launcher")) {
                        collectFocusedPackages(root, labels, found, 0, new int[] { 0 });
                    }
                    root.recycle();
                }
                window.recycle();
            }
        }
        return found.size() == 1 ? found.iterator().next() : "";
    }

    private void collectFocusedPackages(AccessibilityNodeInfo node,
                                        java.util.Map<String, String> labels,
                                        java.util.Set<String> found,
                                        int depth, int[] visited) {
        if (node == null || depth > 12 || visited[0] > 700) return;
        visited[0]++;
        if (node.isSelected() || node.isFocused() || node.isAccessibilityFocused()) {
            String label = plainLabel(ownLabel(node));
            String pkg = labels.get(label);
            if (pkg != null) found.add(pkg);
        }
        int count = Math.min(node.getChildCount(), 20);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) {
            }
            collectFocusedPackages(child, labels, found, depth + 1, visited);
            if (child != null) child.recycle();
        }
    }

    private AccessibilityNodeInfo findByViewId(AccessibilityNodeInfo node, String id,
                                               int depth, int[] visited) {
        if (node == null || depth > 10 || visited[0] > 200) return null;
        visited[0]++;
        if (id.equals(node.getViewIdResourceName())) return node;
        int count = Math.min(node.getChildCount(), 20);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) {
            }
            AccessibilityNodeInfo hit = findByViewId(child, id, depth + 1, visited);
            if (hit != null) {
                if (child != null && child != hit) child.recycle();
                return hit;
            }
            if (child != null) child.recycle();
        }
        return null;
    }

    private boolean containsAnyText(AccessibilityNodeInfo node, int depth, int[] visited,
                                    String... needles) {
        if (node == null || depth > 10 || visited[0] > 220) return false;
        visited[0]++;
        String text = node.getText() == null ? "" : node.getText().toString().trim();
        String desc = node.getContentDescription() == null
                ? "" : node.getContentDescription().toString().trim();
        for (String needle : needles) {
            if (text.contains(needle) || desc.contains(needle)) return true;
        }
        int count = Math.min(node.getChildCount(), 20);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) {
            }
            boolean hit = containsAnyText(child, depth + 1, visited, needles);
            if (child != null) child.recycle();
            if (hit) return true;
        }
        return false;
    }

    private String selectedLabel(AccessibilityNodeInfo node, int depth, int[] visited) {
        if (node == null || depth > 8 || visited[0] > 160) return "";
        visited[0]++;
        if (node.isSelected() || node.isFocused() || node.isAccessibilityFocused()) {
            String own = nodeLabel(node, 0);
            if (!own.isEmpty()) return own;
        }
        int count = Math.min(node.getChildCount(), 20);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) {
            }
            String found = selectedLabel(child, depth + 1, visited);
            if (child != null) child.recycle();
            if (!found.isEmpty()) return found;
        }
        return "";
    }

    /**
     * 记下「这个应用一屏一个字都读不到」。
     *
     * 微信就是这么干的：application 窗口的 root 子节点数是 0（实测 2026-10-31），
     * 所以文字规则对它永远不会命中。连续 {@link #SILENT_SCANS} 次都空才记；
     * 一旦读到字就把标记撤掉 —— 应用改版、系统升级都可能让文字重新可读。
     */
    private void trackSilent(String pkg, List<PageRule.Rule> pageRules, List<String> blocks) {
        boolean needsText = false;
        for (PageRule.Rule rule : pageRules) {
            if (!rule.byClass()) {
                needsText = true;
                break;
            }
        }
        if (!needsText) return;
        if (!blocks.isEmpty()) {
            emptyScans.remove(pkg);
            PageRuleStore.clearSilent(this, pkg);
            return;
        }
        Integer old = emptyScans.get(pkg);
        int next = (old == null ? 0 : old) + 1;
        emptyScans.put(pkg, next);
        if (next >= SILENT_SCANS) PageRuleStore.markSilent(this, pkg);
    }

    /** 收集文字；节点数和字数都有上限，超了立刻停。 */
    private void collect(AccessibilityNodeInfo node, List<String> out, int depth, int[] counted) {
        if (node == null || depth > 12 || counted[0] >= MAX_NODES) return;
        counted[0]++;
        append(out, node.getText());
        append(out, node.getContentDescription());
        int children = node.getChildCount();
        for (int i = 0; i < children && counted[0] < MAX_NODES; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) {
            }
            if (child != null) collect(child, out, depth + 1, counted);
        }
    }

    private void append(List<String> out, CharSequence text) {
        if (text == null) return;
        String value = text.toString().trim();
        if (value.isEmpty()) return;
        int total = 0;
        for (String item : out) total += item.length();
        if (total >= MAX_CHARS) return;
        if (value.length() > 400) value = value.substring(0, 400);
        out.add(value);
    }

    private void block(String pkg, String keyword, long now) {
        KeywordStore.recordHit(this, pkg, keyword, now);
        boolean storm = pkg.equals(lastBlockPkg) && now - lastBlockAt < BLOCK_GAP_MS;
        lastBlockPkg = pkg;
        lastBlockAt = now;
        if (storm) {
            performGlobalAction(GLOBAL_ACTION_BACK);      // 已经遮过：直接把这一条划走
            return;
        }
        Intent intent = new Intent(this, KeywordBlockActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(KeywordBlockActivity.EXTRA_PACKAGE, pkg)
                .putExtra(KeywordBlockActivity.EXTRA_KEYWORD, keyword);
        try {
            startActivity(intent);
        } catch (Throwable error) {
            // 后台起 Activity 被系统拒了：至少把人送回桌面
            Log.w(Guard.TAG, "keyword mask failed: " + error.getClass().getSimpleName());
            performGlobalAction(GLOBAL_ACTION_HOME);
        }
    }

    /** 页面规则命中：遮罩文案走另一套（说的是"这个页面"，不是"这个词"）。 */
    private void blockPage(String pkg, PageRule.Rule rule, long now) {
        PageRuleStore.recordHit(this, pkg, rule, now);
        boolean storm = pkg.equals(lastBlockPkg) && now - lastBlockAt < BLOCK_GAP_MS;
        lastBlockPkg = pkg;
        lastBlockAt = now;
        if (storm) {
            performGlobalAction(GLOBAL_ACTION_BACK);      // 已经在拦了：再退一层，别刷屏
            return;
        }
        Intent intent = new Intent(this, KeywordBlockActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(KeywordBlockActivity.EXTRA_PACKAGE, pkg)
                .putExtra(KeywordBlockActivity.EXTRA_KEYWORD, rule.value)
                .putExtra(KeywordBlockActivity.EXTRA_PAGE, true);
        try {
            startActivity(intent);
        } catch (Throwable error) {
            Log.w(Guard.TAG, "page mask failed: " + error.getClass().getSimpleName());
            performGlobalAction(GLOBAL_ACTION_HOME);
        }
    }

    /**
     * 诊断采样：把「这个页面到底给不给我们信息」记下来。
     *
     * 微信这类应用把文字藏了，要按窗口类名/View id 拦就必须先知道真机上能读到什么。
     * 只记结构与 id 名字（最多 300 节点），不记屏幕文字内容。
     */
    private void maybeRecordDiag(String pkg, AccessibilityEvent event) {
        try {
            // 只给「读不到文字」的应用记：这些应用只能靠类名/其他信号认页面，
            // 留着最近 20 条特征方便以后为它们补规则。文字能读到的应用用不着这个。
            if (!PageRuleStore.hidesText(this, pkg)) return;
            long now = System.currentTimeMillis();
            // 窗口切换事件很少见，必须无条件记下来；内容变化事件每 5 秒最多记一条（别频繁写盘）。
            boolean windowChange = event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            if (!windowChange && now - lastDiagAt < 5000L) return;
            lastDiagAt = now;
            StringBuilder line = new StringBuilder();
            line.append(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA)
                    .format(new java.util.Date(now)))
                    .append(' ').append(pkg)
                    .append(" type=").append(event.getEventType())
                    .append(" cls=").append(clip(event.getClassName()))
                    .append(" desc=").append(clip(event.getContentDescription()));
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                line.append(" root=null");
            } else {
                line.append(" rootCls=").append(clip(root.getClassName()))
                        .append(" rootPkg=").append(clip(root.getPackageName()))
                        .append(" kids=").append(root.getChildCount());
                StringBuilder ids = new StringBuilder();
                int[] counter = new int[]{0};
                collectDiag(root, ids, counter, 0);
                line.append(" nodes=").append(counter[0]).append(" ids=").append(ids);
            }
            try {
                java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows = getWindows();
                line.append(" winc=").append(windows == null ? 0 : windows.size());
                if (windows != null) {
                    for (int i = 0; i < windows.size() && i < 4; i++) {
                        android.view.accessibility.AccessibilityWindowInfo window = windows.get(i);
                        android.view.accessibility.AccessibilityNodeInfo windowRoot = window.getRoot();
                        line.append(" w").append(i)
                                .append(":t=").append(clip(window.getTitle()))
                                .append(",c=").append(windowRoot == null ? "-" : clip(windowRoot.getClassName()))
                                .append(",p=").append(windowRoot == null ? "-" : clip(windowRoot.getPackageName()));
                    }
                }
            } catch (Throwable ignored) {
            }
            PageRuleStore.recordDiag(this, line.toString());
            Log.i(Guard.TAG + "-diag", line.toString());
        } catch (Throwable ignored) {
        }
    }

    private void collectDiag(AccessibilityNodeInfo node, StringBuilder ids, int[] counter, int depth) {
        if (node == null || depth > 10 || counter[0] >= 300) return;
        counter[0]++;
        try {
            String id = node.getViewIdResourceName();
            if (id != null && ids.indexOf(id) < 0 && ids.length() < 240) {
                if (ids.length() > 0) ids.append(',');
                ids.append(id);
            }
        } catch (Throwable ignored) {
        }
        int children = node.getChildCount();
        for (int i = 0; i < children && counter[0] < 300; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) {
            }
            if (child != null) collectDiag(child, ids, counter, depth + 1);
        }
    }

    private static String clip(CharSequence value) {
        if (value == null) return "-";
        String text = value.toString().replace('\n', ' ').trim();
        if (text.isEmpty()) return "-";
        return text.length() > 40 ? text.substring(0, 40) : text;
    }

    @Override
    public void onInterrupt() {
    }
}
