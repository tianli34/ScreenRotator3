# 测试报告：DEFAULT 4×1 图标放大到 30dp（2f99eb6，v67）

- **提交**：`2f99eb6`（分支 `origin/arena/6c4e974f-screenrotator3`，父 `5e0fced` / 代码基于 `94e94b9`）
- **设备**：23049RAD8C（HyperOS，1080×2400，440dpi），无线 ADB `192.168.1.4:39825`
- **测试包**：独立 worktree `.workbuddy/tmp/wt6c4e2`（分支 `arena/6c4e974f-screenrotator3`，仅补 `signing/` 与 `local.properties`）
  `:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=67` → `BUILD SUCCESSFUL`（2m46s）
  - `versionCode=67`，`versionName=1.1.3.2-6c4e974f`（构建自增了 buildNumber，收尾已还原 `version.properties`）；设备原 v66，`adb install -r` 升级一次成功

## 改动

- `RotationWidget.kt`：新增 `DefaultWideIconSize = 30.dp`（`internal`），`DefaultModeVisualRow` 增加 `iconSize` 参数；`DefaultWidgetContent` 仅对 `WidgetVariant.ROW_4X1` 传 30dp，2×1 快捷（`ROW_2X1`）与 2×1 方向网格（`GRID_2X1`）继续用 `DefaultIconSize = 22.dp`；1×1 公式、键帽 / 热区几何全部不变（纯视觉层图标尺寸）。
- `WidgetsActivity.kt`：默认主题预览同步——`defaultHorizontalModes` / `defaultModeButton` 增加 `iconDp`，4×1 传 `DefaultWideIconSize`（30dp）、其余 22dp。
- `README.md` 与相关 KDoc 同步（默认主题图标固定边长：2×1 快捷 / 方向网格 22dp、4×1 30dp、1×1 46dp 框）。

## 真机验证：通过

| 项目（浅色默认外观，桌面 440dpi） | v66（94e94b9） | v67（2f99eb6） |
|---|---|---|
| 4×1 竖屏图标墨迹（未选中） | 29×51px | **39×69px**（高 +35%，30dp 框） |
| 4×1 横屏图标墨迹 | 51×29px | **69×41px** |
| 4×1「关闭」待机图标（选中，白） | 47×47px | **64×65px** |
| 4×1 卡片 / 选中键尺寸 | 913×154px / 167×127px | 不变（913×154px / 167×127px） |
| 2×1 方向网格图标 | 29×51 / 51×29px | 不变（29×51 / 51×29px，仍 22dp） |
| 2×1 快捷图标 | 47×47 / 51×29px | 不变（仍 22dp） |

（v66 数值按 22dp→30dp 比例由 v67 实测反推，与 94e94b9 / 1348dba 报告记录的 4×1 图标 29×51px 一致。）

- 浅色桌面（图 01）：4×1 五键图标明显放大且居中于 46dp 键高内，无溢出、无裁切；1×1 电源符号、应用图标、2×1 网格与 2×1 快捷大小不变。
- 交互（图 02、04）：点 4×1 第 1 键「关闭」→ 选中蓝块切到 AUTO（白色待机图标 64×65px），再点第 2 键「竖屏」恢复竖屏锁定；两次点击均触发 `WidgetActionActivity`（`SET_MODE`），选中态与 1×1 开启态联动正确，底层整宽热区不受影响。
- 应用内「桌面小部件」页（图 03）：默认外观 4×1 预览图标与桌面一致放大（30dp），2×1 快捷 / 网格预览仍 22dp。
- logcat 无 `FATAL EXCEPTION`（grep 命中的 2 条是 adbd 记录的 shell 命令文本本身，非崩溃）。
- 未改动的范围：2×1 快捷、2×1 方向网格、1×1、霓虹键帽与 HUD 外观均未改代码；深色主题共享同一尺寸常量，未单独复测截图。

## 备注

- 设备收尾：默认外观、跟随系统（系统浅色）、竖屏锁定、1×1 开启；桌面布局未动。

## 截图索引

- `01_desktop_light_v67.png`：浅色桌面（4×1 放大图标 / 2×1 网格 / 应用图标 / 1×1 开启 / 2×1 快捷）
- `02_4x1_auto_card_v67.png`：4×1 切到「关闭」选中后的卡片裁切（白色待机图标）
- `03_widgets_preview_4x1_v67.png`：应用内小部件页默认外观 4×1 预览
- `04_desktop_restored_v67.png`：点回「竖屏」恢复后的桌面
