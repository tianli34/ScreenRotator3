# 备选实现：ViewFlipper 版 1×1 呼吸 / 开关过渡（未采纳，留档）

`b721de0` 用「`ProgressBar` + `indeterminateDrawable`(animation-list)」驱动 1×1 的呼吸与过渡，
真机上完全不动（永远停在第 1 帧）。当时有两条修复路线：

| 路线 | 机制 | 状态 |
| --- | --- | --- |
| **已采纳** | `<animated-image>` 动画 WebP（`AnimatedImageDrawable`） | `0333e17`，真机 23049RAD8C / versionCode 27 验证通过 |
| **本目录** | `ViewFlipper` + in/out Animation 交叉淡入淡出 | 实现完整，**未上过真机**，因此没有进分支 |

保留它是因为它在三个方面理论上有优势（见文末对比），而且实现是完整的：矢量资源、布局、
6 个 Animation、生成器、合成预览脚本都在下面这个补丁里，打上就能跑。

## 为什么这套在源码上应该会动

上一版失败的原因是「没有任何 View 会去调 `AnimationDrawable.start()`」，而 `ProgressBar.startAnimation()`
开头有一道 `getVisibility() != VISIBLE || getWindowVisibility() != VISIBLE` 的闸，桌面上的时序打不中就
再没有第 4 次机会。这套避开了「让 drawable 自己跑」，改用 View 动画，逐条依据（AOSP
`platform_frameworks_base`）：

1. `ViewFlipper` 带 `@RemoteView` ⇒ RemoteViews 的 LayoutInflater 过滤器放行，可以 inflate。
2. `android:autoStart="true"` ⇒ `onAttachedToWindow()` 里 `startFlipping()`；随后
   `onWindowVisibilityChanged(VISIBLE)` 会走 `updateRunning()` 并 `postDelayed(mFlipRunnable, mFlipInterval)`。
   attach 时 `dispatchAttachedToWindow()` 一定会派发一次 `onWindowVisibilityChanged`（窗口可见时），
   所以不依赖后续手动触发。
3. 翻页时 `ViewAnimator.showOnly(childIndex)` 给「进」的一页 `startAnimation(inAnimation)`，给「出」的一页
   `startAnimation(outAnimation)` 后置为 GONE。GONE 但**挂着 animation 的子 View 仍会被绘制**
   （`ViewGroup.dispatchDraw`：`visibility == VISIBLE || child.getAnimation() != null`），所以是真正的交叉淡入淡出，
   不是「先闪黑再出现」。
4. 动画由 View 在 `draw()` 里按 `drawingTime` 推进并自己 `invalidate()` 下一帧，全程在桌面进程的 View 树里。
5. 一次性过渡不等 `flipInterval`：`RemoteViews.setInt(id, "setDisplayedChild", 1)` 直接翻页。
   `ViewAnimator.setDisplayedChild` 标了 `@RemotableViewMethod`（可以被 RemoteViews 反射调用），
   `animateFirstView` 默认就是 `true`，所以第一次翻页也会播动画。

## 这一版长什么样

- **呼吸**：`layout/widget_tiny_power_breath.xml` = FrameLayout[ ViewFlipper(两张「只有辉光」的图), 静止的粗笔画字形 ]。
  `flipInterval=1200ms`，进出页各挂 1150ms 的 alpha 交叉淡入淡出（`accelerate_decelerate`），一轮 2.4s。
  辉光铺在字形**下面**，所以字形永远清晰、不会被光糊掉 —— 呼吸的是「光」，不是符号本身。
- **点亮 / 熄灭**：`layout/widget_tiny_power_ignite.xml` / `_release.xml` 各自一个 ViewFlipper，第 0 页是切换前的样子；
  Kotlin 里给 RemoteViews 加一条 `setDisplayedChild(1)`，就地播 0.32~0.40s 的缩放 + 淡入淡出
  （点亮：新符号从 0.60 倍带过冲鼓出来、旧的向外涨开淡出；熄灭：余晖收拢、细笔画从 0.90 倍落下）。
- **资源**：5 张矢量（`ic_power_standby` / `ic_power_on` / `widget_tiny_power_glow` / `_glow_low` / `_glow_after`）
  + 6 个 Animation + 3 个 layout；全部由 `widget_power_frames.py` 生成（同一套圆环 + 竖杆几何，只改笔画粗细和辉光强度）。

![六种状态](preview-sheet.png)

`preview-sheet.png` 是**从真实 vector XML 光栅化**、再按 layout 层级与插值器合成出来的：
OFF → 点亮过程 → 开（辉光最亮 / 最暗）→ 熄灭过程 → OFF，上排浅色、下排深色。

## 与已采纳的 WebP 版的取舍

| | 本目录（ViewFlipper） | 已采纳（动画 WebP） |
| --- | --- | --- |
| 驱动 | 桌面进程的 View 动画 | `AnimatedImageDrawable`，RenderThread 推进 |
| 真机验证 | **没有** | 有（23049RAD8C） |
| 资源形态 | 全矢量，零位图 | 4 个 WebP ≈ 197KB，120×120 `nodpi`（非 3x 密度会被插值缩放） |
| 深色主题辉光 | 辉光与字形分两层，辉光可以保持白色 | 单一 `ColorFilter.tint(fg)`，辉光只能跟着字形变深紫 |
| 冷启动那次过渡 | 用偏好里的时间戳，进程刚被拉起也能播 | 用进程内 `recentTinySwitchFrom()`，冷启动那一次会跳过 |
| 文件数量 | 14 个资源文件 + 2 个脚本 | 4 个 WebP + 4 个 `<animated-image>` XML |

一句话：WebP 版的优势是「不依赖桌面是否跑 View 动画」，而这恰好是上一版翻车的地方；
本目录的优势是矢量、分层着色、冷启动兜底。要换，最好先在真机上把本目录这版跑一遍。

## 怎么试（PowerShell）

补丁的父提交是 `b721de0`，所以要从 `b721de0` 起一条临时分支再 `git am`（在当前分支上直接打会冲突）：

```powershell
git fetch origin
Copy-Item docs\experiments\viewflipper-tiny-power\0001-viewflipper-tiny-power.patch $env:TEMP\
git switch -c try-flipper b721de0
git am "$env:TEMP\0001-viewflipper-tiny-power.patch"
.\gradlew.bat :app:assemblePlayDebug -PpersonalBuild -PwidgetsEnabled=true
```

渠道换成你平时装的那条（`play` / `huawei` / `yingyongbao`）。装上后看三件事：

1. 开启态是否有呼吸（辉光涨落，2.4s 一轮）；
2. 点按开 / 关是否有 0.3~0.4s 的缩放淡入淡出；
3. 深色主题下辉光是否仍是白的（这是它相对 WebP 版最主要的不同）。

如果呼吸不动，那说明这台桌面确实不跑 View 动画（`Animation`）—— 这条路证伪，`git switch` 回原分支即可，
已采纳的 WebP 版不受影响。

## 重新生成资源 / 预览

```powershell
pip install pillow
python tools\widget_power_frames.py     # 重写 res/drawable 下 5 张矢量
python tools\widget_power_preview.py    # 合成 GIF + 拼图
```

两个脚本在打上补丁后位于 `tools/`；本目录里的副本仅供阅读或复用。

`widget_power_preview.py` 有一处必须留意的坑（当时踩过）：给半透明图元上色时不能用
`Image.paste(纯色, (0, 0), 遮罩)` —— 它会把 RGB 也按遮罩乘一遍，半透明辉光会变成灰色
（浅色主题下看不出来，深色主题下就成了一块脏影子）。正确做法是「同色 + `putalpha(遮罩)`」再
`alpha_composite`。
