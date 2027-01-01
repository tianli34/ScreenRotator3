# 真机测试报告：`3dd4c64`（去掉选中下划线、图标放大吃满整格）

> **勘误（2026-12-31 23:05）**：本报告初版误判「桌面图标已放大」。经像素级复测，**桌面实物图标没有放大，反而比上一版略小；只有应用内「桌面小部件」管理页的预览图变大了**。结论与下表已更正，详见文末「勘误：桌面图标实测尺寸与根因」。

- **被测提交**：`3dd4c642aaec91c82312abbbd15c9fae6f587232`（分支 `arena/36c34b88-screenrotator3`，接在复测 `3114dd8` 之后）
- **改动要点**：`ModeButton` 去掉 22×6dp 选中下划线及未选中占位、改为居中 `Box`；`contentInset` 6→4dp、新增 `glowPad=3dp`（柔光 = 图标 + 每边 3dp）；2×1 / 4×1 图标按 `min(可用高度, 单格宽度) - 2×glowPad` 反推放大，网格图标按 `min(格高, 格宽) - 4dp`；删除 `widget_cyber_underline.9.png`；管理页预览与静态 XML 同步重写。
- **上一轮复测**：[`docs/test-reports/5641151/README.md`](../5641151/README.md)
- **测试设备**：真机 `23049RAD8C`（HyperOS / Android 16，1080×2400，440dpi = 2.75 px/dp，无线 adb）
- **安装包**：`:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=41 -PopenBuildOutput=false`
  - 安装结果：versionCode `41` / versionName `1.1.3.1-36c34b88`（覆盖原 40）
- **测试时间**：2026-12-31 22:40–23:10

## 结论（已更正）

| 检查项 | 结果 |
| --- | --- |
| 选中态下划线已去除（2×1 快捷 / 4×1 都不再有底部短线），图标垂直居中 | ✅ |
| **桌面实物图标放大** | ❌ **没有放大，反而缩小**：2×1 快捷 26dp → **22dp**，4×1 26dp → **24dp**，2×1 网格 16dp → 16dp（不变），1×1 不变 |
| **应用内管理页预览图标放大** | ✅ 变大了：2×1 快捷预览 26dp → **42dp**（所以只改大了预览，桌面没跟上） |
| 选中态区分：亮青图标 + 背后柔光（约每边 3dp），未选中冷灰蓝 | ✅ 清晰可辨 |
| 四实例底板仍铺满宿主、九宫格切角/走线/刻度正常（回归上轮修复） | ✅ |
| 交互：横屏 → 旋转 2400×1080；点 1×1 关闭 → 释放回竖屏；再点 1×1 开启 → 恢复上次横屏 | ✅ |
| 应用内管理页预览与桌面实物一致 | ❌ 修改后**不一致**：预览图标 42dp，桌面实物 22dp（上一版两者都是 26dp，是一致的） |

## 勘误：桌面图标实测尺寸与根因

### 像素实测（同一设备、同一壁纸、同一位置）

字形占图标框的比例（`ic_phone_portrait` 竖高约 19/24、横宽约 11.5/24），由截图字形像素反推图标框 dp：

| 位置 | v40（`5641151`） | v41（`3dd4c64`） | 变化 |
| --- | --- | --- | --- |
| 桌面 2×1 快捷 · 竖屏字形 | 36×60 px ≈ **26dp**（固定值） | 29×51 px ≈ **22dp** | 26 → 22dp（−15%） |
| 桌面 4×1 · 竖屏字形 | 34×60 px ≈ **26dp** | 32×54 px ≈ **24dp** | 26 → 24dp（−8%） |
| 桌面 2×1 网格 · 竖屏字形 | 20×36 px ≈ **16dp** | 20×36 px ≈ **16dp** | 不变（被 16dp 下限兜住） |
| 管理页预览 2×1 快捷 · 竖屏字形 | 34×60 px ≈ **26dp** | 56×96 px ≈ **42dp** | 26 → 42dp（+60%） |

桌面 2×1 快捷新旧对比（左 v40、右 v41，同区域同倍率放大）：右图去掉下划线后图标反而更小——右侧电源 / 竖屏 / 横屏字形都比左侧小一圈：

![桌面 2×1 快捷 v40 vs v41](12-compare-desktop-2x1-v40-vs-v41.png)

桌面 4×1 新旧对比（上 v40、下 v41）：图标略小，仅少了底部下划线：

![桌面 4×1 v40 vs v41](14-compare-desktop-4x1-v40-vs-v41.png)

管理页预览新旧对比（上 v40、下 v41）：**预览确实明显放大了**：

![管理页预览 2×1 v40 vs v41](13-compare-preview-2x1-v40-vs-v41.png)

### 根因

桌面端尺寸公式用了 `LocalSize.current` 当宿主尺寸（`RotationWidget.kt` `WidgetContent`）：

```kotlin
val size = LocalSize.current
val availableHeight = (size.height - panelInset * 2f - contentInset * 2f).coerceIn(30.dp, 62.dp)
val availableWidth  = size.width - panelInset * 2f - contentInset * 2f
val cellWidth = (availableWidth - gap * (modes.size - 1)) / modes.size
val iconSize  = (minOf(availableHeight, cellWidth) - glowPad * 2f).coerceIn(20.dp, 52.dp)
```

但真机（HyperOS）上 `LocalSize.current` 给的不是桌面宿主实际尺寸（2×1 快捷横跨 2 列、面板实测宽 ≈138dp，宿主约 148dp，远大于 110×40dp），而是 **provider 声明的 `minWidth`/`minHeight`**（`rotation_widget_info.xml` 110×40dp、`rotation_widget_4x1_info.xml` 250×40dp、网格 110×40dp）。代入公式正好复现实测值：

- 2×1 快捷：`size=(110,40)` → `availableHeight=(40-18).coerceIn(30,62)=30`；`availableWidth=92`；`cellWidth=(92-8)/3=28`；`iconSize=min(30,28)-6=22dp` ✓ 实测 22dp
- 4×1：`size=(250,40)` → `availableHeight=30`；`(232-16)/5=43.2`；`iconSize=min(30,43.2)-6=24dp` ✓ 实测 24dp
- 网格：`size=(110,40)` → `cellHeight=(30-4)/2=13`、`cellWidth=44` → `13-4=9` → 被 `coerceIn(16,34)` 夹到 16dp ✓ 实测 16dp

也就是说 `coerceIn(30.dp, 62.dp)` 的下限兜底把高度锁死在 30dp，高度维度反而比上一版固定 26dp 更小；只有应用内预览用的是写死的舞台尺寸（`WidgetsActivity.previewSizeDp`：2×1 = 172×66、网格 = 152×76、4×1 = 宽×68），`availH=48 → icon=42dp`，所以只有预览变大。

### 修复建议

1. **别用 `LocalSize.current` 当宿主尺寸**（HyperOS 下它就是 provider 的 minWidth/minHeight，与宿主实际大小无关）。可选：
   - 在 `provideGlance` 里用 `GlanceAppWidgetManager(context).getAppWidgetId(glanceId)` 拿 `appWidgetId`，再 `AppWidgetManager.getAppWidgetOptions(appWidgetId)` 读 `OPTION_APPWIDGET_MIN_WIDTH/MAX_WIDTH/MIN_HEIGHT/MAX_HEIGHT`（注意也要按密度换算）；
   - 或因为四个档位都是**固定尺寸不可拉伸**，直接按档位给常量宿主尺寸（真机实测各档位宽度：2×1 快捷面板 ≈138dp、4×1 ≈322dp、2×1 网格 ≈138dp、1×1 ≈51dp，宿主 = 面板 + 两侧 5dp 内缩；高度按档位同法实测），并与 `WidgetsActivity.previewSizeDp` 共用同一组数值，桌面上就和预览走同一套公式，不会再出现"预览大、实物小"。
2. 阈值兜底 `coerceIn(30.dp, 62.dp)` 在拿到真实宿主高度前会把结果压到 30dp 下限，修完尺寸来源后建议回归 2×1 / 4×1 / 网格三档的实测 dp（对照本报告的测量表即可）。

## 其余功能实测（仍通过）

### 竖屏桌面

测试开始时设备沿用上一轮遗留的「竖屏锁定」状态（1×1 开启、四个实例竖屏选中）：

![竖屏桌面四个小部件](01-portrait-all-widgets.png)

- **2×1 快捷**：下划线已去除，图标居中；竖屏选中为亮青 + 柔光。但图标只有 22dp（见勘误）：

  ![2×1 快捷特写](02-2x1-quick.png)

- **4×1**：五个图标居中于格子，竖屏选中亮青 + 柔光，下划线已去除；图标 24dp：

  ![4×1 特写](03-4x1.png)

- **2×1 方向网格**：2×2 图标 16dp 不变（无柔光）：

  ![2×1 网格特写](04-2x1-grid.png)

### 横屏与交互

点 2×1 快捷「横屏」→ 旋转 2400×1080，横屏排版、选中态移到横屏格均正常：

![横屏桌面](05-landscape.png)

![横屏 1×1 与 2×1 快捷特写](06-landscape-1x1-2x1-closeup.png)

![横屏 4×1 特写](07-landscape-4x1-closeup.png)

横屏下点 1×1 关闭 → 释放锁定回到竖屏，2×1 快捷 / 4×1 的电源格选中；再点 1×1 开启 → 恢复上次横屏（既有行为）：

![点 1×1 关闭后](08-off-after-tap-1x1.png)

### 应用内管理页预览（变大，但与桌面不一致）

![管理页 1×1 预览](09-widgets-activity.png)

![管理页 2×1 网格预览](10-preview-2x1-grid.png)

![管理页 4×1 预览](11-preview-4x1.png)
