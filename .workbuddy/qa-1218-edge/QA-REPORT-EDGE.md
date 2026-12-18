# 真机无边框（edge-to-edge）回归测试报告

- **测试时间**：2026-12-18 15:17–15:45
- **被测代码**：`4276e80`（WindowCompat 无边框迁移 + 系统栏控制器延后到 attach）+ 本次 `MainActivity.onPostResume` 修复
- **被测包**：`app-release.apk`，versionName `1.0` / versionCode 5 / minSdk 31 / targetSdk 36；签名 `CN=ScreenRotator Upload Key`（SHA-256 `f62a9d2c…e0cb`）
- **构建**：`:app:assembleRelease` 通过（含 `lintVitalRelease`）
- **设备**：Redmi `23049RAD8C`（marble），Android 15（SDK 35），HyperOS `OS3.0` / `V816`，1080×2400 @440dpi；手势导航 + 三键导航分别实测
- **方式**：release 覆盖安装（含 `pm clear` 全新首启）+ `adb` 截图 / `uiautomator` / `dumpsys window` / `logcat` 交叉核对

---

## 一、结论

**无边框回归通过，但过程中发现并修复了 1 个真机回归问题。**

- 发现：**应用内切换主题后，状态栏 / 导航栏图标明暗停留在旧主题**（浅→深后图标仍为深色，深→浅后图标仍为浅色），真机上表现为图标几乎看不见。
- 根因：`4276e80` 把 `updateSystemBarAppearance()` 只挂在 `onAttachedToWindow()`；`Activity.recreate()`（切换主题）会复用同一个 Window，新 Activity 实例不会再回调 `onAttachedToWindow()`，外观标志因此没有重设。
- 修复：在 `MainActivity.onPostResume()` 中，若 `window.decorView.isAttachedToWindow` 为真则补调一次 `updateSystemBarAppearance()`。冷启动时 `onPostResume()` 早于窗口 attach（且 API 31–34 此时控制器为 null），守卫会跳过，继续交给 `onAttachedToWindow()`，不破坏原有兼容路径。
- 修复后复验：浅↔深双向切换、冷启动浅/深、横屏浅/深，`dumpsys` 的 `vsysui` / `apr` 与截图像素均与当前主题一致。

---

## 二、发现的问题与修复

### P1（已修复）：切主题后系统栏图标明暗不跟随

**现象（修复前）**

- 浅色 → 深色（菜单 → 外观 → 深色）：界面变深色，状态栏图标仍为深色（`dumpsys ... apr=LIGHT_STATUS_BARS LIGHT_NAVIGATION_BARS`），在深色底上几乎不可见。
- 深色 → 浅色：界面变浅色，状态栏图标仍为浅色（`apr` 为空），在浅色底上几乎不可见。
- 冷启动（浅色或深色）正常；因此只在「应用内切主题 / recreate」路径复现。

**证据（修复前）**：`A03_main_dark_portrait.png`（浅→深后仍深色图标）、`A06_main_light_after_switch.png` / `A07_main_light_late.png`（深→浅后仍浅色图标）。

**根因**

- 诊断日志（临时加 `SREDGE` tag）显示：冷启动顺序为 `onPostResume(attached=false)` → `onAttachedToWindow(attached=true)`；
- `recreate()` 时顺序变为仅 `onPostResume(attached=true)`，**不再回调 `onAttachedToWindow()`**，`updateSystemBarAppearance()` 因此没有执行，窗口沿用旧主题的 appearance 标志。

**修复**（`app/src/main/java/com/screenrotator3/app/MainActivity.kt`）

```kotlin
override fun onPostResume() {
    super.onPostResume()
    // Activity.recreate()（应用内切主题）会复用同一个 Window，新实例不会再回调
    // onAttachedToWindow，系统栏图标明暗会停在旧主题上；这里在已 attach 时补设一次。
    // 冷启动的 onPostResume 早于窗口 attach，此时控制器尚不可用，交给 onAttachedToWindow。
    if (window.decorView.isAttachedToWindow) updateSystemBarAppearance()
}
```

**修复后复验**

| 场景 | `dumpsys` 标志 | 图标实际观感 | 证据 |
|---|---|---|---|
| 深色冷启动 | `vsysui`/`apr` 为空 | 浅色图标 | `D01_dark_cold.png` |
| 深 → 浅（recreate） | `vsysui=LIGHT_STATUS_BAR LIGHT_NAVIGATION_BAR`，`apr=LIGHT_STATUS_BARS LIGHT_NAVIGATION_BARS` | 深色图标 | `D02_light_after_switch.png` |
| 浅 → 深（recreate） | `vsysui`/`apr` 为空 | 浅色图标 | `D03_dark_after_switch.png` |
| 再切回浅色 | 同 `D02` | 深色图标 | `D04_light_after_switch2.png` |
| 横屏浅色 / 横屏深色 | 与主题对应 | 与主题对应 | `E01_land_light.png` / `E04_land_dark.png` |

---

## 三、无边框回归矩阵

设备可用区域基线：竖屏状态栏 `[0,0][1080,111]`、挖孔 top=111；横屏（ROTATION_90）挖孔 left=111；反向横屏（ROTATION_270）挖孔 right=111、安全区右界 2289；三键导航栏 `[0,2270][1080,2400]`（高 130px）。

| 项目 | 结果 | 关键验证 / 证据 |
|---|---|---|
| 主界面竖屏 · 浅色 | 通过 | 窗口 `pfl=… EDGE_TO_EDGE_ENFORCED … FIT_INSETS_CONTROLLED`、`layoutInDisplayCutoutMode=always`、frame `[0,0][1080,2400]`；标题顶 139 > 状态栏 111；状态栏区域底色与页面背景一致（透明）；图标深色。`A01_main_light_portrait.png` |
| 主界面竖屏 · 深色 | 通过 | 冷启动与切换后均无 `LIGHT_*` 标志，图标浅色；页面与状态栏同底色。`A04_main_dark_cold.png`、`D01_dark_cold.png` |
| 主界面横屏 / 反向横屏 | 通过 | `ROTATION_90` / `ROTATION_270` 下五张卡片一屏全见；横屏左卡起点 x=177 > 挖孔 111；反向横屏右卡终点 x=2223 < 安全区右界 2289；上下/左右均未压系统栏。`E01_land_light.png`、`E02_revland_light.png`、`E04_land_dark.png` |
| 设置面板（SettingsSheet）· 浅色/深色 | 通过 | 窗口 `pfl=EDGE_TO_EDGE_ENFORCED`、`fmt=TRANSPARENT`、`gr=BOTTOM`；`vsysui`/`apr` 随主题；面板背景一直铺到屏幕下沿，最后一行「隐私政策」底部 2324 < 2400，含手势条 inset 留白；遮罩覆盖有效。`A02_sheet_light_portrait.png`、`A05_sheet_dark_portrait.png`、`F04_sheet_dark_for_privacy.png` |
| 首次启动隐私弹窗（浅色） | 通过 | `pm clear` 后首启弹出；竖屏卡片 `[66,253][1014,2263]`、按钮底 2263 不压手势区；旋转到横屏后卡片 `[177,177][2334,1019]` 避开左侧挖孔与状态栏；旋转重建后弹窗仍拦截主页。`F01_privacy_first_light.png`（横屏）、`F02_privacy_first_portrait.png`（竖屏） |
| 隐私查看弹窗（深色 / 三键） | 通过 | 菜单 → 查看打开，深色卡片 + 浅色系统栏图标；三键下关闭按钮底 2118 < 导航栏 2270。`F05_privacy_review_dark.png`、`I04_privacy_review_3btn.png` |
| 磁贴选择窗（TileMenuActivity）· 浅色/深色 | 通过 | 控制中心点「屏幕方向」磁贴拉起；窗口 `fmt=TRANSPARENT`、`pfl=EDGE_TO_EDGE_ENFORCED`、frame 全屏；暗遮罩盖满状态栏区域，恒为浅色图标（`apr` 为空、`vsysui` 为空）；面板按 insets 留白，五行全见。`H01_tile_menu_dark_portrait.png`、`H03_tile_menu_light_portrait.png` |
| 手势导航（`navigation_mode=2`） | 通过 | 上述全部用例均在手势导航下执行；设置面板/磁贴窗底部留白含手势条 inset。 |
| 三键导航（`navigation_mode=0`） | 通过 | 主界面底部无内容被导航栏遮挡；设置面板最后一行「隐私政策」底部 2194 < 导航栏顶 2270，面板背景延伸到导航栏下并留 130px inset；磁贴窗最后一行「反向横屏」底部 2153 < 2270，导航按钮为浅色（白）叠在暗遮罩上可读；隐私弹窗关闭按钮 2118 < 2270。`I01_main_light_3btn.png`、`I02_sheet_light_3btn.png`、`I03_tile_menu_light_3btn.png`、`I04_privacy_review_3btn.png` |
| 崩溃 / 异常日志 | 通过 | 全程 `logcat` 未见本应用 `FATAL EXCEPTION`、`WindowInsetsControllerCompat` NPE 或未捕获异常；每次重建、弹窗、磁贴窗后进程存活。 |

---

## 四、环境恢复

- 已恢复手势导航（`navigation_mode=2`）、`user_rotation=0`、`accelerometer_rotation=0`。
- 已把测试期间临时加入控制中心的 `custom(com.screenrotator3.app/.RotationTileService)` 移除，`sysui_qs_tiles` 还原为原始值（见 `qs_tiles_orig.txt`）。
- 设备保留 versionCode 5 的测试 release 包；应用内主题最终停在浅色，隐私已同意（`pm clear` 后重新同意）。

---

## 五、未覆盖项与风险

1. **Android 版本覆盖仅 Android 15 / API 35**：当前只有一台真机，无 Android 12–14、Android 16 设备，也无模拟器镜像。本次修复中的 `isAttachedToWindow` 守卫是为了保证 API 31–34 上不会在 attach 前触碰控制器（会 NPE），但**仍需在 Android 12–14 与 Android 16 各补一次冒烟**：冷启动 → 切主题 → 旋转 → 打开设置面板/磁贴窗/隐私弹窗，确认系统栏图标和 insets 正常。
2. **系统跟随模式下的系统级深浅色切换未单独触发**：应用内切主题（`recreate()`）与冷启动浅/深均已覆盖；系统夜间模式切换走同一条 Activity relaunch 路径，但本轮未改系统 `ui_night_mode` 实测。
3. **设置面板横屏未实测**：`layout-land` 刻意不提供菜单入口，横屏下无法通过正常 UI 打开 SettingsSheet；其 Dialog 已是 `WindowCompat.enableEdgeToEdge` + `systemBars/displayCutout` inset 处理，本轮验证了竖屏下两种导航模式与两种主题。
4. **PrivacyDialog 本身没有调用 `enableEdgeToEdge`**：它是系统浮动的居中 Dialog，本轮确认其内容在竖屏/横屏、手势/三键下均不压系统栏、图标明暗随主题；不是全屏/贴底窗口，无背景延伸到系统栏的需求。

---

## 六、证据

完整 PNG 与压缩 JPG/XML 位于项目外证据目录：`E:\projects\_ScreenRotator3_qa_edge_1218\`

关键截图：`A01_main_light_portrait.png`、`A02_sheet_light_portrait.png`、`A04_main_dark_cold.png`、`A05_sheet_dark_portrait.png`、`D01_dark_cold.png`、`D02_light_after_switch.png`、`D03_dark_after_switch.png`、`E01_land_light.png`、`E02_revland_light.png`、`E04_land_dark.png`、`F01_privacy_first_light.png`、`F02_privacy_first_portrait.png`、`F05_privacy_review_dark.png`、`H01_tile_menu_dark_portrait.png`、`H03_tile_menu_light_portrait.png`、`I01_main_light_3btn.png`、`I02_sheet_light_3btn.png`、`I03_tile_menu_light_3btn.png`、`I04_privacy_review_3btn.png`
