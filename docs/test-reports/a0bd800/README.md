# 测试报告：DEFAULT 1×1 小部件改为圆形（a0bd800，v71）

- **提交**：`a0bd800`（分支 `origin/arena/6c4e974f-screenrotator3`，父 `dafbc43`，代码在 `d55e3a7` 之上）
- **设备**：23049RAD8C（HyperOS，1080×2400，440dpi，`2.75 px/dp`），无线 ADB `192.168.1.4:39825`
- **测试包**：worktree `.workbuddy/tmp/wt6c4e2`（分支 `arena/6c4e974f-screenrotator3`，仅补 `signing/` 与 `local.properties`）
  `:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=71` → `BUILD SUCCESSFUL`（3m03s）
  - `versionCode=71`，`versionName=1.1.3.1-6c4e974f`；设备原 v69 → 先装 v70 验证，发现预览差异后修预览重打 v71（v70 → v71 升级一次成功）；构建后已还原 `version.properties`

## 改动

- **新增 6 个 oval drawable**（浅 / 深各三份，色值镜像原有圆角矩形版本）：
  - `widget_default_chassis_circle_light/dark.xml`：圆形底盘，`shape="oval"`，填充 + 1dp stroke 同 `widget_default_chassis_*`；
  - `widget_default_key_on_circle_light/dark.xml`：圆形选中键帽，`oval` + accent 填充；
  - `widget_default_key_warn_circle_light/dark.xml`：圆形缺权限警告键帽（1×1 专用的 `short` 分支）。
- `RotationWidget.kt`：
  - `DefaultWidgetContent` 对 1×1 选圆形底盘；卡片由 `fillMaxWidth().height(56dp)` 改为 `size(tinySide)`，其中 `tinySide = min(宿主 LocalSize 宽, 56dp)`（宿主实测宽约 56.4dp，避免拉成椭圆；`LocalSize` 异常 ≤0 时回落 56dp）。直径仍为 `DefaultWidgetHeight = 56dp`，与多键卡片 / 应用图标同高。
  - `DefaultTinyToggle` 开启态换 `widget_default_key_on_circle_*`；关闭态仍不画键帽底、只留圆形底盘 + 细笔画待机符号。
  - `DefaultPermissionPrompt` 在 `short`（1×1）时换圆形警告键帽。
  - 说明：Glance 同一节点上 `background` 不受 `padding` 影响（padding 只约束子节点图标），因此开启态 accent 圆与底盘同径同心、直接铺满 56dp 底盘（与 v66 起方形版本整块填充一致），无底盘描边环。
  - 多键（2×1 快捷 / 2×1 方向网格 / 4×1）仍为 18dp 圆角矩形，所有几何 / 分隔线 / 选中底色内缩 / 热区均未改动。
- `WidgetsActivity.kt`：默认主题预览在 `TINY_1X1` 时卡片取 `min(舞台宽, 56dp) × 56dp` 正方形 + 圆形底盘、圆形键帽；同时去掉键帽 View 的 5dp margin，使开启态预览与桌面同为铺满 56dp 的 accent 圆（v70 预览残留一圈 5dp 底盘色描边，v71 已对齐）。
- `README.md` 与 KDoc 同步。

## 真机验证：通过

1×1 宿主 bounds `[843,419][998,632]`（155×213px），圆形节点 bounds `[843,448][997,602]`（154×154px = 56dp）。

| 状态 | 实测直径（同色像素横 / 纵跨度） | 形状 / 颜色 |
|---|---|---|
| 浅色 · 开启（图 02） | 154 × 154 px = **56dp 正圆** | accent `#4368FF` 实心圆 + 白色粗笔画电源符号；bbox 四角像素为壁纸色（139,162,190 等）→ 角部透明，非圆角方形 |
| 浅色 · 关闭（图 03） | 白色填充 148×148px + 1dp 浅描边（外缘 154px） | 白色圆形底盘（`#FFFFFF` / 描边 `#E3E7EF`）+ 灰色细笔画待机符号 |
| 深色 · 开启（图 04 左） | 154 × 154 px = **56dp 正圆** | accent `#5B78FF` 实心圆 + 白色符号；四角同样为壁纸 |
| 深色 · 关闭（图 04 右） | 154 × 154 px = **56dp 正圆** | 深色圆形底盘 `#1B1D23`（实测 26,28,34）+ 描边 `#2C313B`（实测边缘 42,44,52）+ 灰色待机符号 |

- 关系：1×1 圆形直径 154px 与桌面应用图标 152px 等高，与之前 56×56dp 方形占地一致，仅把外轮廓与开启态键帽由圆角矩形改为正圆。
- 多键未受影响：4×1 bounds `[81,162][998,375]`、2×1 方向网格 `[81,419][490,632]`、2×1 快捷 `[81,676][490,889]` 与 v69 完全一致；4×1 选中底色内缩（宽度 141px 居中）、5 键分隔线、2×1 网格整格选中底色均与上一轮一致（图 01）。
- 应用内「桌面小部件」默认外观 1×1 预览（图 05 浅色 / 图 06 深色）：预览舞台内为 154px 直径 accent 圆，与桌面逐像素同色同径，不再有 v70 预览里的 5dp 底盘色环；2×1 快捷 / 4×1 预览未变。
- 点击交互：1×1 开关反复点按（浅色 / 深色下各一轮开↔关）均生效，`contentDescription` 在「旋转锁定已关闭，点按开启」与「旋转锁定：竖屏，点按关闭」间切换，开启后恢复上次锁定的竖屏，4×1 / 2×1 网格 / 2×1 快捷高亮同步；点按拉起 `WidgetActionActivity`（`SET_MODE` / toggle 链路），logcat 实际 `FATAL EXCEPTION` = 0（排除 adbd 命令行回显）。
- 暗色 / 浅色外观在应用内「外观」段切换后，桌面 1×1 与预览即时换圆形底盘 / accent 色（深色 `#5B78FF`、浅色 `#4368FF`），无残留方形缓存。

## 收尾状态

- 默认外观、跟随系统（系统浅色）、竖屏锁定、1×1 开启；桌面布局未动；设备已从 v69 升级到 v71（个人测试版）。

## 截图索引

- `01_desktop_light_on_a0bd800.png`：浅色桌面（4×1 / 2×1 网格 / 应用图标 / 圆形 1×1 开启 / 2×1 快捷）
- `02_tiny_light_on_a0bd800.png`：浅色 1×1 开启态放大（56dp accent 正圆 + 白色电源符号）
- `03_tiny_light_off_a0bd800.png`：浅色 1×1 关闭态放大（56dp 白色圆形底盘 + 灰色待机符号）
- `04_tiny_dark_on_off_a0bd800.png`：深色 1×1 开启（左）/ 关闭（右）放大
- `05_widgets_preview_light_a0bd800.png`：浅色下应用内「桌面小部件」1×1 预览（实心 accent 圆，与桌面一致）
- `06_widgets_preview_dark_a0bd800.png`：深色下应用内「桌面小部件」1×1 预览
