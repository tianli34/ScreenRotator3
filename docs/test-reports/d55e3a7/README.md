# 测试报告：DEFAULT 4×1 选中键底色左右内缩（d55e3a7，v69）

- **提交**：`d55e3a7`（分支 `origin/arena/6c4e974f-screenrotator3`，父 `c936618`，代码在 `8e649e2` 之上）
- **设备**：23049RAD8C（HyperOS，1080×2400，440dpi，`2.75 px/dp`），无线 ADB `192.168.1.4:39825`
- **测试包**：worktree `.workbuddy/tmp/wt6c4e2`（分支 `arena/6c4e974f-screenrotator3`，仅补 `signing/` 与 `local.properties`）
  `:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=69` → `BUILD SUCCESSFUL`（3m30s）
  - `versionCode=69`，`versionName=1.1.3.1-6c4e974f`；设备原 v68，`adb install -r` 升级一次成功；构建后已还原 `version.properties`

## 改动

- `RotationWidget.kt`：新增 `DefaultWideKeyBgInset = 5.dp`（internal）。`DefaultModeVisualRow` 新增 `selectedBgInset`（仅 `ROW_4X1` 传 `DefaultWideKeyBgInset`，其余 `0.dp`）。选中键改为在带权槽位内放两层 `Box`：外层 `fillMaxWidth().height(cellHeight).padding(horizontal = selectedBgInset)` 负责左右内缩，内层 `fillMaxWidth().height(cellHeight).background(ImageProvider(keyOnRes))` 才画键帽底色；图标仍居中叠在原槽位上。槽位宽、图标中心、5dp 键距、分隔线槽位与底层整宽 `ModeHitRow` 热区全部不变。
- `WidgetsActivity.kt`：默认主题预览 `defaultModeButton` 增加 `selectedBgInsetDp`，4×1 选中时用 `FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)` + 左右 margin 5dp 的内层 View 画键帽底色；2×1 维持整格底色。
- `README.md` 与 KDoc 同步。仅 4×1 生效；2×1 快捷 / 方向网格、1×1、霓虹 / HUD 未改动。

## 真机验证：通过

`4×1` 五键等分，槽位宽约 60dp（165–167px）。改动前后同一位置（竖屏选中，槽位中心 x=539）：

| 项目 | v68（整格底色） | v69（左右各内缩 5dp） |
|---|---|---|
| 选中底色宽 | 167px ≈ 60.7dp（x 456–622） | **141px ≈ 51.3dp**（x 469–609） |
| 选中底色高 | 127px ≈ 46.2dp | 127px ≈ 46.2dp（不变） |
| 底色中心 x | 539 | **539**（槽位中心不变） |
| 槽位 / 卡片 / 分隔线 | 卡片宽 911px，分隔线 x=266–268、809–811 | 完全不变 |

- 选中「竖屏」（图 01）：蓝色底色为居中 50×46dp 圆角块，左右留白对称，与两侧图标距离更舒展；两条分隔线位置不变。
- 点「关闭」（图 02）：底色随选中态移到最左槽位并保持同样 141×127px、中心 x=177 = 槽位 0 中心；未选中的 1,2,3,4 之间出现 3 条分隔线（x≈448/629/810），0|1 紧邻选中键无分隔线。
- 点回「竖屏」：底色回到槽位 1（x 288–428，中心 358），选中态与分隔线规则正常。
- 范围：2×1 方向网格与 2×1 快捷（图 03）选中底色仍整格铺满，未受影响。
- 应用内「桌面小部件」默认外观 4×1 预览（图 04）：选中键底色同样左右内缩居中，分隔线与桌面一致。
- 交互：两次点按均拉起 `WidgetActionActivity`（`SET_MODE`），整格热区未变；logcat 实际 `FATAL EXCEPTION` = 0（用 `grep FATAL | grep -v adbd` 排除 adb 命令回显）。

## 收尾状态

- 默认外观、跟随系统浅色、竖屏锁定、1×1 开启；桌面布局未动；设备已从 v68 升级到 v69（个人测试版）。

## 截图索引

- `01_desktop_4x1_portrait_selected_v69.png`：浅色桌面，4×1「竖屏」选中，底色 50×46dp 居中
- `02_4x1_auto_selected_v69.png`：4×1 点「关闭」后卡片裁切（底色移至槽位 0，3 条分隔线）
- `03_2x1_unchanged_v69.png`：2×1 方向网格与 2×1 快捷（底色仍整格，未受影响）
- `04_widgets_preview_4x1_v69.png`：应用内默认外观 4×1 预览（与桌面一致）
