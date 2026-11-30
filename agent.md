# AI 调整协议（手机端）

本文件是任何 AI / Agent 修改 AwayFromShorts 手机端屏蔽设置前的强制入口。

适用目录：`D:\空间\afs-build`

## 什么时候必须先读

只要准备做下面任一“写操作”，先完整读本文件：

- 修改冻结时段、冻结应用、时间限额、网站额度、临时赦免、禁忌卡、总开关；
- 修改全局按星期停用、白名单 / 黑名单、学习联动、断网规则；
- 通过 UI、adb、文件、脚本、云端配置、规则备份等任何通道写入；
- 导入、恢复、合并配置。

只读查询、看日志、看统计、导出备份、预览，不计数。

## 改之前

1. 读本文件。
2. 读 `ai-adjustments.json` 的当前计数。
3. 确认这是真实写操作，不是空操作、预览或试运行。

## 改之后

只要配置实际发生变化（不是 no-op），立即运行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File "D:\空间\afs-build\tools\ai-adjust.ps1" -Source "AI/Codex" -Summary "一句话说明改了什么"
```

脚本会：

- 把 `ai-adjustments.json` 的本周次数、今日次数加 1；
- 更新最近一次时间、来源和说明；
- 往 `ai-adjustments.log.jsonl` 追加一行明细；
- 输出 `AI 调整计数：本周 N 次 · 今日 M 次`。

规则：

- 一次真实写操作只加 1 次；同一操作分多步执行也只加 1 次。
- 计数按自然周累计，每周日 00:00 清零重新累计；周六结束后进入新的一周。
- 写完又回滚，回滚本身不再加次数，在 `Summary` 里注明“已回滚”。
- 脚本失败时不要静默跳过：在回复里报告失败，并手动在日志追加一行。

## 不要做

- 不要因为读文件、看状态、导出、预览而加次数。
- 不要重置、删除、伪造计数，除非用户明确要求。
- 不要把这里的计数和 App 设置页的“AI/外部调整”混为一谈：设置页那个计数在 App 的 SharedPreferences 里，现在覆盖所有受保护配置的外部写入口（运维指令、云端配置、规则备份、shell 外部关闭总开关）；UI 内部操作、代码升级、安装和预览不计。本文件仍是给外部 AI 用的文件计数。

## 查看当前计数

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File "D:\空间\afs-build\tools\ai-adjust.ps1" -ReadOnly
```

## AI 改手机端屏蔽配置的唯一入口（2026-11-28 起）

AI / Agent 通过 adb 修改手机端屏蔽配置时，必须走 App 内的审计入口，否则不会计数、也不会触发禁忌惩罚：

```
adb shell content call --uri content://com.afs.guard.ai/ --method apply --arg '{"note":"AI/Codex：一句话说明","set":{"afs_time_window":{"start":480,"end":600}}}'
```

- 补丁格式：`set` 写入、`remove` 删除；值支持布尔、整数、字符串、字符串数组（字符串集合）。
- 只能写 ProtectedConfig 白名单里的文件与键；运行流水、主题、学习进度会被拒绝。
- 配置真的变化才计 1 次，并按当前禁忌卡设置延长冻结、扣减时间限额；同值重写返回 NOOP，不计数。
- 查看计数：`--method stats`，返回 week / week_start / today / total / last_source / last_at。
- `week` 是本周次数，每周日 00:00 清零；`total` 为兼容旧调用保留，当前同样返回本周次数。
- 总开关仍用 `com.afs.guard.MASTER_OFF` 广播（带 confirm=FORCE_MASTER_OFF）。
## 2026-11-28 补充

- 协议文本已内置到 APK：`dpc/assets/ai_protocol.txt`，App 内可在 设置 → AI 调整协议 直接查看，AI/外部调整统计弹窗里也有「查看协议」。
- 局域网额度同步（`LanQuota.apply`）也走统一审计：分钟数、绑定或开关真的变化时计 1 次并触发禁忌惩罚。
- 计数判定的唯一依据仍是 `ProtectedConfig` 快照：只读、预览、同值重写、代码升级和安装都不计。

## 2026-11-28 云配置字段：禁忌卡

- 手机上传到 Hub 的 `phone.config.taboo` 固定四个字段：`items`（禁忌项数组）、`penalty_min`（1~1440，默认 30）、`penalty_freeze`（布尔）、`penalty_quota`（布尔）。
- 手机端唯一真相源是 `TabooStore`，认领惩罚 `TabooPenalty` 与打卡页设置都读写它；禁止再直接改 `afs_taboo`。
- 电脑端读取走 `src/phone-taboo.ps1`，缓存文件 `phone-taboo.cache.json`，WebUI 接口 `GET/POST /api/phone-taboo`。
- 电脑端写入只改这四个字段，并把 `phone.hash` 置空；手机下一次 Hub 同步按“云端配置”来源导入，算 1 次外部调整并触发 1 次禁忌惩罚。
- 认领流水、罚时计划、当日待办、运行状态不同步，也不计入配置指纹。
- 修改这四个字段属于受保护配置；用文件或脚本直改照样要按本文档计数，走 App 内审计入口则由 App 自己计数。
