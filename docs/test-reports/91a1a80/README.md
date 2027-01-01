# 真机测试报告：`91a1a80`（霓虹键帽「方向网格 2×1」改为一行四键）

- 结论：**✅ 通过**。霓虹键帽（NEON）方向的 `GRID_2X1` 从「顶部导轨 + 2 行 × 2 列键帽」改为参考 HUD 的单行四键：四格等宽铺满内容区、外层热区无缝（无 `Spacer` 死缝）、图标按布局自适应放大，内层保留 2dp 横向内缩画出独立霓虹键帽与底部能量灯带。
- 测试设备：23049RAD8C（marble，1080×2400，物理密度 440dpi，`density=2.75`），HyperOS / Android。
- 测试包：`com.screenrotator3.app`，`versionCode=51`，`versionName=1.1.3.1-91a1a805`；构建参数 `:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=51`（`-PversionCode` 不改 `version.properties` 中的正式版本号，构建后已还原个人构建序号字段）。
- 安装预检与签名：安装前设备已装 `versionCode=50 / 1.1.3.1-e39792c4`；已装包与本地产出包签名证书 SHA-256 均为 `f62a9d2c…0e0cb`（`CN=ScreenRotator Upload Key`），`adb install -r` 覆盖安装 `Success`，安装后复核 `versionCode=51`。
- 分支检查：提交前 `git fetch` 确认本地 `main` 与 `origin/main` 为 `0 0`（不落后），代码提交 `91a1a80` 已推送。

## 1. 改动内容

- `RotationWidget.kt`：
  - `NeonWidgetContent` 中 `GRID_2X1` 不再使用 `LocalSize` 反推格高，也不再绘制顶部导轨，统一与其它非 1×1 档使用 `padding(horizontal = 7.dp, vertical = 6.dp)`，直接渲染铺满内容区的 `NeonModeGrid`。
  - `NeonModeGrid` 改为单行 `Row` + 四个 `defaultWeight().fillMaxHeight()` 等宽格，格间**不插 `Spacer`**（与 `HudModeGrid` 一致，消除键缝处不可点击的触控死区）。
  - 网格键帽结构：外层 `Box` 铺满整格承接 `clickable` / `semantics`；内层 `Box` 左右各缩 2dp 并铺 `widget_cyber_key_grid_on/off` 键帽背景（相邻键帽视觉间隔 4dp）。
  - 图标改为 `fillMaxSize().padding(horizontal = 4.5.dp, vertical = 7.dp)` 交给 `ImageView` 按 `Fit` 自适应（替代旧固定 18dp）；状态灯由右侧竖条改为底部能量条（选中 14dp 亮青 / 未选 8dp 暗蓝，距底 5dp），适配窄长键帽比例。
- `WidgetsActivity.kt` 与静态 `widget_preview_grid_2x1.xml`（含 4 个 `widget_preview_cell_*.xml`）同步改为同一套一行四键、2dp 内缩、21dp 预览图标、底部灯带结构。
- `README.md`、`WidgetAppearance.kt` 注释同步两套外观的方向网格均为一行四键。

## 2. 桌面实测结果

### 2.1 尺寸与排布（像素实测，除以 2.75 得 dp）

| 项目 | 实测值 |
| --- | --- |
| 方向网格霓虹底盘视觉外框 | 约 403×207px（≈146.5×75.3dp） |
| 单键键帽外框（左起 4 枚） | 横向约 101–191 / 192–284 / 285–377 / 378–469px，宽约 90–92px（≈32.7–33.5dp），高约 170px（≈61.8dp），垂直居中 |
| 图标中心横向间距 | 中心 x ≈ 145.5 / 238 / 331 / 424px，间距 **92 / 93 / 93px**（≈33.5dp） |
| 图标垂直中心 | 四枚图标中心 y 均为 **525.0**（键帽/宿主中心 525.5），居中一致 |
| 图标墨迹尺寸 | 竖屏/反竖 28×49px，横屏/反横 49×29px（图标框约 21dp，明显大于旧 2×2 的 18dp） |
| 外层单格触控区 | 四格无缝等分，单格约 33.5dp 宽 × 约 63dp 高（约 92×174px），无横向死缝 |

### 2.2 点按与方向切换验证（11/11 通过）

桌面实例 `appWidgetId=59`（原有 `WidgetGridReceiver`）升级后直接重渲染为一行四键，未移动、未删除、未新增任何桌面小部件。通过先选定远离目标的初始状态、再点视觉键缝，确认键缝处归相邻键热区所有：

| 操作 | 点按坐标 (x, y) | 结果（高亮格序号 0–3） | `mCurrentRotation` | 结论 |
| --- | --- | --- | --- | --- |
| 点键 3（反向竖屏）中心 | (331, 525) | 2 | `ROTATION_180` | ✅ |
| 从键 3 点键缝 1\|2（x=192） | (192, 525) | 1（横屏，缝区命中相邻格） | `ROTATION_90` | ✅ |
| 点键 1（竖屏）中心 | (146, 525) | 0 | `ROTATION_0` | ✅ |
| 从键 1 点键缝 2\|3（x=284） | (284, 525) | 1（横屏） | `ROTATION_90` | ✅ |
| 重选键 1 后点键缝 3\|4（x=376） | (376, 525) | 2（反向竖屏） | `ROTATION_180` | ✅ |
| 点键 4（反向横屏）中心 | (423, 525) | 3 | `ROTATION_270` | ✅ |
| 点键 2（横屏）中心 | (238, 525) | 1 | `ROTATION_90` | ✅ |
| 点键 3（反向竖屏）中心 | (331, 525) | 2 | `ROTATION_180` | ✅ |
| 从键 2 状态点键 1 靠顶边（y=465） | (146, 465) | 0 | `ROTATION_0` | ✅ |
| 复位竖屏 | (146, 525) | 0 | `ROTATION_0` | ✅ |

- 每次切换后选中键均为亮青双层描边 + 底部青色能量灯 + 冰青白图标，未选键为钢蓝灰图标与暗底灯；选中态唯一且跟随点击即时切换。
- 应用内「桌面小部件 → 霓虹键帽 → 2×1 网格」预览为一行四键独立键帽，与桌面排布一致；同屏 1×1、2×1 快捷、4×1 霓虹小部件渲染正常。
- 全程 `logcat` 无 `FATAL EXCEPTION` / `AndroidRuntime` 崩溃（0 条）。

## 3. 设备测试后状态

- 按项目约定不移动、不删除、不重排桌面小部件与图标；桌面仍保留原 4 个实例（id 59 / 63 / 64 / 65）。
- 设备保留在霓虹键帽（NEON）外观、竖屏锁定开启，便于直接在桌面查看一行四键效果。
- `version.properties` 已还原无 diff。

## 4. 截图

- `01-home-neon-overview.jpg`：安装后桌面霓虹四档同屏（方向网格在第 2 行左侧，一行四键、竖屏选中）。
- `02-grid-portrait-2x.png`：方向网格 2× 特写（一行四枚独立圆角键帽 + 底部能量条）。
- `03-four-states-closeup.png`：反向竖屏 / 竖屏 / 反向横屏 / 横屏四种选中态特写拼接。
- `04-seam-taps-closeup.png`：键缝实测命中拼图（左：从键 3 点键缝 1|2 命中横屏；右：从键 1 点键缝 3|4 命中反向竖屏）。
- `05-widgets-activity-grid-preview.jpg`：应用内管理页霓虹外观「2×1 网格」分段预览。
