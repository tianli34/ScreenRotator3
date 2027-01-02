# 霓虹键帽小部件高度对齐应用图标（9b8f13b，v74 真机验证）

## 改动

- `RotationWidget.kt`：
  - 新增 `NeonChassisHeight = 56.dp`（与 `DefaultWidgetHeight` 一致，显式写 56.dp 避免文件顶层属性初始化顺序前向引用编译错）。外层 `Box` 铺满宿主只保留 `appWidgetBackground()` 与居中，可见赛博底盘移入内层固定高 56dp 容器（1×1 取 `min(宿主宽, 56dp)` 正方形），不再撑满约 77dp 的宿主。
  - 多键内容固定为：纵向内边距 `NeonContentPadV` 3dp + 顶导轨行 4dp（`NeonRailRowHeight`）+ 间距 `NeonRailSpacer` 4dp + 键帽行 `NeonKeyHeight` 42dp（合计精确 56dp，固定值不依赖 `LocalSize` 反推）。4×1 选中框由 46×46dp 改为 `keyHeight`（42×42dp）居中，避免超出 42dp 键行。
  - 底层 `ModeHitRow` 与可见键帽行在 56dp 底盘内同高同位（纵向偏移同为 3dp + 4dp + 4dp = 11dp，高 42dp，横向铺满底盘整宽）；缺权限警告键帽纵向边距改 4dp。
  - 1×1 `NeonTinyToggle`：中央反应堆图标框 `NeonTinyGlyphFrame` 由 50dp 收为 40dp（电源矢量字形自带约一半上下留白），顶部双联灯带与底部能量灯带距边由 7dp 改为 5dp，互不重叠。
- `WidgetsActivity.kt`：霓虹预览改为外层宿主舞台（56×77 / 149×77dp）内嵌固定 56dp 高居中底盘（1×1 正方形），复用上述常量，4×1 `selectedFrameSizeDp` 同步为 42dp。
- `README.md` 同步霓虹键帽尺寸说明。

## 真机验证（23049RAD8C，440dpi / 2.75px·dp⁻¹，v74 versionName 1.1.3.3-8001bb9b，由 v73 升级）

- 构建：`:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=74`（JDK 21），`version.properties` 内部 buildNumber 已还原为构建前的 1。
- 高度实测（中心列像素扫描）：
  - 4×1 可见底盘：改前 y=165..371（207px ≈75dp，几乎撑满 77dp 宿主）→ 改后 y=192..344（153px ≈56dp），中心 268（宿主中心 268.5，垂直居中精确）。
  - 2×1 网格可见底盘：改前约 207px → 改后 y=449..601（153px，中心 525，宿主中心 525.5）。
  - 旁边「屏幕旋转」桌面应用图标蓝色方块：x=591..742、y=445..596（152×152px ≈55.3dp）。小部件底盘 153px 与图标 152px 基本等高（差约 1px 描边抗锯齿），上下沿视觉平齐。
  - 1×1 由 56.4×77dp 竖长圆角条变为 56×56dp 正方形底盘，节点热区 bounds [843,448][997,602] = 154×154px。
- 热区与交互（uiautomator 节点 bounds + 实点验证）：
  - 4×1 `ModeHitRow` 节点 bounds 变为 y=221..337（116px ≈ 42dp），与可见键行位置一致；点 4×1 横屏键中心（538,279）四档同步切为横屏锁定并拉起 `WidgetActionActivity`。
  - 点真正 ROW_2X1（第 4 行 [81,676][490,889]）「关闭」槽顶部边缘（149,742，距热区上沿 735 仅 7px）→ `旋转锁定已关闭，已选中` 全档位同步；点「竖屏」（285,793）恢复竖屏锁定。
  - 点 1×1 新方卡中心（920,525）：关闭→开启均正常，恢复上次竖屏锁定；`logcat` FATAL EXCEPTION = 0。
- 应用内预览：小部件页霓虹键帽选中态下 1×1、2×1 快捷、2×1 网格、4×1 预览均与桌面同一几何（56dp 底盘居中、42dp 键行/选中框、40dp 反应堆图标框），见 04 图。
- 收尾：设备保留 v74，外观保持用户原先的「霓虹键帽」，竖屏锁定、1×1 开启，桌面布局未动，停留在放有 neon 小部件的第 1 屏。

## 截图

- `01_desktop_before_neon.png`：改前桌面（v73，霓虹底盘高约 207px 撑满宿主）。
- `02_desktop_after_neon_p1.png`：改后桌面（v74，四档霓虹底盘 56dp 高、垂直居中，2×1 与右侧应用图标等高）。
- `03_row2_icon_alignment_before_after.png`：第 2 行「2×1 网格 + 屏幕旋转图标 + 1×1」改前（上）/ 改后（下）对比。
- `04_widgets_preview_neon.png`：应用内霓虹键帽预览合集（1×1 / 2×1 快捷 / 2×1 网格 / 4×1）。
