# 测试报告：DEFAULT 4×1 未选中键间短分隔线（8e649e2，v68）

- **提交**：`8e649e2`（分支 `origin/arena/6c4e974f-screenrotator3`，父 `cde543c` / 代码基于 `2f99eb6`）
- **设备**：23049RAD8C（HyperOS，1080×2400，440dpi），无线 ADB `192.168.1.4:39825`
- **测试包**：worktree `.workbuddy/tmp/wt6c4e2`（分支 `arena/6c4e974f-screenrotator3`，仅补 `signing/` 与 `local.properties`）
  `:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=68` → `BUILD SUCCESSFUL`（3m32s）
  - `versionCode=68`，`versionName=1.1.3.1-6c4e974f`；设备原 v67，`adb install -r` 升级一次成功；构建后已还原 `version.properties`

## 改动

- `RotationWidget.kt`：`DefaultModeVisualRow` 新增 `unselectedDivider`（仅 `DefaultWidgetContent` 对 `ROW_4X1` 传 true）：相邻两个均未选中的键之间，在原 5dp `Spacer` 位置渲染一个 5dp×键高 的居中 `Box`，内画 1×18dp 短竖线（`DefaultDividerHeight = 18.dp`，颜色 `palette.divider`）；紧挨选中键的间隙仍为纯 5dp `Spacer`。槽宽、键距、图标中心与底层整宽无缝 `ModeHitRow` 完全不变。
- `WidgetDefaultPalette.kt`：新增 `divider` 字段（浅色 `#FFD5DAE5`、深色 `#FF3A404D`）；`values/colors.xml`、`values-night/colors.xml` 同步新增 `widget_default_divider` 镜像色。
- `WidgetsActivity.kt`：默认预览 `defaultHorizontalModes` 新增 `unselectedDivider`（4×1 传 true），新增 `dividerGap()` 在预览的 5dp 间隙里画 1×18dp 线（预览选中项固定为竖屏 → 只在索引 2/3、3/4 间隙出线）。
- `README.md` 与 KDoc 同步。2×1 快捷、2×1 方向网格、1×1 及霓虹 / HUD 外观均未改动。

## 真机验证：通过

| 项目（浅色默认外观，4×1） | 实测 |
|---|---|
| 分隔线尺寸 | 宽 3px ≈ 1dp（x=266–268 等），高 50px = 18dp（y=242–291） |
| 分隔线位置 | 居中于原 5dp 键间缝，纵向中心 y=266.5（卡片 y 193–342，中心 267） |
| 浅色线色 | 中心像素 ≈ (206,211,221)，对应 `#D5DAE5`（壁纸颗粒 / 缩放略暗） |
| 深色线色 | 中心像素 (59,64,77) = `#3B404D`，对应 `#3A404D`，在底盘 `#1B1D23` 上清晰可见 |
| 键距 / 图标中心 | 与原布局一致（间距 181px，未因分隔线移动） |

四种选中状态的出线规则（浅色实测 + 深色/预览复核）：

- 选中「横屏」（索引 2，图 01）：未选中 0,1,3,4 → 线在间隙 0|1（x≈267）与 3|4（x≈810），紧邻选中键的 1|2、2|3 无；
- 点「关闭」（索引 0 选中，图 02）：未选中 1,2,3,4 → 3 条线（x≈448/629/810），间隙 0|1 无；
- 点回「横屏」（索引 2）：恢复 2 条线，选中态 / 1×1 联动正常；
- 选中「竖屏」（索引 1，图 03 深色、图 04 应用内预览）：未选中 0,2,3,4 → 线在间隙 2|3（x≈629）与 3|4（x≈810）。

- 范围：2×1 方向网格与 2×1 快捷行无分隔线（仅 4×1，图 01 可见）；应用内 4×1 预览与桌面同一规则（图 04）。
- 交互：点 4×1「关闭」与「横屏」均拉起 `WidgetActionActivity`（`SET_MODE`），热区未被分隔线影响；logcat `FATAL EXCEPTION` = 0。
- 深色外观（图 03）：应用内切「深色」后桌面四件套即时换深色，4×1 两条分隔线颜色正确；随后已切回「跟随系统」。

## 备注

- 测试期间设备锁定方向曾被外部操作改动一次（测试开始为「横屏锁定」，测试中变为「竖屏锁定」），收尾已按观察到的最新状态保留：默认外观、跟随系统（浅色）、竖屏锁定、1×1 开启；桌面布局未动。

## 截图索引

- `01_desktop_light_landscape_v68.png`：浅色桌面，4×1「横屏」选中（2 条分隔线在 0|1 与 3|4 间隙）
- `02_4x1_auto_selected_card_v68.png`：4×1 点「关闭」后卡片裁切（3 条分隔线）
- `03_4x1_dark_card_v68.png`：深色主题下 4×1「竖屏」选中卡片裁切（2 条分隔线）
- `04_widgets_preview_4x1_v68.png`：应用内「桌面小部件」页默认外观 4×1 预览（2 条分隔线）
