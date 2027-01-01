# 测试报告：5596843 默认风格 1×1 电源符号放大（26dp 固定 → 随键帽 46dp）

- **修复提交**：`5596843`（分支 `origin/arena/6c4e974f-screenrotator3`，父提交 `8ce2c34`）
- **设备**：23049RAD8C（HyperOS，1080×2400，440dpi），无线 ADB `192.168.1.4:39825`
- **测试包**：独立 worktree `.workbuddy/tmp/wt8ce2fix`（分支 `arena/6c4e974f-screenrotator3` at `8ce2c34` + 本次修复，仅补 `signing/` 与 `local.properties`）
  `:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=65` → `BUILD SUCCESSFUL`（3m14s）
  - `versionCode=65`，`versionName=1.1.3.1-6c4e974f`；`adb install -r` 由 v64 升级一次成功

## 背景（问题根因）

- 默认风格 1×1 的图标框写死 `DefaultTinyIconSize = 26dp`，而 1×1 键帽实测约 46×67dp；`ic_power_standby(_on)` 矢量 viewport 56×56 中图形仅占约 48% → 实际字形只有 **12.4dp ≈ 34×34px**，仅键帽宽度的 ~27%、高度的 ~18%。
- 作为对比，同机霓虹键帽 1×1 用 50dp 框（字形约 24dp ≈ 66px）、HUD 面板 1×1 用 `fillMaxSize()+2dp`（约 25dp ≈ 69px），默认风格只有它们的一半左右，观感明显偏小。

## 改动

- `RotationWidget.kt`：删除 `DefaultTinyIconSize = 26dp`，改 `DefaultTinyIconMin = 26dp` / `DefaultTinyIconMax = 46dp`；`DefaultTinyToggle` 用 `min(LocalSize.width, LocalSize.height) - 2 × DefaultWidgetPadding(5dp)` 计算图标框（clamp 26..46dp）。实测宿主 56.4×77.5dp → 46dp 框 → 字形 ≈22dp ≈ 61px。
- `WidgetsActivity.kt`：默认 1×1 预览同步改用同一公式（预览舞台 56×77dp → 46dp 框）。
- 只影响默认风格的 1×1 符号；22dp 的多键图标（4×1 / 2×1 网格 / 2×1 快捷）与霓虹 / HUD 外观未动。注释同步更新。

## 真机验证：通过

| 项目 | v64（8ce2c34，26dp 固定） | v65（5596843，46dp 自适应） |
|---|---|---|
| 1×1 字形墨迹（浅色开启，白符号） | 34×34 px | **61×62 px**（+79%） |
| 1×1 字形墨迹（深色关闭，灰符号） | 34×34 px | **61×62 px** |
| 应用内 1×1 预览字形 | 约 34 px | **60×61 px**（与桌面差 1px 取整） |

- 字形 bbox 实测（浅色桌面）：`(890,494)-(950,555)`，位于键帽中心；键帽约 127×185px，左右留白各约 33px≈12dp、上下各约 62px≈22.5dp，无溢出/裁剪（图 01 对比、02 桌面）。
- 深色主题（关闭态）下同样放大到 61×62px、灰符号居中（图 03）。
- 应用内小部件页 1×1 预览同步放大且与桌面一致（图 04）。
- 点击 1×1：关闭态 → 开启态切换正常（变主题蓝键 + 白粗符号，4×1 / 网格 / 快捷同步为竖屏锁定高亮）。
- 深浅主题切换下 1×1 颜色正常（主题蓝底 / 白符号、深色底 / 灰符号）。
- 其他尺寸图标（4×1 / 2×1 网格 / 2×1 快捷）尺寸与 v64 一致，无回归；全程 logcat `FATAL EXCEPTION` = 0。

## 备注

- 测试开始时设备处于「外观=深色」且「关闭旋转锁定」（应为上一轮之后的其它操作所致）；测试中切回「跟随系统」（系统浅色），随后点 1×1 开启锁定（竖屏）。收尾状态：默认外观、跟随系统（浅色）、竖屏锁定、1×1 开启（图 02）。

## 截图索引

- `01_zoom_compare_v64_vs_v65.png`：v64 34×34px vs v65 61×62px（3× 放大对比）
- `02_desktop_light_v65.png`：v65 浅色桌面（1×1 放大后、竖屏锁定）
- `03_desktop_dark_v65.png`：v65 深色桌面（1×1 关闭态灰符号，同为 61×62px）
- `04_widgets_preview_v65.png`：小部件页默认 1×1 预览（字形 60×61px）
