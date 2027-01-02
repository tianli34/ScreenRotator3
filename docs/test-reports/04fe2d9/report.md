# HUD 面板 4×1 快捷行图标缩小到 77%（04fe2d9，v72 真机验证）

## 改动

- `RotationWidget.kt`：`HudWidgetMetrics` 新增 `wideIconPad = 9.15.dp`、`wideGlowPad = 6.85.dp`；`HudModeVisualRow` 仅对 `ROW_4X1`（五键快捷行）把图标内缩改为 `wideIconPad`、选中柔光额外内缩 `wideGlowPad`；`HudModeVisualButton` 新增 `glowInset` 参数。
- 计算依据（4×1 内容区高约 59.5dp）：图标框 59.5 − 2×3 = 53.5dp → 59.5 − 2×9.15 = 41.2dp（≈ 53.5×0.77）；柔光原铺满 59.5dp → 59.5 − 2×6.85 = 45.8dp（≈ 59.5×0.77）。柔光随图标同步缩放以保持光晕与图标的比例。
- `WidgetsActivity.kt`：应用内 HUD 预览的 4×1 项同步按 0.77 缩放 `iconDp` 与 `glowDp`（其余档位不变）。
- README 的 HUD 外观条目补充 4×1 缩放说明。2×1 快捷 / 2×1 方向网格 / 1×1 与底层 `ModeHitRow` 热区未改。

## 真机验证（23049RAD8C，440dpi，v72 versionName 1.1.3.2-3a80da4f，由 v71 升级）

- 4×1 宿主 bounds [81,162][998,375] = 917×213px（333.5×77.5dp）；内容区高 163.5px，每格宽 164.7px、键间缝 11px（4dp）。
- 图标框：147px（53.5dp）→ 预期 113.2px（41.2dp），比值 77.0%。
- 实测未选中图标墨迹：竖屏 55×95px、横屏 95×55px、反向竖屏 55×95px（按 77% 反推原约 71×123px / 123×71px）；选中待机电源符号 88×91px。
- 选中柔光框随图标缩到约 125.8px（原 163.5px，76.9%），见 02 / 03 图。
- 2×1 快捷、2×1 方向网格、1×1 档位外观不变（仅 `ROW_4X1` 走缩放入参）。
- 交互：点 4×1 最左「关闭」→ 状态变「旋转锁定已关闭，已选中」，拉起 `WidgetActionActivity`，无 FATAL；点回「竖屏」→「已锁定竖屏，已选中」，选中态回到第 2 格。应用内预览 4×1 与桌面一致缩小（04 图）。
- 收尾：外观恢复「默认」、跟随系统浅色、竖屏锁定，设备保留 v72，桌面布局未动。

## 截图

- `01_desktop_all_widgets_v72.png`：桌面四件套（HUD 外观，4×1 已缩小，其余档位不变）。
- `02_desktop_hud_4x1_zoom_v72.png`：4×1 HUD 放大 2×（竖屏选中）。
- `03_hud4x1_auto_selected_zoom_v72.png`：点击「关闭」后的选中态与柔光（2×）。
- `04_widgets_preview_4x1_v72.png`：应用内小部件页 HUD 4×1 预览。
