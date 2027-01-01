# 测试报告：dea2cb0 新增跟随应用主题的默认风格小部件

- **测试提交**：`dea2cb01798f18027dfa6bddf9956b146cbf18e0`（分支 `origin/arena/c281c59a-screenrotator3`，基于 main `4485137`）
- **设备**：23049RAD8C（HyperOS，1080×2400，440dpi），无线 ADB `192.168.1.4:39825`
- **测试包**：个人测试包 `:app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=62`
  - `versionCode=62`（设备原 `61`），`versionName=1.1.3.2-dea2cb01`
  - 签名证书 SHA-256 `f62a9d2c…0e0cb`（`CN=ScreenRotator Upload Key`），与设备原包一致

## 构建阻塞（提交原样无法编译）

`RotationWidget.kt` 中函数注解写的是全限定名 `@androidx.compose.runtime.Composable`，但参数类型写成了短名 `@Composable () -> Unit`，且未 import，原样编译报 3 处错误：

```
RotationWidget.kt:266:17 @Composable invocations can only happen from the context of a @Composable function
RotationWidget.kt:290:15 Unresolved reference 'Composable'
RotationWidget.kt:340:13 @Composable invocations can only happen from the context of a @Composable function
```

本次测试在独立 worktree（`.workbuddy/tmp/wtdea2cb0`）本地补了 1 行 `import androidx.compose.runtime.Composable` 后打包验证；**未改动、未推送远端分支代码**。上游合入前需补该 import。

## 验证结果

### 通过项

1. **老用户升级保留已选外观**：设备原外观为 `霓虹键帽`，安装 v62 后进入小部件页，「霓虹键帽」段 `selected=true`，未被新默认值 `DEFAULT` 覆盖。
2. **三段选择器与四档应用内预览**：新增「默认 / 霓虹键帽 / HUD 面板」三段选择器；切到「默认」后 1×1、2×1 快捷、2×1 网格、4×1 四档预览均为 surface 底盘 + 未选中 surfaceVariant 键帽 + 选中主题蓝填充（图 02–04），预览图标大小正常。
3. **桌面已有小部件同步切换**：切到「默认」后，桌面第 1 页已放置的 4×1、2×1 网格、2×1 快捷、1×1 四个实例全部同步换成默认风格（图 05）。
4. **点击链路与热区**：底层 `ModeHitRow` 热区横向首尾相接（4×1 各键热区 `[83,265]`、`[265,447]`、`[447,630]`、`[630,813]`、`[813,996]` 无间隙；网格同理）。实测点按：
   - 4×1「横屏」→ `已锁定横屏，已选中`
   - 4×1「竖屏」→ `已锁定竖屏，已选中`
   - 2×1 网格「反向横屏」→ `已锁定反向横屏，已选中`
   - 恢复「竖屏」→ `已锁定竖屏，已选中`
   - logcat `FATAL EXCEPTION` = 0。
5. **应用主题深浅色跟随（双向）**：
   - 菜单切「深色」：桌面默认小部件底盘/未选中键变为深色，选中键仍为主题蓝填充、白色图标（图 08），主题回调日志与刷新正常。
   - 菜单切回「跟随系统」（系统浅色）：桌面小部件恢复浅色底盘 `[250,250,251]` 与主题蓝选中 `[77,112,253]`（图 09），无残留深色。

### 发现问题（视觉，建议合入前修复）

**D1. 桌面端 1×1 与 2×1 网格图标缩成小点，与预览严重不一致；2×1 快捷图标也明显小于 4×1**

实测桌面截图像素（图 05–07）：
- 4×1 竖屏未选中图标：`54×93 px`（正常）
- 2×1 快捷竖屏未选中图标：`29×51 px`（约为 4×1 的一半高）
- 2×1 网格各方向图标：`13×23 px`（原图，缩成极小点）
- 1×1 电源图标：直径约 `26 px`（极小，预览里约为其 2 倍）

根因分析：`DefaultModeVisualRow` 给图标写死 `GlanceModifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)`，外层视觉行又有 `horizontal = 8.dp` 内边距与 `6.dp` 间距，键帽内层还有 `1.dp` 内缩；`DefaultTinyToggle` 更是叠了键帽外 `8.dp` + 内层 `1.dp` + 图标 `9.dp` 三层四向内缩。桌面 2×1 实际宽度仅约 148dp、1×1 约 56dp，多层内缩后留给图标的宽度只剩约 10dp（网格）/ 20dp（1×1），`ContentScale.Fit` 只能按短板宽度等比缩成一点。应用内预览画布尺寸大，因此预览正常、无法暴露该问题。

建议：参考 NEON/HUD 的做法按档位给图标固定 `size(...)` 或减小窄键帽下的水平内缩（如网格键内边距 3–4dp），并让预览按真实档位尺寸校验图标边长一致。

## 设备收尾状态

- 已安装 `v62`（`1.1.3.2-dea2cb01`，含上述本地 1 行 import 修复）。
- 外观保留测试后的「默认」，旋转锁定为「竖屏」，主题恢复为「跟随系统」（原设置）。
- 桌面小部件位置未移动、未增删（遵循测试桌面布局不还原约定）。
