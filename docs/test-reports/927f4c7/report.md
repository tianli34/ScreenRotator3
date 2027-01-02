# 霓虹键帽小部件「另一种外观」真机验证（927f4c7，v76）

## 需求（1×1 除外）

1. 去掉选中框内的点线装饰。
2. 将右上角的点线装饰移到右下角。
3. 无选中按钮时左上角的点线装饰显示为暗色，有选中按钮时显示为亮色且移动到选中按钮上方。

## 改动

- `RotationWidget.kt`
  - 纵向分配改为 `NeonContentPadTop` 2dp + `NeonRailRowHeight` 4dp + `NeonRailSpacer` 3dp + `NeonKeyHeight` 42dp + `NeonBottomTicksRowHeight` 5dp = 56dp（键帽行仍 42dp、4×1 选中框仍 42×42dp；`NeonContentPadV` 移除）；`ModeHitRow` 热区列同构下移，与可见键帽行仍同高同位（y 偏移 2+4+3=9dp）。
  - `NeonHudTopRail` 改为 `NeonHudRail(modes, selectedIndex, isGrid)`：顶导轨只画「16×2dp 青线 + 3dp 缝 + 4×2dp 品红点」指示点线，槽位用 `defaultWeight()` 与下方键帽行同构（快捷行等宽槽 + 5dp 键间缝，方向网格等宽无缝槽）。有选中键时亮色（青 + 品红）并水平居中于该键槽位正上方；无选中按钮（方向网格关闭态，无 AUTO 键可选）时两段一起收暗为 `LED_OFF` 停在最左槽位起点。
  - 新增 `NeonBottomRightTicks`：原顶导轨右端的弱信号刻度（3dp 点 + 2dp 缝 + 3dp 点 + 3dp 缝 + 14dp 线，`RAIL_DIM`）移到 56dp 底盘右下角：底部 5dp 行内上方 4dp 垂直居中 + 末尾 1dp，刻度在键帽行下沿与描边内侧间上下各留约 1dp；右端距底盘右缘 10dp（7dp 列内边距 + 3dp 留白，避开 15dp 圆角弧线）。
  - `NeonKeyCapVisuals` 去掉选中态 16dp 青色底灯与右上 4dp 品红微标，选中框内只留 23dp 图标（未选中仍只留钢蓝灰图标）；`widget_cyber_key_on` 双层青色描边底不变。
  - 1×1 `NeonTinyToggle` 与底图未动。
- `WidgetsActivity.kt`：应用内预览同步——内容区内边距上 2dp、`hudRail(modes, selectedIndex)` 按槽位居中画指示点线、新增 `neonBottomTicks()` 右下角刻度、`modeButton` 去掉选中底灯/角标；几何与桌面同一套常量。
- `WidgetCyberPalette.kt` 注释同步（品红、LED_OFF、RAIL_DIM 用途）。
- `README.md` 同步霓虹键帽几何与装饰说明。

## 真机验证（23049RAD8C，440dpi / 2.75px·dp⁻¹，v76 versionName 1.1.3.1-06dd221d，由 v74 升级）

- 构建：`:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=76`（JDK 21）；安装前后 `version.properties` 已还原为 buildNumber 1。
- 底盘几何不变：4×1 可见底盘 `[81,191][998,345]`=917×154px≈56dp，1×1 仍 154×154px 正方，各档宿主 bounds 与 v74 一致（4×1 `[81,162][998,375]`、网格 `[81,419][490,632]`、1×1 `[843,448][997,602]`、2×1 快捷 `[81,676][490,889]`）。
- 选中态（竖屏锁定）：4×1 / 2×1 网格 / 2×1 快捷的选中框内只剩 23dp 图标，原底部青色横线与右上品红点消失；指示点线（青线+品红点）亮色并水平居中于选中键槽位正上方（4×1 竖屏键、网格竖屏首键、2×1 快捷竖屏键均逐像素核对居中）；右下角两点一线的弱信号刻度停在键帽行下方、底盘右下角内，与描边及圆角弧线均留空隙（见 03/04）。
- 无选中态（点 4×1「关闭」键）：方向网格无选中按钮，左上指示点线两段一起收暗为 `LED_OFF` 并回到最左槽位起点（见 05）；同时 4×1 与 2×1 快捷的 AUTO（关闭）键被选中，指示点线亮色居中移到电源键上方。
- 交互：点 4×1「关闭」→ 关闭并选中 AUTO；点 4×1「竖屏」→ 恢复竖屏锁定、指示点线回到竖屏键上方；`logcat` FATAL EXCEPTION = 0。
- 应用内预览：2×1 快捷 / 2×1 网格 / 4×1 三张预览与桌面同一几何（指示点线居中于选中键上方、选中框无内装饰、右下角刻度上下留白一致，见 06–08）；1×1 预览与桌面均保持原样（顶导轨双联灯 + 底灯带，见 09）。
- 收尾：设备保留 v76，外观=霓虹键帽、竖屏锁定、1×1 开启，停留在第 1 屏桌面。

## 截图

- `01_desktop_neon_new_look.png`：改后桌面（v76，竖屏锁定）。
- `02_desktop_off_dim_indicator.png`：点「关闭」后的桌面（网格指示点线暗色停在左上）。
- `03_row4_closeup_selected.png`：4×1 近景（指示点线在竖屏键上方、框内无装饰、右下角刻度）。
- `04_grid_closeup_selected.png` / `05_grid_closeup_no_selection_dim.png`：2×1 网格选中态 / 无选中暗色态近景。
- `06_app_preview_2x1_quick.png` / `07_app_preview_grid.png` / `08_app_preview_4x1.png`：应用内三档预览。
- `09_tiny_1x1_unchanged.png`：1×1 未改动对照。
