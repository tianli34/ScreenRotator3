# 测试报告：94e94b9 默认主题去未选中键边框/背景 + 卡片高度对齐应用图标（v66）

- **提交**：`94e94b9`（分支 `origin/arena/6c4e974f-screenrotator3`，父 `9d035dd` / 代码基于 `5596843`）
- **设备**：23049RAD8C（HyperOS，1080×2400，440dpi），无线 ADB `192.168.1.4:39825`
- **测试包**：独立 worktree `.workbuddy/tmp/wt6c4e2`（分支 `arena/6c4e974f-screenrotator3`，仅补 `signing/` 与 `local.properties`）
  `:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=66` → `BUILD SUCCESSFUL`（3m26s）
  - `versionCode=66`，`versionName=1.1.3.1-6c4e974f`；设备原 v65，`adb install -r` 升级一次成功
  - 构建后已还原 `version.properties`

## 改动

1. **未选中按钮去掉边框和背景**（`RotationWidget.kt` `DefaultModeVisualRow`、`DefaultTinyToggle`；`WidgetsActivity.kt` 预览；`WidgetDefaultPalette.kt`）
   - 多键：仅选中键画主题色 `widget_default_key_on_*` 键帽；未选中键不再画 `widget_default_key_off_*`（surface_variant 填充 + 1dp stroke），只在底盘上留 22dp 灰图标。
   - 1×1：关闭态同样不再画键帽底与描边，仅在底盘留细笔画待机电源符号；开启态保持主题色键帽 + 白色粗符号。
   - 删除不再引用的 `widget_default_key_off_light/dark.xml` 与色板 `keyOff` / `keyOffStroke` 字段；缺权限警告键帽保持原样。
2. **卡片高度改为与应用图标相同（56dp）**（`RotationWidget.kt` `DefaultWidgetHeight = 56.dp`；`WidgetsActivity.kt` 预览同步）
   - 宿主 1 格约 77dp 高：外层透明 `Box` 铺满宿主保留 `appWidgetBackground()` 并居中，可见底盘固定 56dp 高、`fillMaxWidth`，上下各留约 10.5dp 透明边。
   - 1×1 由此成为 56×56dp 正方形；多键键帽高度固定 `56 - 2×5 = 46dp`，底层 `ModeHitRow` 与可见键帽同高同位，热区规则不变。
   - 应用内预览舞台仍取桌面真实宿主尺寸（56×77 / 149×77dp），卡片 56dp 高居中绘制；README 同步更新。

## 真机验证：通过

| 项目 | v65（5596843） | v66（94e94b9） |
|---|---|---|
| 4×1 / 2×1 卡片高度 | 约 207px ≈ 77dp（撑满宿主） | **154px = 56dp**（y 191–344），水平居中于宿主 |
| 1×1 卡片尺寸 | 155×213px（竖长条） | **155×154px ≈ 56×56dp 正方形** |
| 桌面应用图标（屏幕旋转） | 152×152px | 152×152px（与 1×1 / 多键卡片等高） |
| 4×1 选中键帽高度 | 121px（44–67dp 自适应） | **127px = 46dp**（167×127px） |
| 未选中键边框 / 底色 | 1dp `#E3E7EF` stroke + `#F7F8FC` 填充 | 无（槽内像素均为底盘白 237–255，仅图标本身有墨迹） |

- 浅色桌面（图 01）：4×1、2×1 网格、2×1 快捷三张卡片高度均与右侧「屏幕旋转」应用图标一致；未选中键只剩灰图标，无边框、无圆角底块；选中键为主题蓝圆角块。
- 深色桌面 + 1×1 关闭态（图 02，点击 1×1 关闭后）：1×1 卡片为 56×56dp 深色方形，仅中央灰色待机符号，无内层键帽描边/底块；4×1 切到「关闭（AUTO）」选中、网格四键全未选中且无边框；多键卡片高度同应用图标。
- 应用内「桌面小部件」页（图 03）：默认风格 1×1 预览为 56×56 方形卡片 + 46dp 框电源符号；2×1 快捷预览 56dp 高、未选中键无边框无背景，与桌面一致。
- 交互：1×1 点按关闭 → 再点开启均生效并联动 4×1/网格/快捷高亮；4×1 点「竖屏」由 AUTO 切到竖屏锁定（含键位上部 y=210 边缘点击命中）；全程 logcat `FATAL EXCEPTION` = 0。
- 深浅主题：应用内切换深色 / 跟随系统（浅色）后桌面四件套即时换色，配色与浅/深色板一致。

## 备注

- 设备收尾：默认外观、跟随系统（系统浅色）、竖屏锁定、1×1 开启；桌面布局未动。
- 屏幕截图含 HyperOS 桌面壁纸颗粒特效，白色底盘像素值在 237–255 间波动，属截图噪声，非边框。

## 截图索引

- `01_desktop_light_v66.png`：浅色桌面（4×1 / 2×1 网格 / 应用图标 / 1×1 开启 / 下方 2×1 快捷）
- `02_desktop_dark_off_v66.png`：深色桌面 + 1×1 关闭态（56×56 方形，仅图标）
- `03_widgets_preview_v66.png`：应用内小部件页默认 1×1 与 2×1 快捷预览
