# 霓虹键帽「方向网格 2×1」外观与其它尺寸统一 — 真机测试报告

- **被测代码提交**：`eed1709`（统一霓虹键帽方向网格外观：与 2×1/4×1 快捷行共用顶导轨、标准键帽与图标灯带）
- **安装包**：Play Release 个人测试包，`versionCode=52`，`versionName=1.1.3.1-eed1709c`（参数 `-PpersonalBuild -PwidgetsEnabled=true -PversionCode=52`）
- **测试设备**：`23049RAD8C`（屏幕密度 2.75），签名指纹与已装包一致（SHA-256 `f62a9d2c…0e0cb`），桌面原有小部件实例与位置均未改动

## 问题背景

`91a1a80` 虽然把霓虹键帽「方向网格 2×1」改成了单行四键，但单独做了一套 `grid=true` 视觉分支，与同为霓虹外观的 2×1 快捷行、4×1 快捷行不一致（见对比图中行）：

1. 缺少顶部青/品红双联导轨灯，键帽被拉高到 170–180px 的细长竖条；
2. 使用窄圆角（8dp）的 `widget_cyber_key_grid_on/off`，而非统一的 10dp `widget_cyber_key_on/off`；
3. 省略了右上角品红/暗色微标，选中底灯 14dp（其它尺寸为 16dp）；
4. 键帽内缩 2dp 拼出 4dp 视觉缝，图标约 21dp（其它尺寸固定 23dp），间距也与 5dp 标准不一致。

## 修改方案

- `RotationWidget.kt`：`GRID_2X1` 直接合并进 `ROW_2X1 / ROW_4X1` 分支，复用 `keyHeight = (size.height - 12f).coerceIn(44f, 53f)` + `NeonHudTopRail()` + 5dp 间距 + `NeonModeRow(WidgetModes.grid)`；删除 `NeonModeGrid`、`NeonModeButton` 的 `grid` 参数与 `widget_cyber_key_grid_*` 背景。
- `WidgetsActivity` 霓虹网格预览同样改为顶导轨 + `horizontalModes(...)`；静态 `widget_preview_grid_2x1.xml` 对齐 `widget_preview.xml` 结构，删除不再使用的 4 个 `widget_preview_cell_*.xml`；README 同步。

## 实测结果

### 1. 节点像素级一致性（无障碍 bounds 实测）

同屏「2×1 快捷行」与「2×1 方向网格」外框尺寸相同，内部各项偏移与尺寸完全一致：

| 项目 | 2×1 快捷行 | 2×1 方向网格（修正后） | 是否一致 |
|---|---|---|---|
| 顶导轨位置（相对外框左上） | (+19, +33)px，左端亮条 (16dp×2dp) | (+19, +33)px，左端亮条 (16dp×2dp) | ✅ |
| 键帽行顶边（相对外框左上） | +58px（y=220） | +58px（y=477） | ✅ |
| 键帽高度 | 121px（44dp） | 121px（44dp） | ✅ |
| 键间距 | 14px（5dp Spacer） | 14px（5dp Spacer） | ✅ |
| 图标墨迹尺寸 | 63×63px（23dp） | 63×63px（23dp） | ✅ |
| 图标居中偏差 | ≤0.5px | ≤0.5px | ✅ |
| 底灯规格与位置 | 选中 16dp / 未选 8dp，距底 5dp | 选中 16dp / 未选 8dp，距底 5dp | ✅ |
| 右上微标 | 4×2dp，top/end 各 5dp | 4×2dp，top/end 各 5dp | ✅ |

键帽宽度因 2×1 相同宽度内放 4 键（82px）而非 3 键（114px）而等比收窄，属预期排布结果。

### 2. 功能与点击验证

实时读取无障碍节点中心依次点按四键（屏幕方向随点击真实旋转，脚本按当前节点重新取坐标）：

- 第 3 键（反向竖屏）：选中 `已锁定反向竖屏，已选中` ✅
- 第 2 键（横屏）：选中 `已锁定横屏，已选中` ✅
- 第 4 键（反向横屏）：选中 `已锁定反向横屏，已选中` ✅
- 第 1 键（竖屏）：选中 `已锁定竖屏，已选中` ✅（测试结束停在竖屏锁定、NEON 外观）
- logcat `FATAL EXCEPTION`：0 条

管理页「霓虹键帽 → 2×1 网格」预览与桌面一致，均已带顶导轨、标准键帽、右上微标与统一底灯。

## 配图

- `01-home-neon-four-sizes.jpg`：桌面四档霓虹小部件同屏效果
- `02-row-vs-grid-before-after.png`：上 = 2×1 快捷行，中 = 修正前方向网格（`91a1a80`），下 = 修正后方向网格（`eed1709`）
- `03-widgets-activity-grid-preview.jpg`：管理页霓虹 2×1 网格分段预览
