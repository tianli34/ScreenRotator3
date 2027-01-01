# 霓虹键帽 4×1 未选中键间短分隔线真机验证（abc181a）

- **改动提交**：`abc181a`（`feat(widget): add short divider between unselected 4x1 neon keycaps`，已推 `origin/main`）
- **测试设备**：23049RAD8C（440dpi，density 2.75，无线 ADB `192.168.1.4:39825`），个人测试包 `versionCode=60` / `versionName=1.1.3.1-68559bcd`（由 `-PpersonalBuild -PwidgetsEnabled=true -PversionCode=60` 打包；打包时本地 HEAD 为 68559bcd，与提交代码一致仅差提交元信息），安装前设备已装 v59、Upload 签名一致，`adb install -r` 成功。

## 改动规则

- 仅 **NEON 4×1**：相邻两个按钮**均未选中**时，在原 5dp 视觉间隙槽位正中画 `1×18dp` 短竖分隔线，色值为 `WidgetCyberPalette.RAIL_DIM`（`#3A6E8C`）。
- 紧挨选中键帽框的间隙不画分隔线（仍为原 5dp `Spacer`）。
- 分隔线容器宽度固定占满原 5dp 槽位，故槽位宽度、键距、图标中心与底层 `ModeHitRow` 整宽无缝热区完全不变；触摸穿透顶层纯视觉层。
- 应用内 `WidgetsActivity` 预览与静态 `widget_preview_4x1.xml` 同步；2×1、方向网格、HUD 外观不改。

## 实测结果

1. **选中「竖屏」（索引 1，初始态）**：分隔线出现 2 条，分别位于「横屏｜反向竖屏」与「反向竖屏｜反向横屏」之间；紧挨选中框的「关闭｜竖屏」「竖屏｜横屏」两处无分隔线。
   - 像素实测：分隔线中心 x = `626.5 / 806.0px`（未选中图标中心 `180 / 538 / 717 / 896px`，相邻未选中图标中点 `627.5 / 806.5px`，偏差 ≤1px），高度 `49–50px`（=18dp × 2.75），宽 2px（1dp）。
   - 5 个图标中心间距仍约 `178.5px`，选中框尺寸不变，热区槽位仍为 `[81,264]/[264,447]/[447,630]/[630,814]/[814,998]`。
2. **点击「关闭」切到索引 0 选中**：分隔线自动变为 3 条，出现在索引 1｜2、2｜3、3｜4 之间，关闭按钮高亮框正常。再点「竖屏」恢复为 2 条，与初始态像素一致。
3. **分隔线附近点按穿透（分隔线两侧各 1 点，共 4 点 + 后续复测 2 点）**：
   - 每点仅产生 1 次 `ActivityTaskManager: START ... WidgetActionActivity`（`result code=0`；此前误把 WindowManager 的 `STARTING_WINDOW_TYPE_SPLASH_SCREEN` 行也计入才出现 2 行），选中模式均准确命中目标槽位（含横屏/反向竖屏/反向横屏切换），logcat 无 `FATAL EXCEPTION`。
4. **应用内小部件页预览**：「霓虹键帽 → 4×1」预览与桌面一致，选中「竖屏」时只在后两组未选中键之间显示 2 条短分隔线。
5. **收尾状态**：桌面未移动/删除任何小部件；设备恢复 NEON 外观、竖屏锁定开启、选中「竖屏」。

## 文件

- `01-desktop-portrait-selected.png` / `02-desktop-off-selected.png`：桌面全屏截图（竖屏选中 / 关闭选中）
- `03-crop-portrait-2x.png` / `04-crop-off-2x.png`：对应 4×1 局部 2 倍放大图
- `05-inapp-preview-4x1.png`：应用内 4×1 预览局部截图
