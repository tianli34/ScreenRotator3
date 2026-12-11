# 上线前最终测试报告（第二轮）— 屏幕旋转 1.0 / versionCode 2

- **测试时间**：2026-12-11 15:08–15:45
- **被测代码**：`ebfffb6`（去掉勾选指示器 / 横屏只留五卡 / 胶囊「正在切换」）+ 本轮 P1 修复
- **被测包**：`app-release.apk`，4.65 MB，versionName `1.0` / versionCode 2 / minSdk 31 / targetSdk 36
- **签名**：`CN=ScreenRotator Upload Key`，SHA-256 `f62a9d2c…e0cb`，与已上架签名一致
- **构建**：`:app:assembleRelease` 通过（含 `lintVitalRelease`）
- **设备**：Redmi 23049RAD8C，Android 15（SDK 35），HyperOS V816，1080×2400 @440dpi
- **方式**：release 覆盖安装（含一次全新卸载重装）+ adb + 截图 / uiautomator / dumpsys / logcat 交叉核对

---

## 一、结论

**功能上可以上线，但代码仓库还没准备好上线。**

本轮在上一版报告（`QA-REPORT-RELEASE.md`，11:39–12:05）之后代码又改了三处（`e4ad29a` / `c694b1c` / `ebfffb6`），因此全量重跑。结果：

- 上一版修掉的 P1（横屏第二排掉出屏幕）**没有回归**；本轮三项新改动全部按预期工作。
- 本轮新发现 **1 个 P1**（非主界面入口切「自动」时界面方向不释放），已在代码里修掉并在真机复验。
- 另有 2 条 P2、3 条 P3，均不阻断上线。原列的「英文 + 1.3 字号文字溢出」经复核为**误判，已撤回**（见第五节）。

**上线前必须先解决一件事**：本地 `main` 与 `origin/main` 已分叉（本地 3 ahead / 3 behind），两个分支上是**两套互相冲突的横屏设计**（本地 c694b1c「横屏只留五张卡」vs 远端 2945762/5fb963 «双栏 + 标题竖排»）。push 被拒，未强推、未 merge，等拍板。

---

## 二、P1（已修复）

### 非主界面入口切「自动」后，界面被自己的旧方向请求钉住

**现象**：主界面在前台时，用**悬浮球罗盘点「自动」**（或通知条 / 磁贴切「自动」），模式确实变成「跟随系统」，但屏幕不动，仍是刚才锁定的方向；横屏下没有胶囊，用户完全无从判断，只能以为「自动没生效」。离开应用再回来才归位。

**证据**：
- `F18_dial_land.png`（横屏罗盘）→ 点中心后 `F20_auto_bug.png`：
  - 通知 `android.title = 跟随系统 · 悬浮球已开启`
  - `mDisplayRotation = ROTATION_90`
  - `dumpsys activity activities` → `requestedOrientation=SCREEN_ORIENTATION_LANDSCAPE`
- 对照（回桌面再进应用）：`HOME deg=ROTATION_0`，重进 `deg=ROTATION_0`，`requestedOrientation` 变回 `UNSPECIFIED`。

**根因**：`MainActivity.syncRequestedOrientation()` 只在 `onResume` / `onNewIntent` / `pick()`（主界面点卡片）里调用。悬浮球 / 通知条 / 磁贴改方向走的是 `RotationService` → `ACTION_STATE_CHANGED` 广播 → `stateReceiver` → `refresh()`，而 `refresh()` **没有同步 Activity 自己的方向请求**。于是 1×1 悬浮窗撤掉后，Activity 那条过期的 LANDSCAPE 请求继续把显示钉在横屏。

**修复**（`MainActivity.kt`，`refresh()` 开头补一行）：

```kotlin
val mode = RotationPrefs.load(this)
// 方向也可能从悬浮球 / 通知条 / 磁贴改过来，那时界面不会被重建、onResume 不会再走一遍。
// 界面若不跟着改请求，自己那条旧请求会把显示钉在原方向。
syncRequestedOrientation()
trackTransition(mode)
```

`syncRequestedOrientation()` 内部有 `if (requestedOrientation != target)` 幂等判断，不会在 `onResume` 之后产生第二次请求，也不会引入重建循环。

**复验**（真机，release 包）：
- 悬浮球罗盘：先「横屏」（`ROTATION_90`），再点中心「自动」→ `deg=ROTATION_0`、`requestedOrientation=UNSPECIFIED`、胶囊「跟随系统」、自动卡高亮（`G2_auto_fixed.png`）。
- 通知条：点「反向竖屏」→ `ROTATION_180` + 胶囊「反向竖屏 · 已锁定」；再点「自动」→ `requestedOrientation=UNSPECIFIED`、胶囊「跟随系统」。
- 回退检查：锁定切换（竖屏↔横屏）、跨应用守得住（浏览器 2400×1080）、服务与窗口计数均正常。

---

## 三、本轮新改动专项（全部通过）

| 改动 | 验证 | 证据 |
|---|---|---|
| `e4ad29a` 去掉自动卡片勾选指示器 | 竖屏/横屏下选中态只有整卡主题色 + 文字反白 + 阴影，无对勾；`view_mode_card_*` 里已无 `check` | `F01_port_launch.png`、`F06_land.png` |
| `c694b1c` 横屏只留五张方向卡 | 横屏无标题、无胶囊、无 ⋮，仅「自动竖条 + 2×2 四卡」，五张全在一屏内（`scrollable=0`，标签最大 y=942 < 1080）；竖屏标题/胶囊/⋮ 一切正常，可空 binding 没打坏竖屏 | `F06_land.png`、`F07_land_ui.xml`、`F08_land_to_port.png` |
| `ebfffb6` 胶囊「正在切换」 | 竖屏↔反向竖屏、横屏→竖屏多条路径都没出现「未生效」闪帧；350ms 抓帧已是最终正确的「已锁定」 | `F03_applying.png`、`F08_land_to_port.png` |
| 横屏 270°（反向横屏） | 布局完整、卡片全部可见、文字不倒转 | `F09_revland.png` |

> 注：`APPLYING` 中间态在本机存在时间不足 150ms（动画关掉后 120ms 抓帧已是「已锁定」），因此只能验证「没有误报未生效」，无法逐帧抓到「正在切换」文案；这一条上一轮已抓到过（`qa-1211/chip/g1.png`）。

---

## 四、通过清单

| 项目 | 结果 | 证据 |
|---|---|---|
| 竖屏首屏 | 标题 / 胶囊 / ⋮ + 自动卡 + 四张方形卡，布局正常 | `F01_port_launch.png` |
| 五方向 | 0° / 90° / 180° / 270° 逐一 `mDisplayRotation` 吻合，胶囊文案对得上 | `F06/F08/F09`、`G3_strip180` |
| 自动释放 | 服务归 0、悬浮窗窗口归 0、胶囊「跟随系统」 | `F10_auto.png`、`G2_auto_fixed.png` |
| 跨应用守得住 | 锁横屏后打开浏览器，`cur=2400×1080` 正常排版、无拉伸 | `F11e_chrome_s.jpg`、`G5_browser.png` |
| 设置面板下拉收回 | 短拖 60px 回弹不关；长拖 640px 滑出关闭、可重开；手势必须落在顶部拖拽区（12dp），从文案区分下滑会变成内容滚动 | `F24_short.xml`、`F25_long.xml` |
| 通知栏控制条 | 开启后 RemoteViews 五键齐全、`android.title=屏幕方向 · 竖屏`；点「横屏」立即生效且通知标题同步 | `F14_shade.xml`、`F49/F54` |
| 关闭控制条 | `contentView=null`、无 actions，服务不退出，降级为纯文本 | dumpsys |
| 通知权限流程（全新安装） | 首次开控制条弹系统「允许发送通知？」；允许后控制条**当场出现**；未授权时通知不出现、开关不作假 | `F52_permdlg.png`、`F53_shade2.xml` |
| 悬浮球 | 罗盘五向映射正确（左=横屏 / 中心=自动 / 上=竖屏），贴边时盘心随窗口夹取 | `F17_dial_s.jpg`、`F18_dial_land_s.jpg` |
| 快捷设置磁贴 | 磁贴点击拉起 `TileMenuActivity`，表头「屏幕方向 / 竖屏 已锁定 · 点按即刻切换」，选「横屏」生效且自动关闭 | `F43_qs2_s.jpg`、`F44_tile_menu_s.jpg` |
| 全新安装首启 | 卸载重装后首启自动弹面板、含权限卡、中文浅色默认 | `F46_fresh.png` |
| 缺权限冷/热启动 | 冷启动自动弹面板；热启动胶囊「竖屏 · 未生效，点此授权」，`chipMode` `clickable=true`、`content-desc=缺少悬浮窗权限，点按打开设置`，点它弹面板 | `F33_noperm_cold.png`、`F37_hot.xml`、`F38_chip_tap.xml` |
| 「去授权」落点 | 本机落到 `Settings$OverlaySettingsActivity`（应用总列表） | `F39_perm_page.png` |
| 深色主题 | 整屏转深色、对比度正常、toast「主题：深色」 | `F26_dark_s.jpg` |
| 英文界面 | 文案完整（Auto / Portrait / Reverse portrait / Landscape / Reverse landscape），无截断 | `F27_en.png` |
| 1.3 倍字号 | 中文竖屏/横屏都不截断；英文竖屏/横屏同样完整（文字右边界 984/997 ≤ 卡片 1025） | `F29_en_font13_land_s.jpg`、`H4_en13_noball.png` |
| 稳定性 | `logcat -b crash` 为空、无 ANR、无窗口泄漏（AUTO+全关时窗口 0）；PSS 89 MB | dumpsys |

---

## 五、遗留问题（不阻断）

### ~~P2-1 英文 + 1.3 倍字号，竖屏「Reverse portrait」溢出卡片~~ —— 误判，已撤回

初版结论写成「文字超出卡片被裁」，**复核后不成立**。当时悬浮球是开着的，球窗口（x 920–1069）正好压在卡片（x 557–1025）右侧，把文案尾巴遮住了，截图里看起来像「Reverse portrai」。

复验（关掉悬浮球，英文 + 1.3 字号，真机）：

| 文案 | 文字右边界 | 卡片右边界 | 结果 |
|---|---|---|---|
| Reverse portrait | 984 | 1025 | 完整，余 41px |
| Reverse landscape | 997 | 1025 | 完整，余 28px |

`H4_en13_noball.png` / `H5_en13_noball.xml`：四个英文标签全部完整、都在卡片内，不需要加 ellipsize。**这条不是缺陷。**

### P2-2 通知控制条折叠态仍没有标题，只有五个图标

`F54_strip_wide.png`：RemoteViews 只有 5 个圆形图标 + 展开箭头，看不到「屏幕方向 · 竖屏」。上一版报告已列为 P2-2，本轮未变。关闭控制条后的纯文本通知反而有标题。

### P2-3 「去授权」在本机仍落到应用总列表（README 与实现不一致）

`MANAGE_APP_OVERLAY_PERMISSION + package:` 在 HyperOS V816 / Android 15 上被 `INTERNAL_SYSTEM_WINDOW` 拒绝，`AppDrawOverlaySettingsActivity` 拉不起来，按设计降级到 `OverlaySettingsActivity`。属正确降级，但 README 里「HyperOS 3.0.5 实测直达」的结论在这台机器上不成立，建议补一句 ROM 差异说明。

### P3

- **竖屏底部约 40% 空白**（正方形卡改版后的设计取舍，`F01`）。
- **磁贴需要 SystemUI 重新加载才出现**：改 `sysui_qs_tiles` 后首次展开看不到，重启 SystemUI 才出现。属 HyperOS 对磁贴列表的缓存，非应用问题（测试后已还原磁贴列表）。
- **切「自动」后画面可能仍停在刚才的方向**：`accelerometer_rotation=0` 时，系统会把「应用请求的方向」写进 `user_rotation`，于是「跟随系统」就等于那个方向。这是 ROM 行为，判断释放要看服务与窗口计数，不要看画面。

---

## 六、上线前置动作

1. **定分支**：`origin/main`（另一套横屏设计）vs 本地 `main`（本轮测试的这套）。二者只能留一个，需要 merge 或有意识地强推；本轮所有结论只对本地这套成立。
2. 把修的 P1 提交、构建、再安装到真机（已做：修复包已装并复验）。
3. README 补上「授权落点取决于 ROM」的反例。
4. 有第二台 Android 16 / HyperOS 3.x 设备时复验授权落点。

---

## 附：证据文件

均在本目录，原始 PNG 为 1080×2400（横屏 2400×1080），`*_s.jpg` 为查看用缩略图。

- 修复前/后：`F18_dial_land`（旧包，罗盘）→ `F20_auto_bug`（旧包，自动后仍 90）→ `G2_auto_fixed`（修复后回 0）
- 新改动：`F01_port_launch` / `F06_land` / `F07_land_ui.xml` / `F09_revland`
- 面板：`F21_sheet_port` / `F24_short.xml` / `F25_long.xml`
- 通知条：`F14_shade.xml` / `F49` / `F54_strip_wide.png` / `F52_permdlg` / `F53_shade2.xml`
- 悬浮球：`F17_dial_s.jpg` / `F18_dial_land_s.jpg`
- 磁贴：`F43_qs2_s.jpg` / `F44_tile_menu_s.jpg` / `F45_tile_menu.xml`
- 权限：`F33_noperm_cold` / `F37_hot.xml` / `F38_chip_tap.xml` / `F39_perm_page`
- 首启：`F46_fresh`
- 主题语言字号：`F26_dark_s.jpg` / `F27_en` / `F28_en_font13_s.jpg` / `F29_en_font13_land_s.jpg`
- 误判复核（关悬浮球后重测英文 + 1.3）：`H4_en13_noball.png` / `H5_en13_noball.xml`
- 跨应用：`F11e_chrome_s.jpg` / `G5_browser.png`
- 最终状态：`G8_final.xml`（竖屏锁定、控制条关、悬浮球关、权限 allow）
