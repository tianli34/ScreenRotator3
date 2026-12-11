# 上线前最终测试报告 — 屏幕旋转 1.0（versionCode 2）

- **测试时间**：2026-12-11 11:39–12:05
- **被测包**：`app-release.apk`（4.5 MB），versionName `1.0` / versionCode 2 / minSdk 31 / targetSdk 36
- **签名**：正式签名 `CN=ScreenRotator Upload Key`，SHA-256 `f62a9d2c…e0cb`（`apksigner verify` 通过）
- **设备**：Redmi 23049RAD8C，Android 15（SDK 35），HyperOS V816，1080×2400 @440dpi
- **方式**：release 包真机安装（含一次**全新卸载重装**）+ adb 操作 + 截图 / `uiautomator` / `dumpsys` / `logcat` 交叉核对

---

## 一、总体结论

**可以上线。** 核心功能、权限链路、三个系统入口（通知条 / 悬浮球 / 磁贴）、主题与语言全部真机跑通，无崩溃、无 ANR、无窗口泄漏。

本次发现并修复 **1 个 P1**（横屏布局溢出，上一提交引入的回归），修复后已复验。
另有 3 条**遗留 P2/P3 与文档偏差**，均不阻断上线，见第四节。

| 级别 | 数量 | 说明 |
|---|---|---|
| P1 | 1 | 横屏第二排卡片掉出屏幕 —— **已修复并复验** |
| P2 | 2 | 通知折叠态无标题、竖屏底部大片空白 |
| P3 / 文档 | 3 | 本机授权落点与 README 描述不符、划卡释放未自动化验证、lint 两条非阻断 error |

---

## 二、P1（已修复）

### 横屏下四张方向卡被量成正方形，第二排整排掉出屏幕

**现象**：锁定横屏后，右侧 2×2 网格只露出第一排，第二排（横屏 / 反向横屏）被屏幕下沿切掉，必须滚动才能点到——而横屏正是用户为了选方向才打开的那一屏。README 承诺的「五张卡片一屏全见，不需要滚动」不成立。

**证据**：`T2_land.png`（修复前，`scrollable=true`）、对照组 `..\qa-1210\11_landscape_s.jpg`（12-10 旧包同场景一屏放下）。

**根因**：`ModeCardView.onMeasure` 用「本轮 heightMeasureSpec 不是 EXACTLY 就按宽度量成正方形」判断方形卡。横屏外层同样是 `ScrollView`，首轮以 `UNSPECIFIED` 测量，`match_parent` 的卡拿到的也是 `UNSPECIFIED` → 四张卡全被量成正方形（宽 ~700px 见方），内容总高从屏幕高一路涨到「两排正方形 + 表头」，`fillViewport` 于是不再重测。上一提交 `283a57b` 新增方形逻辑时只考虑了竖屏。

**修复**（`ModeCardView.kt`，`onMeasure`）：判据改为「布局里声明的 `layout_height` 是否为 `wrap_content`」，与测量轮次解耦：

```kotlin
val heightDeclaredByContent = layoutParams?.height == LayoutParams.WRAP_CONTENT
val square = !wide && !tall && heightDeclaredByContent &&
    MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY
```

**复验**：`T3_land_fix.png` —— 自动竖条 + 2×2 全部在一屏内，`scrollable` 计数 0；横屏下五张卡的可点区域 `[177,276][2334,1047]` 全部落在 1080 高之内。1.3 倍字号下同样一屏放下（`T38_font13_land.png`）。

---

## 三、通过清单

| 项目 | 结果 | 证据 |
|---|---|---|
| 全新安装首启 | 无崩溃；自动弹出面板，含「缺少悬浮窗权限 / 去授权」 | `T41_fresh.png` |
| 打开即补锁 | 强杀进程后重启，偏好方向自动重建悬浮窗，芯片「竖屏 · 已锁定」 | `T1_cold.png` |
| 五方向切换 | 竖屏 0° / 横屏 90° / 反向竖屏 180° / 反向横屏 270° / 自动释放，`cur=` 与芯片文案逐一吻合 | `T2/T4/T5/T6` |
| 自动模式释放 | 悬浮窗窗口数归 0、`ServiceRecord` 归 0、芯片「跟随系统」 | dumpsys 核对 |
| 跨应用守得住 | 锁横屏后打开 Chrome，以 2400×1080 正常排版显示，无拉伸 | `T37_chrome.png` |
| 缺权限二次引导 | 热启动不重复弹面板；芯片「竖屏 · 未生效，点此授权」且 `clickable=true`、`content-desc=缺少悬浮窗权限，点按打开设置`；点芯片弹出面板 | `T30_noperm_hot.xml` |
| 设置面板下拉收回 | 表头下拖 630px 后面板关闭，无残留位移，可正常重开 | `T9_after_drag` |
| 横屏面板滚动 | `MaxHeightScrollView` 内滚动后「外观 / 语言」可见 | `T17_sheet_scrolled.xml` |
| 深色主题 | 整屏转深色，对比度正常，toast「主题：深色」 | `T10_dark.png` |
| 英文界面 | 文案完整（含 Reverse landscape / Reverse portrait），无截断 | `T11_en.png` |
| 1.3 倍字号 | 竖屏、横屏文字均不截断，卡片仍正方形 | `T38/T39` |
| 通知栏控制条 | 开启后前台服务 + RemoteViews 五键；五个按钮 `content-desc` 齐全；点「横屏」立即转屏且悬浮窗持有 | `T13_strip.jpg`、`T15_shade.xml` |
| 关闭控制条 | 服务不退出（仍在锁向），通知降级为纯文本：`contentView=null`、无 actions | `dumpsys notification` |
| 悬浮球 | 开球后窗口出现；罗盘四向映射实测正确（上=竖屏 / 下=反向竖屏 / 左=横屏 / 右=反向横屏 / 中心=自动）；拖动换位后吸边，转屏后保持左边缘与相对高度（0.2275） | `T20/T25/T26/T27` |
| 悬浮球与面板互斥 | 面板开启时开球不立即出现，关面板后才挂载（既有设计） | 窗口计数 0→1 |
| 快捷设置磁贴 | 控制中心点磁贴拉起 `TileMenuActivity`，表头「屏幕方向 / 竖屏 已锁定 · 点按即刻切换」；点「横屏」生效并自动关闭，最近任务无残留 | `T35/T36` |
| 稳定性 | `logcat -b crash` 为空；无 FATAL / ANR；PSS 43 MB、无窗口泄漏（AUTO+全关时窗口数 0） | dumpsys |

**静态检查**：`values` 与 `values-zh` 字符串 **67/67 完全对齐**；布局与 Kotlin 代码中**无硬编码文案**；`assembleRelease` 走 `lintVitalRelease` 通过；清单权限（SYSTEM_ALERT_WINDOW / FOREGROUND_SERVICE(_SPECIAL_USE) / POST_NOTIFICATIONS）与 `specialUse` 说明齐备。

---

## 四、遗留问题（不阻断，建议排期）

### P2-1「去授权」在本机落到应用总列表，与 README 描述不符

点面板里的「去授权」→ 打开的是「显示在其他应用的上层」**应用列表**（`Settings$OverlaySettingsActivity`），需自己翻找「屏幕旋转」，页面上没有搜索框（`T32_perm_page.png`）。

logcat 给出了确切原因：

```
W/ActivityTaskManager: Permission Denial: starting Intent {
  act=android.settings.MANAGE_APP_OVERLAY_PERMISSION dat=package:… 
  cmp=com.android.settings/.Settings$AppDrawOverlaySettingsActivity }
  from …com.screenrotator3.app… requires android.permission.INTERNAL_SYSTEM_WINDOW
I/ActivityTaskManager: START u0 {act=android.settings.action.MANAGE_OVERLAY_PERMISSION dat=package:
  cmp=com.android.settings/.Settings$OverlaySettingsActivity} …
```

即：第一档（应用级单开关页）在本机被 `INTERNAL_SYSTEM_WINDOW` 挡住，`runCatching` 吞掉后按设计降级到第二档 → 总列表。这是**正确降级**，不是代码错，但 README「HyperOS 3.0.5 实测直达」的结论在这台 HyperOS V816 / Android 15 上不成立。建议：

1. README 改成「取决于 ROM：HyperOS 3.0.5（Android 16）可直达；HyperOS V816（Android 15）上 `AppDrawOverlaySettingsActivity` 需 INTERNAL_SYSTEM_WINDOW，会落在总列表」；
2. 若想进一步改善，可在跳转后补一句 toast「在列表中找到『屏幕旋转』并打开」（不需要新权限）。

### P2-2 通知折叠态没有标题，只有一排五个图标

控制条折叠时看不到「屏幕方向 · 竖屏」这类文字，只能靠高亮猜（`T13_strip.jpg`）。README 已在「已知限制」里提及 RemoteViews 收纳问题，但缺少标题这点仍建议补一个短标题。

### P2-3 竖屏底部约 40% 空白

正方形卡改版后（`T39`），内容仍只排到屏高约 60%，1080×2400 上视觉重心偏上。属设计取舍，非缺陷，记录待产品判断。

### P3

- **划卡释放未自动化验证**：`cmd activity task remove` 在本机不存在，`onTaskRemoved` 语义仍需手划一次确认。
- **lint 全量 2 error / 42 warning，均非阻断**：
  - `local.properties` 的 `PropertyEscape`（本地环境文件，不入包）；
  - `RotationTileService` 的 `startActivityAndCollapse(Intent)` 弃用告警 —— 代码本就按 API 34 分流，31–33 必须用 Intent 版本，属故意保留。
- 内存 43 MB PSS（较 12-10 的 93 MB 明显下降，与关闭控制条 RemoteViews 有关）。

---

## 五、上线前建议动作

1. 把 README「HyperOS 3.0.5 直达」的结论补上本机反例（避免下个版本照着它回归）。
2. 有第二台设备（Android 16 / HyperOS 3.x）时复验一次授权落点，确认两档行为差异。
3. 手划一次最近任务，确认「划掉即释放」。

---

## 附：证据文件

均在本目录，原始 PNG 为 1080×2400（横屏 2400×1080），`*_s.jpg` 为查看用缩略图。

- 横屏回归：`T2_land.png`（修复前）、`T3_land_fix.png`（修复后）
- 五方向：`T2_land` / `T4_revland` / `T5_revport` / `T6_port` / `T7_auto`
- 面板：`T8_sheet` / `T9_after_drag` / `T17_sheet_scrolled`
- 主题与语言：`T10_dark` / `T11_en` / `T38_font13_land` / `T39_font13_port`
- 通知条：`T13_shade` + `T13_strip.jpg` / `T15_shade.xml`
- 悬浮球：`T19_ball` / `T20_dial` / `T25_dial_crop` / `T26_drag` / `T27_rot_ball`
- 磁贴：`T33_qs` / `T35_tile_menu` / `T36_after_tile`
- 权限链路：`T29_noperm_cold` / `T30_noperm_hot` / `T31_sheet_perm` / `T32_perm_page`
- 全新安装：`T41_fresh`
- 跨应用：`T37_chrome`
