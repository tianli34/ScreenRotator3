# 真机测试报告：`ceb28c9`（1×1 开启态字形改矢量，位图只留呼吸辉光）

- 被测提交：`ceb28c9`（分支 `arena/36c34b88-screenrotator3`，父提交 `41ab2e5`）
- 改动文件：`app/src/main/java/com/screenrotator3/app/widget/RotationWidget.kt`、`app/src/main/java/com/screenrotator3/app/WidgetsActivity.kt`、`app/src/main/res/drawable/ic_power_standby_on.xml`（新增）、`ic_power_standby.xml`（改注释）、`res/drawable-nodpi/widget_tiny_breath.webp`（去字形，67KB → 50KB）、`widget_tiny_glow_static.webp`（新增）/`widget_tiny_on_static.webp`（删除）、`res/layout/widget_preview_1x1.xml`、`tools/bake_tiny_webp.py`、`README.md`
- 构建：`.\gradlew.bat :app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=44 -PopenBuildOutput=false`
- 安装包：versionCode `44` / versionName `1.1.3.1-ceb28c95`（覆盖原 43 / `41ab2e52`）
- 设备：23049RAD8C（HyperOS，1080×2400 @ 440dpi）
- 结论：**✅ 通过**——1×1 开启态字形改为矢量层后圆弧边缘干净（无位图缩放毛刺），呼吸 12 帧采样中字形 bbox / 位置逐帧不变、只有辉光亮度在变；字形墨迹 65×67px，比父提交（43dp 位图，59×61px）**放大约 10%**，恢复并略超 v41 的 46dp。顺带发现的「横屏下 1×1 开启态点按无响应」经复验是**横屏下桌面大范围触摸无响应的通用 bug**（系统/Launcher 侧，非本提交引入）：1×1 原位置正好落在死区，把它移到横屏第 1 行后点按正常响应（详见 §5）。

## 1. 实现结构核对

- `TinyToggle` 开启态 = 底层 `widget_tiny_breath_anim`（纯辉光 WebP 动画，`ColorFilter.tint(fg)`）+ 上层 `ic_power_standby_on`（矢量粗笔画，56dp viewport，56→47dp 等比 Fit）；关闭态仍为 `ic_power_standby` 细笔画矢量。
- 管理页 `WidgetsActivity` 的 1×1 预览与 `widget_preview_1x1.xml` 均为两层：`widget_tiny_glow_static` + `ic_power_standby_on`，`glyphInset` 2dp（`GLYPH_INSET=2`）。
- 真机 UI 层级（uiautomator dump）确认 1×1 开启态宿主 `AppWidgetHostView [335,676][490,889]` 内可点 `FrameLayout [340,681][485,884]`，其下 3~4 个 `ImageView` 竖排叠加（辉光 / 矢量字形 / 过渡残影层），无新增可点层，content-desc 仍为「旋转锁定…点按关闭」。

## 2. 像素实测（同设备、同位置，440dpi → 1dp = 2.75px）

| 版本 | 1×1 开启态字形 | 墨迹宽×高 | 反推字形框 |
| --- | --- | --- | --- |
| v41 `3dd4c64`（参考值，来自上一份报告） | 位图粗笔画 | 63×64px | 46dp |
| 父提交 `41ab2e5` / 对照包 v45（位图粗笔画，`glyphInset` 4dp） | 位图 | **59×61px** | 43dp |
| **`ceb28c9`（v44/v46，矢量 + 辉光，`glyphInset` 2dp）** | **矢量** | **65×67px** | **≈48.4dp** |

- 相对父提交：宽 +10.2%、高 +9.8%（59×61 → 65×67），**1×1 尺寸回归已修复**，且略大于 v41 的 63×64px（+3.2% / +4.7%）。
- 实测宿主宽 155px（56.4dp），面板 145px（52.7dp），字形框 = 155 − 2×5.5(根留白 2dp×2) − 2×5.5(`glyphInset` 2dp×2) = 133px ≈ **48.4dp**；提交说明写的「43 → 47dp」是按宿主 55dp 估算，本机实际宿主 56.4dp，所以实测框比说明多 1.4dp，方向一致、不影响结论。
- 开启态字形横向扫描：弧左/右笔画和中间竖杆均约 9px（3.6/56 × 133px ≈ 8.6px），几何与 `ic_power_standby_on.xml`（弧半径 11.6 + 笔画 3.6、圆心 (28, 28.4)、竖杆 15.95→29.4）吻合。

对比图：
- `04-compare-parent-vs-ceb28c9-4x.png`（左：父提交位图 59×61px；右：`ceb28c9` 矢量 65×67px，均为 4× 最近邻放大）
- `05-compare-edge-parent-vs-ceb28c9-8x.png`（右弧局部 8×：父提交位图双线性缩放边缘发虚、斜边有台阶感；`ceb28c9` 矢量单像素抗锯齿过渡，圆弧更利落）

> 说明：4× 下两版都能看出是同一枚电源符号，差别主要是 `ceb28c9` 更大更粗、外圈多一层辉光；边缘毛刺的改善在 8× 特写下更明显。上一版（75002c7 报告）的结论「开启态圆弧有阶梯毛刺」在 4× 下并不夸张，但矢量版确实更干净，且不再随呼吸帧缩放。

## 3. 呼吸动画（12 帧连拍）

设备上连续 `screencap` 12 帧（`07-breath-12frames.png`），每帧测字形核心 bbox 与辉光环平均亮度：

| 指标 | 12 帧结果 |
| --- | --- |
| 字形 bbox 宽 | 恒为 **65px** |
| 字形 bbox 高 | 66~67px（阈值边界，抗锯齿差 1px） |
| 字形 bbox 起点 | 恒为同一坐标（未漂移、未缩放） |
| 辉光环平均亮度（G） | **52.7 ~ 78.3** 周期起伏 |

结论：呼吸动画只在辉光层运动，矢量字形位置与大小像素级稳定——不再有旧版「字形烘在 2.2% 缩放的位图帧里」导致的边缘相位抖动。

## 4. 桌面观感与对比（竖屏 / 横屏 / 管理页）

- 竖屏全页 `01-portrait-all-widgets.png`：四实例（2×1 网格 / 2×1 快捷 / 4×1 / 1×1）底板满铺、切角正常；1×1 开启态亮青 + 辉光。
  - `02-portrait-1x1-on-closeup-4x.png`：开启态特写，矢量粗笔画圆弧 + 中央竖杆，圆头收尾，外圈柔和辉光不压霓虹描边。
  - `03-portrait-1x1-off-closeup-4x.png`：关闭态细笔画待机符号，冷灰蓝，与开启态共用几何。
- 交互（竖屏）：点 1×1 关闭 → 灰待机符号，2×1 快捷与 4×1 同步选中「关闭」电源键（网格无选中）；再点开启 → 锁定竖屏，1×1 亮青呼吸，三档同步选中竖屏（应用内状态「竖屏·已锁定」）。日志中每次有效点击都有 `WidgetActionActivity` 启动记录（`START u0 ... screenrotator3`）与 4 个 provider 的 `updateAppWidgetInstanceLocked`。
- 横屏 `08-landscape-all-widgets.png`（2400×1080）：四实例重排正常，1×1 保持开启态（`09-landscape-1x1-closeup-4x.png`，矢量字形在横屏同样干净）；点 2×1 快捷「竖屏」可正常转回竖屏。
- 管理页 `10-widgets-activity.png`：1×1 卡片预览改为两层合成（`11-widgets-preview-1x1-4x.png`），粗笔画矢量 + 静默辉光，预览字形锐利。
  - 预览墨迹实测 61×63px，正好等于 47dp 框的理论值（129px × 0.4786 ≈ 62px / × 0.4938 ≈ 64px）；与桌面 65×67px 相差约 3px，是预览舞台 55dp 与真机宿主 56.4dp 的差（`06-compare-desktop-vs-widgets-preview-1x1.png` 并排对比，形状/比例一致）。
- 切换过渡：连拍 `screencap` 间隔约 0.4~0.5s，未能稳定卡到 720ms 过渡中间帧；但开→关、关→开两个方向状态切换与图标替换均正常落地，无卡死/残影。

## 5. 横屏下桌面大范围触摸无响应（系统/Launcher 侧通用 bug，非本提交引入）

测试中发现：**横屏（由 2×1 快捷切到横屏）时，桌面上大片区域的点按没有响应**——点击事件已到达 Launcher（`MIUIInput ACTION_DOWN/UP ... channel '... Launcher'`，Launcher 进程 VRI 收到 ACTION_DOWN/UP），但没有触发任何图标/小部件动作（无 `START u0`）。用 uiautomator 的真实 bounds 中心逐点实测（2400×1080 横屏，抽样）：

| 位置（横屏坐标） | 目标 | 结果 |
| --- | --- | --- |
| (412, 782) | 1×1 原位（第 3 行） | ✗ 无响应 |
| (657, 775) | 应用宝 | ✗ 无响应 |
| (1239, 290) | 小部件页 Budget Planner 图标 | ✗ 无响应 |
| (1480, 250) | 小部件页 电气设备计算 | ✗ 无响应 |
| (1720, 760) | 小部件页 计算器 | ✗ 无响应 |
| (363, 525) | 4×1 的「竖屏」按钮 | ✗ 无响应 |
| (667, 804) / (2296, 290) | 第二页 Calculator / PoraNexa | ✗ 无响应 |
| (793, 268) | 2×1 快捷「竖屏」按钮（第 1 行） | ✓ 转回竖屏（`START u0 ... SET_MODE`） |
| (819, 863) / (1073, 863) / (1327, 863) | dock Google / 电话 / 短信 | ✓ 打开应用 |
| (159, 290) / (413, 290) / (921, 290) | 第二页 Budget Planner / 电气设备计算 / Sudoku | ✓ 打开应用 |

**关键验证（把 1×1 移到屏幕第 1 行）**：竖屏长按把 1×1 拖到第 1 行左格（横屏时位于 `[86,167][231,370]`，中心 (158, 268)），再切横屏点击——**立即响应**：`START u0 {act=com.screenrotator3.app.action.WIDGET_TOGGLE ...}`，屏幕从 `ROTATION_90` 回到 `ROTATION_0`。同一个 1×1 小部件，放在第 3 行点不动、移到第 1 行就能点 → 是横屏下的触摸命中区域失效（通用、与页面内容/本应用无关），不是 1×1 的交互逻辑问题。

- 图：`12-landscape-1x1-original-position.png`（原位，点击无响应） / `13-landscape-1x1-moved-to-row1.png`（移到第 1 行左上，点击正常响应）。
- 窗口排查：横屏时 `dumpsys window` 里本应用只有一个 1×1 大小、alpha=0、`fl=NOT_FOCUSABLE NOT_TOUCHABLE NOT_TOUCH_MODAL` 的 `APPLICATION_OVERLAY` 窗口（frame `[111,111][112,112]`），不拦截触摸，排除本应用遮挡。
- **对照验证**：在被测 worktree 里临时 `git revert --no-commit ceb28c9` 回退到父提交代码重新打包（versionCode 45，仅用于对照，未提交），装到同一台设备走同一路径「竖屏开启 1×1 → 点 2×1 快捷横屏 → 点 1×1」：同样 0 次 `START u0`、仍停横屏亮青。→ 该现象**不是 `ceb28c9` 引入**，属于横屏触摸的既有/系统侧 bug（此前 75002c7 报告里「横屏下点 1×1 关闭」在本机当前状态下未能复现），与本次视觉提交无关、不影响本提交验收。

## 6. 其它

- `logcat -b crash` 与全量日志无 `FATAL EXCEPTION` / `AndroidRuntime` 崩溃；安装后进程正常拉起。
- 未发现 1×1 以外的三档小部件有观感变化（本次未改它们的资源）；`widget_tiny_breath.webp` 由 67KB 降到约 50KB。
- 测试结束时设备状态：已重新装回 `ceb28c9` 正式被测包（versionCode `46` / `1.1.3.1-ceb28c95`，覆盖对照包 45），竖屏锁定中，1×1 开启态。§5 复验时为验证「1×1 移到第 1 行」临时移动过的桌面布局（网格 2×1、快捷 2×1、4×1、1×1、应用宝）已全部拖回原位，与测试前一致。
