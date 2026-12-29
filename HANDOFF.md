# 手机动效当前交接

## 2026-12-29 关闭总开关保留调整时段（1.92.120）

用户反馈：「关闭自律总开关之后调整时段归零了」。旧版关闭总开关时调用 `TimeWindow.clearForMasterOff()` 把 `start/end` 写成 0/0 并置 `cleared=true`，重新开启后又被恢复成默认时段，原设置丢失。

22）修复：`MasterSwitch.setEnabled(false)` 与 `forceDisabled()` 不再调用 `TimeWindow.clearForMasterOff()`；删除该方法。关闭总开关时 `TimeWindow.summary()` 直接显示已保存的调整时段（预设 start–end），不再显示 `00:00–00:00`；设置页确认框/提示与总开关摘要改为「调整时段与规则保留」；`restoreDefaultForMasterOn()` 仅用于兼容旧版已清零的状态。以后关闭/开启总开关都不再改动调整时段。

验证：全套离线回归通过；MasterSwitch 10 项、TimeWindow 47 项、Translation 7725 项；翻译表 3181/3181（100%）。

构建与安装：基于 `b7d0bcf` 的干净 worktree 只应用本次改动，按 `dpc/build.sh` 同流程构建 1.92.120 / 2580；制品同步到根目录 `afs-guard.apk`、`dist/1.92.120/` 与 outputs/，SHA-256 `1b2cbfc062574a97b5058b71905b46df4a7a33e60d3f902f0d8a7d7d0917f1c7`。已用 `adb install -r` 安装到 PLR110（192.168.2.152:45267），`dumpsys package` 为 2580/1.92.120，Device Owner 保持；手机总开关仍为关闭状态、GuardService 未运行，回拉手机 base.apk 与制品 SHA-256 一致。旧版遗留的 `cleared=true` 状态在设置页按默认时段 00:00–01:00 显示，重新开启时会落为已保存时段。

## 2026-12-29 关闭总开关不再自动开启（1.92.119）

用户反馈：「关闭自律总开关之后怎么又自动开启了」。原因是旧版关闭总开关时会写 `auto_on_due = now + 15 分钟` 并设 `MasterAutoOnReceiver` 闹钟，到点自动重新开启。

21）修复：删除 15 分钟自动开启逻辑（`scheduleAutoOn`、`autoOnDue`、`autoOnAction`、`fireAutoOn`、`armAutoOn`）。`MasterSwitch.setEnabled(false)` 与 `forceDisabled()` 改为调用 `cancelAutoOn()` 清理旧闹钟；`rescheduleAutoOn()` 在进程启动时只清理遗留 due/闹钟，不再触发开启；`MasterAutoOnReceiver` 只做清理兼容。设置页关闭确认框与提示改为「关闭后会一直保持关闭，直到手动重新开启」，`masterSummary()` 不再显示自动开启时间；i18n 对应英文更新。`MasterSwitchTest` 更新为 10 项。

验证：全套离线回归通过；Translation 7723 项，翻译表 3182/3182（100%）。

构建与安装：基于 `29ad32a` 的干净 worktree 只应用本次改动，按 `dpc/build.sh` 同流程构建 1.92.119 / 2579；制品同步到根目录 `afs-guard.apk`、`dist/1.92.119/` 与 outputs/，SHA-256 `fd99f12c3866d3ae46d405e1e4b45000bc10947f010762a0149abf0c9ca72d77`。已用 `adb install -r` 安装到 PLR110（192.168.2.152:45267），`dumpsys package` 为 2579/1.92.119，Device Owner 保持、GuardService 在跑；回拉手机 base.apk 与制品 SHA-256 一致。随后用临时调试包触发关闭总开关并验证：`afs_master_switch` enabled=false、无 `auto_on_due`、GuardService 停止、调整时段清零；再恢复正式版 1.92.119，总开关保持关闭且不再有自动开启闹钟。

## 2026-12-27 赦免卡恢复屏幕颜色（1.92.118）

用户要求：「赦免模式要恢复屏幕颜色」。

20）修复：整机灰度由「学习联动灰度」和「每日亮屏上限灰度」驱动，赦免卡此前只放行冻结/额度，不参与灰度判定。新增 `TemporaryPardon.dayPardonActive(Context)` 判断日赦免窗口是否生效；`GrayPolicy.resolve(..., pardonActive)` 在赦免生效时强制返回 `false`，优先级高于亮屏上限和学习灰度；`GrayMode.apply()` 每次判定都会传入该状态。使用赦免卡时 `CardManagementActivity.useDayPardon()` 在 `useDay` 后立刻调用 `GrayMode.apply(this,false)` 立即恢复系统颜色；赦免结束/过期后 `Guard.apply` 的常规节拍会按原规则重新判定灰度。`GrayPolicyTest` 扩至 11 项（覆盖赦免覆盖两种灰度原因、未赦免保持原规则）。

验证：全套离线回归通过；Translation 7723 项，翻译表 3183/3183（100%）。

构建与安装：基于 `9b5fdd9` 的干净 worktree 只应用本次改动，按 `dpc/build.sh` 同流程构建 1.92.118 / 2578；制品同步到根目录 `afs-guard.apk`、`dist/1.92.118/` 与 outputs/，SHA-256 `b5f3dc6d4d074a75a23426f3de88085818b2de266d9b2e29972e245bd2d8204b`。已用 `adb install -r` 安装到 PLR110，`dumpsys package` 为 2578/1.92.118，Device Owner 保持、GuardService 在跑；回拉手机 base.apk 与制品 SHA-256 一致。手机当前系统灰度开关为 0，实际用卡恢复颜色的操作未在真机触发验证。

## 2026-12-26 赦免卡统计分别显示（1.92.117）

用户要求：「分别显示」。

19）`PardonChartView` 从一张共用坐标系的四柱图改为 2×2 四个独立面板：周 / 月 / 年 / 总计各占一块圆角面板，每块独立显示周期名、`N 次` 大数字和一条迷你进度条；进度条长度以四项中的最大值为参照，便于比较相对占比。去掉了赦免卡页原先合并的「使用统计 · 周 X 次 · 月 X 次 · 年 X 次 · 总计 X 次」文字行，改成小标题「使用统计」+ 四块独立面板；`refreshPardonSummary` 仍每秒把四项最新值同步给图表，无障碍朗读保留。

验证：全套离线回归通过；Translation 7723 项，翻译表 3183/3183（100%）。

构建与安装：基于 `ea4495a` 的干净 worktree 只应用本次改动，按 `dpc/build.sh` 同流程构建 1.92.117 / 2577；制品同步到根目录 `afs-guard.apk`、`dist/1.92.117/` 与 outputs/，SHA-256 `392d9e0d19fe03cfda13a2755ab7e6179fa76a8957caf161db79a01240cda214`。已用 `adb install -r` 安装到 PLR110（192.168.3.3:43435），`dumpsys package` 为 2577/1.92.117，Device Owner 保持、GuardService 在跑；回拉手机 base.apk 与制品 SHA-256 一致。安装时用户正在使用哔哩哔哩，未强行拉起界面，四块面板尚未做真机视觉验收。

## 2026-12-26 赦免卡统计图表（1.92.116）

用户要求：「赦免卡统计设计一个统计图表」。

18）图表设计：新增 `PardonChartView`（Canvas 自绘，无第三方依赖），放在赦免卡页「使用统计 · 周/月/年/总计」文字行下方，高约 170dp。图表主体为四根圆角柱（周 / 月 / 年 / 总计），共用从 0 起算的线性刻度；每根柱有浅色轨道底、绿色渐变填充、柱顶固定数字行（加粗深绿）和底部周期标签；内部还有横向网格线、基线、浅色圆角面板和描边。配色按赦免卡绿色卡面固定为深绿文字/渐变柱，深浅主题下对比稳定；提供 `contentDescription` 朗读四项数值。`CardManagementActivity` 新增 `dayPardonChart` 字段，`renderPardonCards()` 插入图表，`refreshPardonSummary()` 每秒把最新周/月/年/总计同步给图表；全部为 0 时也显示空轨道与 0。

验证：全套离线回归通过；Translation 7721 项，翻译表 3183/3183（100%）。

构建与安装：基于 `40ce9d5` 的干净 worktree 只应用本次改动，按 `dpc/build.sh` 同流程构建 1.92.116 / 2576；制品同步到根目录 `afs-guard.apk`、`dist/1.92.116/` 与 outputs/，SHA-256 `0a1f032928f2e6474956c9791852224f24ea84a61d4d59c73b6497ff34b27906`。已用 `adb install -r` 安装到 PLR110（192.168.3.3:43435），`dumpsys package` 为 2576/1.92.116，Device Owner 保持、GuardService 在跑；回拉手机 base.apk 与制品 SHA-256 一致。安装时用户正在使用淘宝，未强行拉起界面，图表外观尚未做真机视觉验收。

## 2026-12-26 赦免卡支持叠加（1.92.115）

用户反馈「赦免卡无法叠加」：上一版在 `useDay()` 里只要已有生效中的日赦免窗口就抛「赦免卡正在生效，不能重复使用」。

17）叠加逻辑：`TemporaryPardon.stackedEnd(activeEnd, now, duration)`；生效中再使用一张赦免卡时，新时长从原 `end` 之后续接（不是从 now 起算），没生效或已过期时仍从 now 起算；`K_DAY_START` 保留首次开始时间，`K_DAY_END` 写成叠加后的结束时间。`dayEndAfterUse(Context)` 只算结束点供确认框展示。赦免卡页确认框在叠加时显示「当前赦免仍在生效（剩余 …），再使用一张 … 的赦免卡会直接叠加，叠加后持续到 …」，成功提示改为「赦免卡已叠加，全部受管应用覆盖至 …」；本周可用张数、使用统计和电脑端同步都沿用同一份 `day_start_at/day_end_at`。

电脑端校验同步放宽：`core.ps1` 新增 `AFS_PHONE_PARDON_MAX_MS = 74h`（三张 24 小时卡叠满再留时钟误差余量），`quota-lan.ps1` 的 `Read-LanPardonReport` 使用同一上限；仓库 `src/` 与实际运行目录 `C:\Users\nj\AppData\Local\AwayFromShorts\src` 都已更新。另外前一问题时已把手机 `afs_lan_quota` 里的旧电脑地址 `192.168.2.113` 改为当前 `192.168.3.6`，恢复手机→电脑的赦免状态上报（当时手机日志由连接旧 IP 超时恢复为实时同步）。

验证：全套离线回归通过；`TemporaryPardon` 75 项、Translation 7715 项，翻译表 3180/3180（100%）。

构建与安装：基于 `3f3b2d8` 的干净 worktree 只应用本次改动，按 `dpc/build.sh` 同流程构建 1.92.115 / 2575；制品同步到根目录 `afs-guard.apk`、`dist/1.92.115/` 与 outputs/，SHA-256 `eb98c8592920c4840c16b393afdb155eb9735bc54a662259f8d9c4e5f02217b7`。已用 `adb install -r` 安装到 PLR110（无线调试地址 192.168.3.3:43435），`dumpsys package` 为 2575/1.92.115，Device Owner 保持、GuardService 在跑；回拉手机 base.apk 与制品 SHA-256 一致。

## 2026-12-25 赦免卡周/月/年/总计统计（1.92.114）

用户要求：赦免卡按周、月、年、总计统计显示；删除重置赦免卡功能。

15）删除重置：移除赦免卡页的「重置本周赦免卡」按钮及确认框，删除 `TemporaryPardon.resetDayWeek()`；不再提供周内重置入口，本周张数仍只在周日 00:00 自然恢复。

16）周期统计：在 `afs_temporary_pardon` 中新增本月/本年计数与对应周期键（`day_used_month`/`day_month_key`、`day_used_year`/`day_year_key`）；每次成功 `useDay` 同步累加周（沿用 `day_used_count`）、月、年、总计，读取时按当前自然月/年自动归零。旧版只有总计数据时，首次读取把总计作为本月/本年的初始值，避免升级后周有数而月/年为 0。赦免卡页新增「使用统计 · 周 X 次 · 月 Y 次 · 年 Z 次 · 总计 N 次」一行，卡管理首页的赦免卡入口也显示周/月/年/总计四项。TemporaryPardon 单测扩至 71 项，翻译表 3179/3179（100%）。

验证：`bash dpc/test/run.sh` 全套离线回归通过（Translation 7713 checks）。

构建与安装：在基于 `aa476f1` 的干净 worktree 上只应用本次改动，按 `dpc/build.sh` 同流程构建 1.92.114 / 2574，固定发行证书 `0c047b4a…`；制品同步到根目录 `afs-guard.apk`、`dist/1.92.114/` 与 outputs/，SHA-256 `65a62d8f3abe13163e39fe6b0a9e6aff6ad0d807cbdd0bf922b418f9f5815669`。已用 `adb install -r` 安装到 PLR110，`dumpsys package` 为 2574/1.92.114，Device Owner 保持、GuardService 在跑；回拉手机 base.apk 与制品 SHA-256 一致。手机在使用其它应用，未强行拉起界面，新统计行与移除按钮后的页面尚未做真机视觉验收。

## 2026-12-25 赦免卡重置与使用次数统计（1.92.113）

用户要求：重置本周赦免卡；把使用赦免卡的次数统计记录并呈现。

13）赦免卡重置：`TemporaryPardon` 新增 `resetDayWeek(Context)`，清零本周已用张数（恢复 3 张可用）并结束当前生效中的日赦免，不改动累计使用次数，也不影响时赦免卡。赦免卡页新增「重置本周赦免卡」按钮，确认框说明会结束生效中的赦免并保留累计次数；确认后调用 `Guard.applyAsync` 立即恢复规则。

14）使用次数统计：`afs_temporary_pardon` 新增 `day_used_total`，每次 `useDay` 成功时与本周计数一起 +1；旧数据没有该键时用本周已用数作为累计初值。`dayUsedThisWeek`/`dayUsedTotal` 读取时先按周界归一化；赦免卡页显示「本周剩余 / 已用 / 累计使用」，卡管理首页赦免卡入口也追加累计次数。新增 6 项单元测试（TemporaryPardon 共 65 项），翻译表 3184/3184（100%）。

验证：`bash dpc/test/run.sh` 全套离线回归通过（Translation 7721 checks；TemporaryPardon 65 项）。

构建：在基于 `73d65db` 的干净 worktree 上只应用本次改动，按 `dpc/build.sh` 同流程（aidl→aapt2→javac→d8→zipalign→apksigner）构建 1.92.113 / 2573；`apksigner` 校验为固定发行证书 `0c047b4a…`。制品已同步到根目录 `afs-guard.apk`、`dist/1.92.113/` 与 outputs/，SHA-256 `ca5437d569de66d24309f8e6ca709f82c6ab04bc7ccd12e205e99930841960bb`。已用 `adb install -r` 覆盖安装到 PLR110，`dumpsys package` 版本 2573/1.92.113，Device Owner 保持、GuardService 在跑；回拉手机 base.apk 的 SHA-256 与构建制品完全一致。手机当时正在使用其它应用，未强行拉起界面，赦免卡页新按钮与统计行尚未做真机视觉验收；本周卡数可在手机「卡管理 → 赦免卡 → 重置本周赦免卡」点按重置（安装未改已有卡数数据）。

## 2026-12-14 时间限额日界回到「每日重置时间」+ 定时专注（1.92.112）

用户反馈三件事：每日重置时间没有重置时间限额；禁忌卡要增加「在规定时间启动专注番茄钟」的自定义选项；番茄钟要增加定时专注模式，在规定时间启动专注番茄钟。

1）日界：1.92.109 曾把 `DayBoundary.hour()/minute()` 改成跟随「调整时段」的起点，于是用户在「每日重置时间」里选 23:00 也不会影响时间限额（额度在其它时刻翻页，看起来就是没有重置）。本次把 `DayBoundary` 恢复成 `CheckinDay` 的兼容代理，打卡、番茄钟、屏幕使用、本地统计和时间限额重新共用同一个重置时刻；`DisciplineSection` 的说明文案同步改回。`TimeWindow.configuredStart` 只为那次改动存在，已删除。历史 release notes 1.92.92 记录的是当时的实现，未改写。

2）定时专注：新增 `FocusSchedule`（`afs_focus_schedule`：enabled/hour/minute/minutes/days/last_fired）、`FocusScheduleReceiver` 和 `FocusScheduleDialog`。番茄钟页在时长预设下方新增一行「定时专注」，禁忌卡管理页的「认领时生效」卡片里新增「定时专注番茄钟」，两处打开同一个设置框（开始时间、专注时长 1–180 分钟、星期多选；默认每天 21:00、25 分钟）。保存后立即用 `setAlarmClock` 重排，精确闹钟不可用时退回 `setExactAndAllowWhileIdle` / `setAndAllowWhileIdle`。

到点后 receiver 先按 `last_fired` 认领一次，再 `startActivity` 拉起 `ToolboxActivity`：`tool=pomodoro`、`focus_schedule_minutes=N`。页面在 onCreate/onNewIntent 里切到「专注模式」、按排期分钟数开始一轮，`onResume` 之后的 LockTask 照原路径锁机；`showWhenLocked/turnScreenOn` 只在定时启动时打开，用户手点进入的页面行为不变。已经在计时时不再重复启动。`BootReceiver`（开机、换时区、改时间、覆盖安装）会重排；总开关开启时 `GuardService` 的 30 秒节拍也会补排，并在 5 分钟容差内补发一次，超过不追。非设备所有者且拿不到悬浮窗时，后台启动会被系统静默拦下，此时补一条可点击的通知。

3）额度看不见：`FreezeBoardActivity.usageCell()` 原先只把「至少有一个全天累计成员」的额度交给 `quotaRows()`。成员全部绑进冻结时段的额度（用户这台机器上的 BBPlayer 格子，含豆包 `com.larus.nova`）因此不会出现在「时间限额」页，而时段卡片又不显示额度卡，等于整格凭空消失。这是 1.70 起就有的过滤，只是这次豆包被拖进 00:00–06:00 后才被撞上。改为先收全部额度成员，再补旧的全天额度：所有额度都在「时间限额」页列出，页头说明仍写清「放进时段只累计时段内的用量」。

4）额度清零：应“重置豆包这一格时间”的请求，新增 `DailyQuotaStore.resetGroupUsage()` 和额度长按菜单里的「清零今日用量」。只把该格成员的 `targets` 归零，并给每个成员写 `counting_epochs={at:now,used:0}`，下一次 `advance()` 从此刻起重算，不会把清零前的前台用量补回来；配置、额度和其它格子不动。和调小额度同一个编辑窗口：界面提示、确认入口和 `resetGroupUsage()` 本体三层都会拒绝时段外的清零。

没有直接走 adb 写：这台机器的禁忌卡两项惩罚都开着，外部写入会记一次 AI 调整、延长冻结并把每个额度格子的已用时间再加 30 分钟，正好把刚清零的格子又推上去；App 内的清零按钮不属于外部调整，不计数、不罚时。

5）自律规则入口：按用户要求删除「AI/外部调整」和「AI 调整协议」两行（`DisciplineSection.items` 及其两个对话框方法），SettingsActivity 里早已无人调用的同名死方法一并删除。审计计数（`AiAdjustmentStore`）、协议文本（`AiProtocol`）、AI 通道和罚时逻辑都不变，只是不再在自律规则页展示。

6）冻结应用卸载：用户反馈「冻结的应用无法卸载」。根因是桌面长按依赖无障碍识别（ColorOS 长按事件常无 source，`maybeDesktopUninstall` 原先只读 source 标签，失败就直接返回），而且即使走到 `prepareUninstallTarget`，守护节拍 5–30 秒内会按规则把它重新挂起，用户还没点完系统卸载确认，应用又变回已暂停。修复：① `FreezeBoardActivity` 应用详情面板新增「卸载应用」，直接走 `DesktopUninstallActivity`，不再依赖桌面长按识别；② `Guard` 新增 3 分钟「卸载放行」标记（`holdUninstall/clearUninstallHold/uninstallHoldActive`），`applySerial` 在有效期内把该包按赦免处理，确认框关闭或取消后立刻清标记并重新套用规则；③ `maybeDesktopUninstall` 补上事件文字/当前选中图标名/长按瞬间 focused 包名的回退。随后实机用 Readest 长按复现：`a11y long-click` 有事件但 label 为空，`getWindows()` 返回的 launcher 窗口根包名是 `p=-`（null），于是 `maybeFrozenPopupUninstall` 里 `!rootPkgName.contains("launcher")` 把所有窗口都跳过了，弹窗识别从来没跑过；同时 ROM 菜单文字是「应用详情」不是「应用信息」。再修：窗口根包名为空时也接受（非空才要求含 launcher）、用 `coui_popup_wrapper` view id 或「应用详情/应用锁/卸载」任一文字识别弹窗、图标扫描和 focused 扫描同样接受空包名。实机用挂起的拼多多复现：弹窗只有「应用锁」，识别已命中 `com.xunmeng.pinduoduo` 并拉起 `DesktopUninstallActivity`，但 `UninstallerActivity` 在 `onCreate` 立刻 finish，日志写明 `Uid 10387 does not have android.permission.REQUEST_DELETE_PACKAGES or android.permission.DELETE_PACKAGES` —— 这才是「冻结应用无法卸载」的最后根因（Android 14+ 调系统卸载页需要该普通权限）。已在清单补 `<uses-permission android:name="android.permission.REQUEST_DELETE_PACKAGES" />`。另外「已停用」是 ColorOS 给挂起图标的角标前缀，`unmarkedIconLabel()` 先剥掉再比对；长按前缓存图标位置，弹窗开时按边缘距离找最近图标（score=8888）。

7）重置后变灰：用户反馈「每次每日重置之后，屏幕就变灰了」。`Guard.applySerial` 和 `MainActivity.onPause` 原来把 `ST_PENDING` 也算作灰度条件；每日重置（23:00）一翻页，新一天目标必然未打卡，但此时学习联动时段（默认 22:00–23:00）已经结束，`StudyGate` 处于「待命」而不是「生效中」，按设计应退回纯时间表正常放行。第二次修正：`StudyGate.shouldHold` 自 1.91.19 起去掉了 20:00 判断、只要今天目标未完成就全天生效，所以单看 `ST_ACTIVE` 在 23:00 重置后仍为真。最终改为 `StudyGate.inStudySpan(ctx, now)`：整机灰度只在快照配置的「学习联动时段」（start–end，本地默认 22:00–23:00，支持跨午夜）内跟随闸门；重置翻页后时段已结束，屏幕恢复彩色。学习闸门的冻结判定不变，亮屏上限灰度不受影响。

8）热爱卡/赦免卡：按用户要求把每周重置从周六 00:00 改到周日 00:00。`PenaltyStore.weekKey/weekStartMs` 与 `CardData.weekKey/weekKeyAt` 的 `Calendar.SATURDAY` 改为 `Calendar.SUNDAY`；赦免卡本来就用 `PenaltyStore` 的周界（跟随禁忌/打卡罚时），一起变成周日。界面与报错文案同步改「周日 00:00」。热爱卡解冻时长改为两小时：`MAX_REWARD_MINUTES` 60→120，`validate()` 的卡配置和用券记录上限改用 `MAX_REWARD_MINUTES`；新账本构造函数写入 `love_minutes_120` 标记，旧账本首次载入时一次性把现有热爱卡 minutes 升到 120 并落盘；编辑框默认 120、提示 1–120。测试同步更新（CardDataTest 125、PenaltyWeekTest 7、TemporaryPardonTest 54 全过）。

9）赦免卡：排查「本周没用过赦免卡却显示 0 张」——`afs_temporary_pardon.xml` 当时是 `day_used_week=true, pardon_week=2026-12-20` 且没有 `day_start_at/day_end_at`，按用户要求把 `day_used_week` 清回 false。中间曾按「时赦免卡没了」补回时赦免卡 UI，随后用户明确表示「我不要时赦免卡」，已完整撤掉该入口（`CardManagementActivity` 恢复为只有日赦免卡；`TemporaryPardon` 内部保留但无界面入口）。

11）赦免卡独立入口：用户要求「把赦免卡从热爱卡中剥离出来」。`CardManagementActivity` 新增 `pardon` 分类和 `pardon()` 页面（`base("赦免卡")` + 原 `renderPardonCards()`），不再在 `love()` 里嵌赦免卡；卡管理首页新增「赦免卡」行，副标题显示「每周日 00:00 恢复 3 张 · 当前 N 张可用」。

12）赦免卡配色：`CardPalette` 新增 `PARDON=7`（绿色 `0xFFA7E8B4`），`CardManagementActivity.row()` 改为按标题显式映射调色板，赦免卡入口行与赦免卡页面卡片都套绿色；其它卡片颜色保持不变。

验证：`bash dpc/test/run.sh` 全套离线回归通过（新增 `FocusScheduleTest` 34 项；Guard 207、DailyQuota 186、DayBoundary 33、FocusPlan 52、Translation 7637、Focus schedule 34 均通过，翻译表 3171/3171 = 100%）。

构建时主工作区还带着并行任务未提交的改动（`rest_cards` PNG→WebP、CheckinActivity 删除 `grantLoveCaptureTarget` 等），不能直接拿来出货。因此在 `5e2e81c` 的干净 worktree 上只应用本次改动，再用与 `dpc/build.sh` 相同的手工流程（aidl→aapt2→javac→d8→zipalign→apksigner）构建原生 1.92.112 / 2572；`apksigner` 校验为固定发行证书 `0c047b4a…`，dex 内确认含 `FocusSchedule` 与 `focus_schedule`，`assets/rest_cards` 仍是 HEAD 的 PNG。制品已同步到根目录 `afs-guard.apk` 和 `dist/1.92.112/`，SHA-256 `fcd64995a1e798eacd76bad9627085a032947c957640816fb6af978399f802a2`。

此前 `9ee40cfc…` 版本已用 `adb install -r` 覆盖安装到 PLR110，`dumpsys package` 版本 2572/1.92.112，`dumpsys device_policy` 仍为设备所有者，GuardService/KeywordGuardService 在跑；回拉手机上的 base.apk 与构建制品 SHA-256 一致，APK 清单里 `.FocusScheduleReceiver` 已注册。本次绿色版（`b167b3b`，SHA-256 `fcd64995a1e798eacd76bad9627085a032947c957640816fb6af978399f802a2`）当时构建并同步制品后因 adb 离线未单独安装，后由 1.92.113 覆盖安装。此前的安装也未强行拉起界面，因此**番茄钟页/禁忌卡页的新行和设置框、赦免卡绿色配色尚未做真机视觉验收**；定时到点的锁屏拉起、非 DO 的通知兜底也未在真机触发验证。

## 2026-11-02 学习页休眠与底栏切换增量

用户要求直接由当前 Codex 修改，未派发 DS 或子代理。本次源码包含 MemoryActivity/QuizActivity 的休眠、图片任务取消、WebView 单实例暂停与中断加载恢复、后台 I/O 结果延后呈现；无变化且同日期首页复用，数据版本/学习联动设置变化后刷新。MemoryStore/QuizStore 在原锁内查询轻量进度、不暴露可变缓存；CheckinActivity 避免一次刷新重复 rebuildCards。数据格式和守卫规则未作本任务变更。

验证：修复包 1.79.7/2259 构建通过、离线回归通过、NavMotionDeviceTest 扩展至 29 项并通过（活动休眠、公式休眠/恢复、延后结果只投递一次、首页复用、轻量进度等价及原导航断言）。反馈测试先发现复用首页遗留编辑弹窗，已修正 clearPageWorkUi 路径；重测通过该段，随后在无关的备份重启状态文案断言失败。该失败及 LearningLinkDeviceTest 的规则弹窗断言失败，均在修改前手机 APK 1.79.6 上复现，不能计为全套通过。

并行任务在本次期间构建并安装了 1.80.0/2259，未以本任务旧包覆盖手机。已拉取手机当前 APK 并确认包含本次新增方法/字段，另在自有 emulator-5586 安装该实际 APK 运行整合导航回归，结果见 `.codex-fix/sleep-nav/integrated-nav-tests.log`。独立修复包保存在 `.codex-fix/sleep-nav/afs-guard-1.79.7-sleep-nav.apk`，不建议覆盖较新的整合版本。

限制：首次进入/数据失效时，记忆快照与刷题统计仍可能在主线程执行；本批主要改善无变化的热切换及打卡联动复制开销。未得到有效前后帧延迟对照：shell 启动非导出页面被系统拒绝，试验性模拟器 draw 采样超时；两者均是无效样本，不用于性能结论。实验脚本移入 `.codex-fix/sleep-nav`，不作为通过的回归。所有日志与原安装包备份均在该目录。未清除实机数据或提交测试学习记录。


M0–M7已落地，M8综合验收继续，M9已获用户批准、实现并合并。整个目标尚未验收完成。DSH执行器未找到，无job ID；Codex实际实施与修正，gpt-6-astra实际设计和只读复审，不声称DS执行。

## 当前M9

批准原话：“批准 M9，按该范围实施与复测”。方案见TASKS.md第8节。快照`.codex-fix/motion-opt/20261029-m9`，baseline commit e59a55bc5d2d12b9d986d21b452aa0856f7f39c5，417个文件，1.58.6/2189。

只改MainActivity并新增MainDisplayCount：显示用Guard.blockedCount在application-context后台串行计算，一个active和一个最新pending；弱页面owner，生命周期epoch与请求sequence分离。allBlocked→runApply、Guard、Store/schema及原tick频率不改。结果只更新状态文字，首次统计中、错误保留旧值，不假装为0。

Astra第一轮发现慢任务被1秒tick永久淘汰，已修正；第二轮静态复审通过。实施与1.58.8/2191整合均通过MainCount32项（含真实Activity.recreate、1.5秒慢任务持续刷新、单worker/有界pending、应用context、暂停/销毁/旧结果、失败与真实0），两侧离线全套通过；页面12、导航18通过。最初离线运行缺失docs/examples/quiz-source.csv，是快照fixture遗漏；补齐受控fixture后重跑全套通过，不把第一次失败写成通过。

两应用文件及3个QA文件已合并root，写入前核对sha并备份；428个冻结文件除允许的MainActivity之外无漂移。证据root-merge.json/root-source-drift.json。未改Guard、Store/schema、allBlocked→runApply或守卫刷新频率。

PLR110/API36，同1.58.8/2191、三项动画1.0、逐步核实实际90Hz、固定54步各3轮：

| 指标 | 对照 | 候选 |
| --- | --- | --- |
| p95三轮 | 200/121/121ms | 26/26/150ms |
| p99三轮 | 250/250/200ms | 300/101/350ms |
| 长帧/总帧 | 96/299（32.11%） | 53/344（15.41%） |

只证明本次样本有改善且仍有尾帧，不能说所有卡顿消除。样本帧群不同，同时给绝对数量与比例，不仅选择更好看的数。原始gfxinfo、每步页面/实际刷新率和APK身份均保留。

成对22秒诊断追踪分别1698/1773个有效protobuf包，各仅剥除181字节CLI日志；无已知error/data_loss。对照UI blockedCount17次1693.791ms、最长367.279ms；候选该方法18次1511.702ms、最长208.555ms全部在afs-home-count线程，主线程无该方法标记。主线程render对照17次最长391.795ms，候选18次最长29.250ms；最慢render Running271.253/S120.266→Running28.693/S0.557ms。两边采样调用数不同，不拿总耗时相减当整体加速比。allBlocked最长25.683→26.091ms，继续原业务路径，本次不修改。

实体手机留在未插桩整合candidate1.58.8/2191；实体手机刷新率已恢复min=null、peak=165.0。没有清数据、提交测试学习记录、变更DO、提交Git或发布GitHub。M9机制和本批回归已完成，M8剩余矩阵与尾帧仍待完成，整体目标继续进行。

## M7已交付

7个源文件已安全合入root：ActionFeedback、ThemeStore、SubjectDeletion、MemoryActivity、QuizActivity、MemoActivity、DataManagementActivity。弹窗attach主题不占OnShowListener；按钮即时pressed/focus/disabled；Memory旧IO不更新新页、进度与方向按owner收尾；Memo AI保留发送确认/结果预览，关闭UI不伪称取消网络；Data已接受恢复queue/restart不被页面销毁吞掉，调度失败不永久busy。

Astra第二轮静态审查通过，并复核真实queue→销毁→调度失败和Memory重叠任务方向恢复测试。1.58.3整合：离线全套通过，Feedback76、RuntimeAcceptance40、MemoChecklist127、API12；长列表记忆300/题库320/历史300共27项通过。后者后台位置检查收起IME并明确ScrollView取得焦点，不代表已验证搜索框保持焦点的情况。

图片4096×3072使用实际硬件窗口截图验证遮挡/揭晓，隐藏resize后验证bitmap代次与新尺寸采样；单张3145728字节，8张25165824字节。20ms内存采样仅为观察最大值。API24静态玻璃回退6项、实机API36玻璃10项通过；nativeDockGpu和系统cross-window blur均启用，保存shader及无模糊回退截图。

同1.58.2/2185、PLR110、逐步核实实际90Hz、固定54步各三轮：p95 15/16/15→15/15/16ms；长帧71/1135（6.26%）→73/1130（6.46%）。未证明导航性能提升，不能用本批反馈修正宣称全面提速。

本批证据：`.codex-fix/motion-opt/20261029-m78/evidence`。phone-concurrent-latest-identity.json只读确认并行安装的1.58.6/2189与root APK SHA256相同且DEX含M7类/字段；这不等于对1.58.6所有并行功能做过全套验收。保留较新手机包，不降级追逐版本。

## M8诊断与未完成项

1.58.3诊断Perfetto原始8262408字节，剥离181字节CLI日志外壳后保留1977个完整protobuf包；无已知错误/data-loss统计。部分process.name为空，以afs方法标记关联主线程PID15518。SQL及原始结果均保留。

Main.render14次1091.747ms，其中blockedCount14次1003.914ms，最慢96.655ms（Running94.971ms）；typography最大1.239ms。迟开始帧窗口与render重合，同一帧多条重合不能当独立掉帧相加。尚未拆分blockedCount内部包查询/额度/规则读取各自成本；本次没有采到Freeze首次创建图标标记。M9只移动显示统计，不改变守卫判定。

1x/5x Motion各30、导航各14、系统0x策略2已在1.58.2整合通过；1.58.2另通过Render41、学习联动113、冻结10。尚需搜索框焦点＋IME恢复对照、锁屏等完整生命周期矩阵、Freeze首次图标细分、M9同条件性能与锁竞争检查。

实体手机force-stop后进程未消失，WARM/UNKNOWN采样不得记为冷启动。另建无DO自有AVD AFS_Motion_Cold_API24（5586），已取到一轮启动前无进程＋真实导航输入的样本，但后续轮次进程未退出，尚无有效三轮成对冷启动结论。首个onDraw和焦点/可点击条件就绪的onDraw是观测标记，不等同精确呈现时间或触摸延迟。未取得可交付前后录屏。

所有临时实体手机刷新率恢复min=null、peak=165.0，原模拟器三项动画偏好恢复null。未卸载/清除实体手机数据、未测试提交实体手机打卡/评分/奖励、未改DO授权，未发布GitHub。仅停止自有5584以启动自有5586，未操作其他任务的5580。

早期LongLists失败诊断的MemoryStore自动建计划曾将fixture写入自有模拟器记忆库，未能证明回到该批最初状态；实体手机未受影响。后续版本增加记忆文件、cache和completion偏好的备份还原，并把ScrollView.fling(0)改为DOWN/CANCEL停止惯性，排除搜索计数误含EditText。失败尝试不能算通过。

## 已完成M0–M6摘要

已统一MotionPolicy、取消整页切页截图与640ms假加载、去持续装饰帧、收敛导航/卡片取消和提交一次边界；M5–M6合并排版遍历、固定布局胶囊、冻结展开终态、有界后台图片采样和单次Memo分类读取。业务规则及schema不改。

M5–M6最终同1.58.1/2184/实际90Hz：p95 14/15/14→14/12/13ms，长帧66/1141→56/1137。最终对称API24诊断120笔记79.80→45.48ms、分类读取242→1；图片1800×1200构造6.181→0.0968ms、8.64→2.16MB。排版27.61→27.30ms未证明显著耗时收益，冻结布局14→13未称明显改善。完整旧证据保留在20261029-m56/evidence，上一版交接已归档到M9 evidence/previous-HANDOFF.md。


## M8新增验证与M10待审阅

搜索焦点＋IME对照实际完成：Memory300/Quiz320/History300，FocusLifecycle25项状态断言通过，但独立位置观测发现Quiz后台返回500→364。插桩日志证实PageScrollState恢复500后，旧搜索框caret的childRect(immediate=false)发起平滑滚动，8帧降至364；Memory保持500，viewport/内容高度不变。Astra已只读复核根因并给出局部保护设计，具体M10见TASKS第9节，已获用户批准，正在隔离快照实施。

FreshFreeze实机两次新建窗口8项通过，覆盖真实窗口focus/attach、hardware与图标绑定。此instrumentation采集trace虽为有效protobuf，但无afs方法标记，不能作为图标耗时归因。之后正常导航采集因手机已被并行升级1.58.9/2192而由版本守卫拒绝；保留新版，无降级操作。记录capture-fresh-nav.log。刷新率仍恢复null/165.0。

锁屏与窗口生命周期脚本已在自有模拟器通过33项；先前唤醒断言和平台取消消息时序断言失败均保留，不计通过。测试仅实际keyguard锁定时解锁，并等待平台ButtonHandler处理取消，不改产品。诊断APK均仅在忽略快照内，产品源码未作M10更改。


## 当前M10实施检查点

用户已批准。快照20261030-m10，baseline b82ebad55229f028749d42ec46022fe99cafc44f，434文件；仅implementation修改QuizActivity、PageScrollState并新增QuizBankScrollView，未合并root、未安装实体手机。

Astra首轮发现并已修正：实际搜索焦点变化应在super前解除保护；bank必须在改变page前先确认flushDraft成功，否则新类型转换可能在失败时触发。草稿写失败fixture6项通过，原页面、dirty和原root均保留。

首轮BankRestore26项通过，Memory与Quiz返回后均连续8帧500。扩展释放测试的重复原路径出现失败，尚阻断本批验收；不能以首轮通过代替最终结果。诊断首次失效点明确：捕获500，restore unchanged=true，但可见frame从(0,0-1080,1019)变为(0,63-1080,1019)，geometry判false清理保护。已排除将Memory的不同IME底部数据当Quiz原因；正核对内容origin及LAYOUT_FULLSCREEN系统栏覆盖语义，尚未改成忽略全部insets或放宽位置断言。证据bank-probe.txt，诊断日志只在隔离APK。

当前候选应用和设备扩展释放边界、真实IME变化、反复返回、配置重建及整合回归均待完成。保护实现不应误拦新输入、选择、可访问性或真正viewport变化。整个目标继续进行。


### M10最新检查点

当前implementation应用源：QuizActivity、PageScrollState、新增QuizBankScrollView；均未合并root。source已统一原文件换行，diff仅必要行。candidate APK已构建并仅装自有5586；诊断运行均用finally恢复candidate，原始失败日志保留。

验证：bank-draft-failure-device.log 6项通过，offline-candidate.log全套通过；bank-restore-device.log原路径26项通过；statusbar-no-ime-after-device.log 31项通过（明确IME先收起，只测状态栏覆盖）。此纯覆盖控制记录origin[0,0]不变、viewport1080×1794不变、可见top0→63、bottom1794不变，窄化后的保护保持，不能与IME仍打开、额外键盘布局变化的失败控制混为同一条件。

当前仍有失败：bank-release-after-overlay-device.log原路径位置断言曾失败；ordered-bank-1-device.log则是在默认返回已经保持500后，release夹具的重复旧caret断言失败。bank-ordered-trace.txt同PID6915确认实际返回几何等价、拒绝旧caret；其后GlobalLayout清理，下一次arm已见bottom956而此前1019。尚需补清理当时完整几何与交互链，不能据此宣布所有失败仅是夹具问题。Astra正在只读复审最新归一化和测试条件，没有M10最终通过。

接续入口：implementation/dpc/test/device/BankRestoreDeviceTest.java（默认IME原路径＋释放边界），StatusBarRestoreDeviceTest.java（纯顶部覆盖），BankDraftFailureDeviceTest.java（失败保存）。diagnostic目录为最新候选加AFSBankTrace的只读插桩版本；其APK为evidence/ordered-diagnostic.apk，产品candidate为evidence/candidate.apk。诊断日志含滚动/几何，不含搜索文本内容。后续测试必须finally还原产品candidate，并恢复fixture文件、cache、completion偏好。

已把通过的M8 LifecycleWindow33项QA三个文件复制到root便于复现；这不代表M10应用代码合并。整体goal继续进行，不作complete/blocked/paused变更。

## 2026-10-30：打卡百分比一位小数、额度条去字、权限先放开、额度到点就请出去

基准工作区包含此前未提交改动，本轮未创建提交。版本 1.58.12 / 2195，APK SHA256 `13e16fa8e0b855d7ae6915bca0922ae3f7376b01604d28b46b7c32318863c3cf`。

- 打卡页（`CheckinActivity`）：完成度圆环与「已 x / y 单位 · 百分比」改为一位小数，新增纯函数 `PercentText`（`of`/`percent`，除零、负数、NaN 按 0.0，超目标保留真实值 133.3），弧长按真实比例、仍封顶 100%。
- 冻结页使用限额（`FreezeBoardActivity`）：删掉进度条上方那行「已用 x / y 分钟 · 剩余 z 分钟」，只留进度条；读数写进 `contentDescription`，条本身可点（每日限额进 `DailyQuotaActivity`，旧全天额度进 `usageEditor`）。原 `dailyCounters`/`legacyCounters`/`quotaBars` 三张表合并为 `dailyBars`/`legacyBars`（键为 `UsageQuotaProgress`）。暂不计时的条改为中性灰不确定状态，不再红得像「已用爆」。
- 使用情况权限先放开：`FreezeBoardActivity.usageEditor` 不再被授权对话框拦住（未授权时给「去授权」按钮和说明）；`DailyQuotaStore.save` 不再因为启用而要求权限。未授权时 `AppUsageQuota.exceeded`、`DailyQuotaStore.exceeded` 一律返回 false —— 额度只保存、不计时、不冻结，授权后同一节拍恢复。已授权但事件不可读、用量损坏、写盘失败仍保护性冻结。`UsageQuotaProgress` 与 `DailyQuotaStore.description`、`AppUsageQuota.status` 的文案同步改为「未授予使用情况权限，暂不计时」。
- 额度用尽立即生效：`setPackagesSuspended` 只挡下一次启动，前台实例照样能刷。`GuardService` 的 5 秒额度节拍在冻结之后追加 `Guard.kickQuotaExceeded`：用 `AppUsageQuota.foreground`（使用记录里最后一段仍开着的前台区间）判当前应用，命中原因 4／5 就以设备所有者身份启动新增的 `QuotaBlockedActivity`（`FLAG_ACTIVITY_NEW_TASK|CLEAR_TOP|SINGLE_TOP`，manifest 里 `excludeFromRecents`+`singleTop`）。提示页显示应用名、当天用量、零点重置，返回键与「回到桌面」都回桌面，额度恢复后自己退场；灭屏不抢前台，同一应用 8 秒内只拉一次。

验证（本机）：
- `bash dpc/test/run.sh`：全部通过（含新增 `PercentTextTest` 13 项；GuardTest 207 PASS / 0 FAIL）。
- `AFS_PYTHON=<bundled python> bash dpc/build.sh`：构建成功，`aapt2 dump badging` 确认 1.58.12 / 2195；dex 内含 `QuotaBlockedActivity`、`PercentText`、`kickQuotaExceeded`、`foreground`。Windows 自带 `python.exe` 是商店占位程序，必须用真实解释器。
- 虚拟设备 AFS_Test_API34（Android 14，已是 Device Owner，root adb）实机验证，截图在 `.codex-fix/quota-bars-15812/`：
  - 无使用情况权限：冻结页额度条为中性灰不确定状态、条上无文字（`freeze-quota-bar-no-permission.png`）。
  - 授权 + 12/30 分钟：蓝色进度条约 40%（`freeze-quota-bar-counting.png`）。
  - 31.7/30 分钟：整条变红、应用格显示「每日限额用尽 · 30分/日」（`freeze-quota-bar-exhausted.png`）。
  - 直接把 `QuotaBlockedActivity` 拉起来：卡片、应用名、「全天限额 · 已用 31.7 / 30 分钟 · 剩余 0.0 分钟」、回到桌面按钮（`quota-blocked-page.png`）。
  - 端到端：Chrome 前台 + 额度 32 分钟、已用 31.7 分钟，`am start-foreground-service` 起守卫后约 35 秒，`topResumedActivity` 从 `com.android.chrome/ChromeTabbedActivity` 变成 `com.afs.guard/.QuotaBlockedActivity`，页面显示「已用 32.0 / 32 分钟」（`quota-kick-from-chrome.png`）。证明设备所有者后台拉起这条路在 API 34 上成立（AOSP `ActivityStarter`/`BackgroundActivityStartController` 对 device owner 有明确豁免）。
- 设备测试脚本已按新规则同步但**未在真机上跑**：`DailyQuotaDeviceTest`（权限丢失改为「暂停计时、不冻结」，恢复权限后重新超额；`dailyCounters` 改为 `dailyBars` 并按 View 树找 `FreezeTimelineView`）、`LearningLinkDeviceTest`（撤权后 `blockReasonNow==0`，恢复后回到 4）。两者已用 `javac --release 8` 对 `build/classes.jar` 编译通过。

未验证／限制：实体手机未连接，真机未安装；真机上「额度到点请出去」还需确认 ColorOS 是否保留 AOSP 的 device-owner 后台启动豁免，以及被冻结应用正处前台时系统会不会另外弹 `ActionDisabledByAdminDialog`。虚拟设备测试写入的额度配置已恢复为 `{"enabled":false,"groups":[]}`，Chrome 已解冻，`GET_USAGE_STATS` 已恢复默认，模拟器已关闭。

### 真机复测（PLR110 / Android 16，2026-10-30 19:45–19:48）

`adb install -r` 覆盖安装 1.58.12 / 2195，`lastUpdateTime=19:45:13`，数据保留（守卫页仍显示「应用 35 个 · 冻结 18 个 · 关键应用 2 个」）。过程中发现并修正一处回归：

- 第一次真机验证暴露「条和格子分家」：删掉条上方的文字后，9 条额度条挤成一堆、9 个应用格另起一堆，看不出谁是谁。改为 `quotaRows` 里逐条「应用格 → 它自己的条」，共享格子只在第一个成员下面显示一条（`FreezeBoardActivity.quotaRows`）。重新构建安装后复测通过：每个格子下面紧跟自己的条，DroidDeck（已用尽）的条是红的，其余是浅灰空条。
- 真机截图：`.codex-fix/quota-bars-15812/phone-freeze-quota-bars.png`（条与格子一一对应）、`phone-checkin-decimal.png`（打卡页「已 6 / 1000 天 · 0.6%」圆环也是 0.6%，以前会显示 0%）、`phone-main-1.58.12.png`（1.58.12 运行中，数据未变）。
- `GET_USAGE_STATS` 真机本来就是 allow，未改权限状态；未在真机新增/修改额度、未改打卡与冻结规则，只做只读浏览。
- 未验证：真机上「额度到点当场请出去」需要真让某只应用跑到额度用尽（会打断用户使用），本轮只在虚拟设备上端到端验证过；真机 ColorOS/AOSP 的 device-owner 后台启动豁免仍待实际触发确认。
- 本轮最终 APK SHA256 换成上行的 `04aa0e89…`（含条与格子对齐的修正）；虚拟设备那三张截图是修正前布局的取值证据，布局以真机截图为准。

### 追加修正（19:53）：时段格子里只列有额度的那几行

真机上「冻结时段 / 14 个应用」这类格子会把成员再整行列一遍，而其中大多数应用没有时间限额，行是多余的。`FreezeBoardActivity.quotaRows` 现在先算这家应用有没有额度：没有就 `continue`（格子里已经画过），共享格子只在第一个成员处占一行。复测见 `.codex-fix/quota-bars-15812/phone-slot-only-quota-rows.png`：8 个应用的时段格子里只有 MusicFree（时段额度 120分/日）多一行并带条，其余 7 个只留在图标格里。仍保留的行为：有额度的应用会在格子里出现一次、下面再出现一次带条的行（行负责给条一个可读的名字和冻结原因）。

### 追加修正（19:59）：管理限额页放开修改时间

用户要求「管理限额的使用限额独立共享放开权限」。该页当时唯一还拦人的是 21:00–21:59 的修改窗口（使用情况权限那一道在上一轮已放开）。`DailyQuotaData` 新增 `EDIT_WINDOW=false`：`editable()` 恒真、`requireEdit()` 不抛，窗口逻辑与 `nextEdit` 保留，改回 true 即恢复。`DailyQuotaActivity` 顶部文案改成「随时可修改 · 当天已用时间保留」，控件不再置灰；`allowed()` 的提示改成中性一句，仅在窗口恢复时才会用到。

真机 19:59 实测（旧窗口之外）：页面不再是「设置已锁定 · 下次开放 10/30 21:00」，出现「随时可修改」，「＋ 添加限额格子」「合并为共享格子」均可点；点「添加限额格子」直接弹出名称／分钟／选择应用对话框，取消后仍是「尚未设置每日限额」，没有写入任何数据。截图 `.codex-fix/quota-bars-15812/phone-manage-editable-anytime.png`、`phone-manage-add-dialog.png`。

测试同步：`DailyQuotaTest` 改成「任意小时可编辑、write 不再被拒、nextEdit 仍可计算」；`DailyQuotaDeviceTest` 改成校验可编辑并写入成功。离线回归全过（Daily independent/shared quota 33 项）。APK SHA256 `0c11c94c…c6`。代价：额度用爆后可以直接调大——这是放开窗口换来的。

### 追加（20:14）：删掉合并／拆分，共享改成“钩多个应用”

按要求移除管理限额页的「合并为共享格子」「拆分为独立格子」（含 `merge()`／`split()`），成员只在「修改应用和时长 → 选择应用」里勾选：勾一个＝单独额度，勾多个＝共用一份。文案去掉了“独立／共享”，冻结页入口改为「管理限额 ›」，多成员格默认名「共用额度」。数据模型没动，历史共享格照常计时/冻结。验证：离线回归全过（Daily independent/shared quota 33 项），真机 1.58.12 覆盖安装后管理限额页只剩「启用每日限额 / 使用情况访问权限 / ＋ 添加限额格子」，截图 `.codex-fix/quota-bars-15812/phone-manage-no-merge-split.png`；APK SHA256 `a5682b5e…e132`。

### 方案 A 实施（20:37）：使用限额＝一行一个格子 + 旧额度迁移

- 冻结页 `usageCell/quotaRows` 重写：一行一个额度卡（图标/名称/已用·剩余/条，整卡可点），点卡进 `quotaEditor`（名称、分钟、勾选成员；勾多个即共用），长按 `quotaMenu`（修改 / 并到另一个额度… / 删除）。时段卡片复用同一张卡，只列该时段有成员的格子。
- 新增 `DailyQuotaData.mergeInto/without`（纯函数，`DailyQuotaTest` 加 5 项），合并分钟取小、成员去重、账本不动。
- 新增 `DailyQuotaStore.migrateLegacy`：把旧 `AppUsageQuota`（一只应用一份、不能共享）在 Application 启动时并成单成员格子，今天已用按 `AppUsageQuota.used` 结算写入账本，清空旧表并 `enabled=true`；只在有使用情况权限时迁移，迁移前数据留在 `*_before_migration` 键里。
- 真机（PLR110）覆盖安装 1.58.12 / 2195 后：9 个旧额度已迁移成 9 张额度卡（DroidDeck 已用 49.4/30 分钟、条是红的，其余 0/30），点卡弹出「修改额度」（名称/分钟/成员/选择应用/取消·保存），长按弹出「修改成员和分钟数 / 并到另一个额度… / 删除这个额度」。截图 `.codex-fix/quota-bars-15812/phone-quota-cells-migrated.png`、`phone-quota-editor.png`、`phone-quota-longpress-menu.png`。
- 未在真机执行写入型动作（没真的合并或删除用户的额度，避免破坏真实配置）：合并/删除只由离线断言（`mergeInto`、`without`）和代码路径覆盖，需要一次真机点击确认的话我可以拿两个游戏额度做一次合并再还原。
- 离线回归：Daily independent/shared quota 38 项、其余全部通过。APK SHA256 `0d75afb4…4786`。

### 追加（20:52）：成员图标全部展示 + 单独/共享 + 二级菜单

- `MemberIcons`（新文件）：自绘成员图标行，20dp、按宽度自动换行，全部成员都画出来，删掉「+N」截断；`quotaCard` 布局改为名称 → 图标行 → 已用/剩余 → 条。
- `quotaEditor` 增加「单独 / 共享」分段选择：单独＝单选应用（切换时只保留第一只），共享＝多选应用，保存前校验“单独额度只能放一只应用”。
- 新增 `quotaAddMenu`：使用限额右上角 ⋯ 打开二级菜单（新建单独额度 / 新建共享额度 / 管理额度），每行彩色图标 + 标题 + 副标题 + 箭头；页面上不再直接摆新建按钮。
- 真机 1.58.12 / 2195 覆盖安装验证：共享格子（8 只应用）把 8 个图标一行画全；⋯ 菜单三行样式正常；点「新建共享额度」直接打开带“共享”选中的额度对话框。截图 `.codex-fix/quota-bars-15812/phone-quota-icons-all.png`、`phone-quota-menu-sheet.png`、`phone-quota-shared-editor.png`。
- 离线回归全过（Daily independent/shared quota 38 项）。APK SHA256 `ffb561ce…e451`。

### 追加（20:58）：成员图标可拖拽迁移 + 共享格子标题

- `MemberIcons` 换成 `MemberStrip`（流式子 View 布局，22dp 自动换行）：每枚成员图标可单独长按拖拽，payload 复用冻结页的 `freeze-app`；额度卡本身成为拖放目标，悬停高亮，松手调用 `DailyQuotaData.moveInto` 完成迁移（原格子搬空的自动删除），同格内拖放只提示“已经在这个额度里”。
- 多成员额度卡标题固定「共享格子」，单成员仍显示应用名；编辑对话框里的名称字段保留。
- 迁移逻辑抽成 `DailyQuotaData.moveInto` 纯函数，`DailyQuotaTest` 加 5 项（迁移成功、源格清空删除、重复迁移 no-op、目标不存在拒绝、目标保留两只应用）。
- 真机 1.58.12 / 2195：长按共享格子里 Edge 图标再松手，卡片高亮后弹出「这只应用已经在这个额度里」，说明拖拽→落点→迁移这条链路在真机上通；跨格迁移未在真机执行（会改动真实额度，且 adb 无法合成“长按后拖动”的手势），由离线断言覆盖。截图 `.codex-fix/quota-bars-15812/phone-shared-title.png`、`phone-member-drag-drop.png`。
- 离线回归：Daily independent/shared quota 43 项通过，其余全套 207 PASS。APK SHA256 `96d56545…891fa`。

### 追加（21:08）：成员图标 22dp → 30dp

`MemberStrip` 图标 22dp/间距 6dp 改成 30dp/间距 6dp（圆角 8dp），八只成员仍是一行；长按拖拽的目标随之变大。真机核对：`.codex-fix/quota-bars-15812/phone-quota-icons-30dp.png`，1.58.12 / 2195 覆盖安装，SHA256 `1f9daeb8…0800e`；离线回归 43 + 207 项全过。

### 追加（21:13）：应用库拆成「冻结时段 / 时间限额」两页

`buildLibrary` 增加页签（`slotTab/quotaTab` + `libraryTab`）：冻结页沿用原状态文案，限额页显示「未限额 / N 分钟/日 / 共享格子 · N 分钟/日」。两页共用清单与拖拽载荷，拖拽悬停另一页 0.35 秒自动切页（`hoverTab`），切页只 `updateLibraryApp` 改文字、不重建列表，所以拖拽不中断。真机 1.58.12 / 2195 两页切换核对通过，截图 `.codex-fix/quota-bars-15812/phone-library-tabs-{frozen,quota}.png`；离线 43 + 207 项全过，APK SHA256 `cce2647e…16f4`。

### 追加（21:20）：应用库两页各自过滤

`renderLibrary` 按页签重铺：冻结页 `libraryVisible` 只认“没有时段绑定”的待安排应用，限额页只认 `DailyQuotaStore.group(pkg)==null` 的未限额应用；页头数量随过滤变化（真机 73 → 冻结 47 / 限额 62）。切页重铺列表，懒加载游标按新列表重算；系统级拖拽不因重铺中断。真机 1.58.12 / 2195 两页核对通过，截图 `.codex-fix/quota-bars-15812/phone-library-filtered-{frozen,quota}.png`；离线 43 + 207 项全过，APK SHA256 `bd981882…0f21`。

### 追加（21:32）：额度修改权限每晚 22:00–23:00 自动开放

按用户要求把额度配置权限改成夜间自动开放一档：`DailyQuotaData.EDIT_WINDOW=true`、`WINDOW_HOUR=22`（原 21 点档位系历史设计，本次按“10 点到 11 点”改为 22:00–23:00），`nextEdit` 与提示语同步；冻结页的 quotaEditor / moveIntoGroup / confirmRemove / confirmMerge 在窗口外直接 toast「每日限额只在 22:00–23:00 可改」，不弹窗、不写盘。删掉上一版临时加的权限横幅。

真机（21:33，窗口外）实测：点「新建单独额度」弹出该提示且没有对话框；管理限额页显示「设置已锁定 · 下次开放 10-30 22:00」。截图 `.codex-fix/quota-bars-15812/phone-quota-locked-toast.png`、`phone-quota-next-window.png`。离线断言改为 22:00/22:59 可改、21:59/23:00/12:00 锁定且 `requireEdit` 抛错；设备断言按当前小时分支为“窗口内可写 / 窗口外拒绝”。Daily independent/shared quota 45 项、其余 207 PASS。APK SHA256 `133ab3c1…958b`。

### 追加（21:37）：关键应用名单重做

`keyApps()` 重写：30dp 图标 + 名称 + 状态行（时段/全天/额度/共享格子/当前冻结原因）+ 右侧勾选框；顶部搜索框（label 或包名子串）与「已选 N / 总数」，底部「全选当前 / 清空」；保存逻辑与候选集（规则里的应用 + 额度里的应用）保持不变。真机 1.58.12 / 2195 打开核对：36 个候选、已选 2，状态行正确（例如「全天 · 共享格子 60 分钟/日 · 每日限额用尽」）。截图 `.codex-fix/quota-bars-15812/phone-key-apps-dialog.png`；未保存任何勾选改动。离线 43→45 项与 207 PASS 全过，APK SHA256 `13e16fa8…c3cf`。搜索框的过滤逻辑是标准 `TextWatcher`，真机上 adb 合成输入没打进对话框，需手指敲一下确认。

## 2026-10-31：1.59.0 工具箱重做 + 设置页 + 限额重置时刻可配

版本 1.59.0 / 2196，SHA256 `e1de99b8…0801`，包 `afs-guard-1.59.0-toolbox-settings.apk`。

- 限额日界抽成 `DayBoundary`（默认 0 点，与旧的 `set(HOUR_OF_DAY,0)` 逐毫秒一致）；`DailyQuotaData`、`DailyQuotaStore`、`AppUsageQuota.spans` 全部改走它，旧账本不清空；设置页可选 0–23 时。
- `ToolboxActivity` 重写：计时器/抽签/文本下线，番茄钟（DO 下 LockTask 真锁屏、长按放弃）、正念空间、未来倒计时上线；计算器/单位/日期/PDF/图片保留为「实用工具」。
- 新增 `SettingsActivity`（外观、语言、重置时刻、权限体检、检查更新、隐私）、`Lang`（底栏 + 设置页双语，其余页面仍中文）、`UpdateCheck`（版本比较；更新源留空时如实报未配置）。
- 离线：`dpc/test/run.sh` 全过，新增 DayBoundaryTest 17 / FocusPlanTest 43 / UpdateCheckTest 18，GuardTest 仍 207 PASS。
- 未做：真机安装与 LockTask 实测（本轮无设备连接）；余下 11 项见 TASKS.md 第 11 节。

## 2026-10-31（二）：1.60.0 打卡日历 + 日记 + 成就

版本 1.60.0 / 2197，SHA256 `73de2713…7058`，包 `afs-guard-1.60.0-calendar-journal-achievements.apk`。

- `CalendarData`（新，纯 java.util，无 Android 依赖）：日期换算用 Howard Hinnant 公历日序号，
  不碰 Calendar 时区，连续天数不会被夏令时算断；按日聚合 distinct goalId；满勤 = 当天目标数 ≥ 当前目标数。
- `JournalStore`（新）：独立 SharedPreferences(`afs_journal`)，**不进 study.json** —— 日记是长文本，
  混进账本会让同步冲突变成整本覆盖。空文本 = 删除。
- `Achievement`（新）：10 枚成就全部由 `CalendarData.Stats` 现算，不落"已解锁"标记，删记录后不会出现矛盾状态。
- `CalendarActivity`（新）：月历格子（满勤实心/部分浅色/今天描边/日记点）、翻月、当天明细弹窗、月度小结、成就墙。
- 入口：打卡页顶栏「日历」；设置页「打卡 → 打卡日记（开关）/ 打卡日历」。
- 离线：新增 `CalendarDataTest` 51 项，`dpc/test/run.sh` 全绿，GuardTest 207 PASS 不变。
- 未做：真机安装与交互实测（无设备）；日历只读账本，不写打卡数据。

## 2026-10-31（三）：1.61.0 全量英文化 + 删五个工具 + 番茄钟去逃生口

版本 1.61.0 / 2198，SHA256 `a3b0572d…016c`，包 `afs-guard-1.61.0-full-i18n.apk`。

- **全量英文**：1875 条中文字面量全部包 `T.s()/T.f()`，`assets/i18n_en.txt` 1880 行，
  `tools/i18n.py check` 覆盖率 100%、占位符错误 0。语言开关（设置 → 界面语言）现在
  影响整个 App，切完 `recreate()` 即时生效。
- **翻译表放 assets 不放 res**：离线回归直接用 javac 编译源码，没有 aapt2 生成的 R 类。
- **四个静默失败点已修**：值里换行没转义（记录被劈两行）、`#` 开头文案被当注释、
  空串与 `\e` 混淆、占位符校验把 `90% and` 误读成 `%a`。前三个任意一个都会让英文模式
  悄悄显示中文，且不报错 —— 这是这个方案最容易踩的坑。
- **新增 TranslationTest**（3771 断言，`dpc/test/run.sh` 已挂上）：解析真实翻译表、
  转义、`\e`、`#` 键、坏行容错。全套回归 0 失败，GuardTest 207 PASS。
- **删掉五个实用工具**：ToolkitActivity / ToolMath / ToolFiles / Toolbox 及两个测试已删除，
  清单与首页磁贴同步。工具箱现在只有番茄钟、正念空间、未来倒计时。
- **番茄钟去逃生口**：长按放弃的整段代码删除，专注期唯一出口是时间走完。非 DO 环境拦不住
  Home，界面直说。
- 未做：真机安装与英文模式逐屏核对（本轮无设备）。拼接处的空格/语序是唯一没测试覆盖的风险。

## 2026-10-31（四）：1.62.1 真机实测 —— 番茄钟锁定成立，英文模式补齐

版本 1.62.1 / 2201，SHA256 `b84c720d…76a3`，包 `afs-guard-1.62.1-i18n-real-device.apk`。
设备 PLR110 / Android 14 / DO 在位，**本次为真机实测，不是仅离线回归**。

### 番茄钟 LockTask（1.61 遗留的未验证项）

- 开始专注后 `mLockTaskModeState=LOCKED`；返回、Home、最近任务三键全部无效。
- 用临时 1 分钟档测得：计时结束自动 `stopLockTask()` → `NONE`，Home 恢复。
  测试档已撤销，正式包预设仍是 15/25/45/50。
- **强停应用会重启并重新进入锁定**；唯一硬出口是**重启手机**（锁不跨重启）。
  这是「不要逃生出口」的直接代价，必须让用户知道。

### 英文模式：1.61 报的 100% 是假的

工具跳过规则太宽（往前看 80 字符），一处 `.equals(` 会连累同行的真文案。
改成「跳过的调用必须没有闭合括号」后，多扫出 320 处未包裹，现已全部补齐，
`tools/i18n.py check` = 2099/2099，占位符 0 错。

真机暴露并修掉的问题：
1. `Arrays.asList("正确","对",…)` 这类**解析用 token 被翻译** → 英文下导中文题库会失败。
2. 单字碎片「日」被译成空串 → 日历星期表头**少了周日**；「月/日/年」拼接 → 时间显示「10 23」。
3. 日期 `Locale` 写死 CHINA → 格式翻了、星期还是「周六」。新增 `T.locale()`。
4. 磁贴副标题英文超长被静默裁断（`·` 结尾）。改 `ellipsize=END` + 缩短文案。

### 工具链事故（已修）

`io.open(..., 'w', newline='\\n')` 参数写错时文件**已先被截断**才抛异常 → `tools/i18n.py` 被清零。
已按 `assets/i18n_en.txt` 现有格式重写，并加了「读入→写出逐字节一致」的往返校验后才继续用。

回归：`dpc/test/run.sh` 0 失败，`TranslationTest` 4253 断言，GuardTest 207 PASS。
