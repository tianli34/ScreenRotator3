# 真机测试报告：`5b83dbc`（方向网格 2×1 从 2×2 改为一行四键）

- 被测提交：`5b83dbc`（分支 `arena/36c34b88-screenrotator3`，父提交 `2ca20f6`）
- 改动文件：
  - `app/src/main/java/com/screenrotator3/app/widget/RotationWidget.kt`：`ModeGrid` 改为单行 `Row`（四键 `defaultWeight().fillMaxHeight()`，`showGlow=false`，`iconPadding=gap/2=2dp`，`fillMaxSize()+padding` 布局驱动图标），`GRID_2X1` / `WidgetModes.grid` 注释同步；
  - `app/src/main/java/com/screenrotator3/app/WidgetsActivity.kt`：管理页 `GRID_2X1` 预览改单行四键，新增 `gridIconDp`（格宽 = `(availW − 3×GAP)/4`，图标 = `min(格宽, availH) − 2×2dp`），`horizontalModes` 增加 `showGlow` 参数（快捷行默认 true 不变），删除不再使用的 `addGridRow`；
  - `app/src/main/res/layout/widget_preview_grid_2x1.xml`：静态预览改单行四个 25dp 图标（高 72dp 不变，间距 4dp，竖屏亮青其余 dim）；
  - `app/src/main/res/xml/rotation_widget_grid_2x1_info.xml`、`RotationWidgetReceiver.kt`：仅更新注释；
  - `app/src/main/res/values*/strings.xml`：`widget_style_merged_desc` 改为「一行四键四个方向」/「four fixed orientations in one row」；`widget_help_size_body` 等未提及行列，无需改动。
  - 未删除 `widget_preview_cell_*.xml`：确认它们仍被 `widget_preview.xml`（2×1 快捷）与 `widget_preview_4x1.xml` 的 `<include>` 引用，不能清理。
  - 未改动 Receiver 类名 `WidgetGridReceiver`、`WidgetVariant.GRID_2X1`、`rotation_widget_grid_2x1_info.xml` 文件名与 `targetCell=2×1 / minWidth=110dp / minHeight=40dp / resizeMode=none`。
- 构建：`.workbuddy/tmp/wtceb28c9`（在 `origin/arena/36c34b88-screenrotator3` 最新 `2ca20f6` 之上）跑 `.\gradlew.bat :app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=47 -PopenBuildOutput=false`（离线）；提交前已 `git checkout -- version.properties`。
- 安装包：versionCode `47` / versionName `1.1.3.1-2ca20f6f`（覆盖设备原 v46；versionName 短哈希为构建时 HEAD，代码等同 `5b83dbc`）
- 设备：23049RAD8C（HyperOS，1080×2400 @ 440dpi，1dp = 2.75px）
- 结论：**✅ 通过**——桌面方向网格变为一行四个图标，图标框 ≈70px，四个图标墨迹与中心距符合预期，无键帽 / 无柔光 / 无电源键，竖屏亮青选中；四键依次点按分别切到竖屏 / 横屏 / 反向竖屏 / 反向横屏并高亮对应图标，各方向下渲染正常；管理页分段预览同步为一行四键；logcat 无崩溃。

## 1. 桌面像素实测（竖屏，宿主 `[81,419][490,632]` = 409×213px，440dpi）

- 底板实测 `[96,434][474,616]` = **379×183px**（137.8×66.5dp），与改动前一致；内容区 357×161px（约 130×58.5dp）。
- 理论图标框：格宽 `(357 − 3×11)/4 = 81px`，高 161px → 图标框 `min(81, 161) − 2×5.5 = 70px`（≈25.5dp），相邻格中心距 92px。实测与此吻合：

| 位置（顺序） | 图标墨迹（宽×高） | 中心坐标 | 中心距 | 选中态平均 RGB |
| --- | --- | --- | --- | --- |
| 1 竖屏（选中） | **36×61px** | (145.5, 525.0) | — | (124, 214, 220) 亮青 |
| 2 横屏 | **60×35px** | (238.5, 525.0) | 93px | (116, 137, 161) 冷灰蓝 |
| 3 反向竖屏 | **34×61px** | (331.5, 525.0) | 93px | (120, 141, 166) 冷灰蓝 |
| 4 反向横屏 | **58×35px** | (423.5, 525.0) | 92px | (117, 137, 162) 冷灰蓝 |

- 四个图标垂直中心均为 y=525.0（宿主中心 525.5），垂直居中；图标之间无柔光晕圈、无键帽底板、无电源键。
- 横屏（2400×1080）下同一小部件仍为一行四键：以点击横屏键后的截图复测同一面板区域，四个图标墨迹 34×61 / 60×35 / 34×61 / 58×35px，中心距 93/93/92px，中心 y=525，选中态切到第 2 个图标（平均 RGB (121,208,214) 亮青）。
- 全页与特写：`01-portrait-all-widgets.png`（四个实例：1×1 / 2×1 快捷 / 2×1 网格 / 4×1 均正常；2×1 快捷、4×1、1×1 外观与行为未变）、`02-grid-portrait-3x.png`、`03-grid-landscape-3x.png`。

## 2. 点按交互（竖屏起始，逐个点四键）

点击坐标取四格中心（x=147 / 239 / 331 / 423，y=525）：

| 步骤 | 点按键 | 结果 | 截图 |
| --- | --- | --- | --- |
| 1 | 竖屏 (147,525) | 保持/锁定竖屏（`竖屏·已锁定`），竖屏图标亮青；未改变已有锁定状态 | — |
| 2 | 横屏 (239,525) | 转至 `ROTATION_90`（2400×1080），第 2 个图标亮青 | `04-tap-landscape.png` |
| 3 | 反向竖屏 (331,525) | 转至 `ROTATION_180`（1080×2400），第 3 个图标亮青 | `05-tap-reverse-portrait.png` |
| 4 | 反向横屏 (423,525) | 转至 `ROTATION_270`（2400×1080），第 4 个图标亮青 | `06-tap-reverse-landscape.png` |
| 5 | 竖屏 (147,525) | 转回 `ROTATION_0`，第 1 个图标亮青，应用内显示「竖屏 · 已锁定」 | `07-back-to-portrait.png` |

- 每次有效点击 logcat 均见 `WidgetActionActivity` 启动；旋转到横屏 / 反向竖屏 / 反向横屏后，网格小部件均按当前方向重新渲染且高亮正确。
- 无障碍节点（uiautomator dump）确认网格内四个可点图标顺序为「已锁定竖屏，已选中 / 横屏 / 反向竖屏 / 反向横屏」，无 AUTO/电源键节点，点击区仍为 4 格。

## 3. 管理页与静态预览

- `WidgetsActivity`「桌面小部件」卡片：中文描述已更新为「2×1 方向网格（一行四键四个方向、无开关）」。选中「2×1 网格」分段后，预览舞台（148×75dp）内渲染一行四个图标：竖屏亮青、其余冷灰蓝、无柔光、垂直居中，图标框 25dp（`gridIconDp`：availW=130 / availH=57，格宽 (130−12)/4=29，图标 29−4=25dp）。
- 预览像素实测（`08-widgets-activity-grid.png`）：底板区域 403×202px（含面板边缘采样），四个图标墨迹 33×57 / 57×33 / 33×57 / 57×33px，中心距 97/98/98px，中心 y=1811；`09-widgets-preview-grid-3x.png` 为 3× 特写。与桌面 70px 图标框相比，预览 69px 图标框对应墨迹 57px（桌面 61px），差异来自 25dp 与 70px 的 1px 级取整与阈值，比例与排布一致。
- 系统小部件选择器：HyperOS 的「添加小部件」在「安卓小部件 → 屏幕旋转」下把本应用四个 provider 显示为卡片（1×1 / 2×1 / 4×1 / 2×1，`10-system-picker-cards.png`），但该 ROM 卡片统一只显示应用图标 + 尺寸文案，**不渲染 `previewLayout`**（点击卡片会直接添加实例，没有预览详情页），因此系统选择器里的静态预览样式无法在本机可视化核对；`widget_preview_grid_2x1.xml` 已改为单行 4 个 25dp 图标（间距 4dp、高度 72dp、竖屏 `@color/widget_neon`、其余 `@color/widget_neon_dim`），且随本次 `assemblePlayRelease` 资源编译打包通过（`processPlayReleaseResources` / `packagePlayRelease` 成功）。
- 验证过程中因系统选择器点击卡片曾临时多添加一个网格实例，已长按「移除」还原桌面布局（当前桌面 4 个实例与原布局一致：id 59 网格 / 63 1×1 / 64 2×1 快捷 / 65 4×1）。

## 4. 稳定性

- `adb logcat -d -b crash` 无输出；`logcat -d | grep -E "FATAL EXCEPTION|Process: com.screenrotator3|ANR in com.screenrotator3"` 无匹配。
- 已知的「横屏桌面大面积触摸无响应」为系统/Launcher 通用 bug（见 `ceb28c9` 报告 §5），本改动未引入：本次横屏 / 反向横屏下对网格键的点按（步骤 3、4、5）均发生在旋转后的界面且全部命中，验证交互尽量在竖屏完成。
- 遗留：系统选择器不显示 `previewLayout` 的 ROM 差异需在 AOSP 类桌面（或模拟器）另行目检静态预览；其余验收项均在本机确认。
