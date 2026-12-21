# 竞品分析：旋转控制 / Screen Orientation Control（net.mm2d.android.orientationfaker）v7.11.2

> 分析日期：2026-12-21
> 方法：真机安装使用（HyperOS 3.0.5.0 / Android 15，Redmi 23049RAD8C，1080×2400 @440dpi，zh_CN；adb/uiautomator 校验系统状态与窗口参数）+ APK 静态分析（aapt2 / dexdump）+ Google Play 公开信息。
> 实测截图与 APK 副本存于 `.workbuddy/tmp/competitor_rotation/`（不入库）。测试结束后已把竞品恢复原状：服务停止、通知清除、面板布局与按应用设置重置、各项开关复原、`POST_NOTIFICATIONS` 收回未授状态、系统 `accelerometer_rotation=0 / user_rotation=0`、桌面。

## 0. 一句话结论

这是**和我们同一条技术路线（透明 overlay 请求 `screenOrientation`，不写系统设置）的成熟对手**：2013 年上线、Play 1000 万+ 下载、4.4 分、约 9 千条评价，功能深度远超我们——**15 种方向模式（含躺姿/倒立/自动翻转）、按应用自动切换、通知条/桌面微件按钮自定义（1–6 个 + 配色 + 图标形状）、桌面微件、诊断页、电源/耳机/底座触发**，而且全部免费、无内购，中文完整。代价是**靠 AdMob 广告变现**（主界面中部一整块广告位，国内网络一直转圈；Play 数据安全标注收集/共享位置、个人信息等 5 类数据）、**包体约 10 MB / 10,592 个类**（Firebase + AdMob + WebView 全家桶），且**应用内全部自绘 View 没有 resource-id / contentDescription、横屏适配粗糙、平放时"竖屏自动"判成反向竖屏**。对比我们：**极小包体（约 1/40）、无广告无网络权限、界面更干净聚焦、磁贴选择面板/悬浮球/静态快捷方式是我们独有**；差距最大的是**按应用自动切换**与**按钮自定义/微件**，值得优先补齐。

---

## 1. 基本信息

| 项 | 值 |
|---|---|
| 包名 | `net.mm2d.android.orientationfaker` |
| 应用内名称 / 英文名 / Play 标题 | 旋转控制（zh）/ Orientation Control / **Screen Orientation Control** |
| 版本 | 7.11.2（versionCode 71102），Play 更新于 2026-12-01 |
| 开发者 | OHMAE Ryosuke（mm2d，个人开发者），2013 年 4 月上线 Play |
| 体积 | base APK 10,036,010 B（9.57 MiB）+ 4 个 split（arm64/xxhdpi/zh 等约 140 KB），合计约 **10.2 MB**（AppBrain 记 5.09 MB，口径不同） |
| SDK | minSdk **32**（Android 12，与我们同门槛）；targetSdk / compileSdk **37**（Android 17） |
| 技术栈 | R8 混淆（共 **10,592** 个类，仅 10 个保留 `net.mm2d.orientation` 包名）；AndroidX / Material / Room3 / WorkManager / DataStore / **Firebase**（Analytics、Crashlytics、Perf、RemoteConfig、Installations、ABT、datatransport）/ Play Core / **AdMob（Google Mobile Ads SDK，含 Chromium/WebView 相关 223 个类）**；**无 Play Billing 类** |
| 语言 | 默认英文 + 多语言（`locales_config`）；**简体中文完整**（zh split 150 条字符串，界面/通知全中文） |
| Play 表现 | **1000 万+ 下载**（10L+），**4.4 分**（约 9.06K 条评价；不同区服 4.4–4.6、7–9K 条），免费、**含广告**、无内购 |
| 数据安全声明（Play） | 可能**收集并共享**：位置信息、个人信息及其他 3 类数据（广告/分析 SDK 所致） |
| 权限清单（15 项） | `INTERNET`、`RECEIVE_BOOT_COMPLETED`、`SYSTEM_ALERT_WINDOW`、`FOREGROUND_SERVICE`、`POST_NOTIFICATIONS`、`PACKAGE_USAGE_STATS`、`FOREGROUND_SERVICE_SPECIAL_USE`、`AD_ID`、`ACCESS_NETWORK_STATE`、`READ_BASIC_PHONE_STATE`、`WAKE_LOCK`、`BIND_GET_INSTALL_REFERRER_SERVICE`、`ACCESS_ADSERVICES_ATTRIBUTION`、`ACCESS_ADSERVICES_AD_ID`、`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`。**没有 `WRITE_SETTINGS`，没有 `BILLING`** |

> 安装包为 split 交付：`base.apk`（代码 2 个 dex 共 9.6 MB 未压缩 + 资源）+ `split_config.arm64_v8a` / `xxhdpi` / `zh` 等。安装后 `primaryCpuAbi=arm64-v8a`。

---

## 2. 功能地图（实测）

主界面从上到下：标题栏（`旋转控制` + `v7.11.2` 胶囊 + 溢出菜单）→ **一排 6 个圆形方向按钮** → 折叠箭头 → 状态横幅（按需出现）→ **状态卡（待机中/运行中 + 开始/停止）** → **四个页签（外观 / 按应用 / 诊断 / 设置）** → 广告位 → **最近使用的应用**（横向 4 个 App 图标）。

| 区域 | 内容 | 实测行为 |
|---|---|---|
| 主界面 · 按钮排 | 默认 6 个：不指定 / 竖屏 / 横屏 / 反向竖屏 / 反向横屏 / 设置 | 点一下立即生效（与通知栏同一套控制面板）；当前项填充蓝底；**全部自绘 View，无 rid 无 desc** |
| 主界面 · 状态卡 | `待机中` + `开始` ↔ `运行中`（蓝底）+ `停止` | 点「开始」才拉起前台服务并请求通知权限；点「停止」服务、通知、overlay 全清 |
| 主界面 · 最近使用的应用 | 最近 4 个 App（系统桌面 / ChatGPT / 设置 / 屏幕旋转…） | **点任意一个直接进入该应用的「按应用」方向设置页**（实测点「屏幕旋转」→ `com.screenrotator3.app` 的 15 项设置页），是按应用规则的快捷入口 |
| 外观（页签） | 5 个配色（前景色/背景色/选中时前景色/选中时背景色/基色）+ `系统主题` / `重置主题`；**15 个可选按钮的网格**（竖屏、横屏、反向竖屏、反向横屏、不指定、全自动、竖屏自动、横屏自动、左侧躺、右侧躺、倒立、全向、顺方向、反向、设置）＋ `?` →「设置项说明」＋ `重置按钮布局`；`图标形状`（圆/六边形/圆角方形/泪滴）；`将状态栏图标设为透明` 开关 | 已选项高亮带对勾，顶部 6 圆实时预览；**最多 6 个、最少 1 个**（资源文案 `toast_select_item_max/min`）；选中任何传感器类项时底部弹出深色警告条：**"竖屏自动、横屏自动、左侧躺、右侧躺、倒立、全向、顺方向和反向监控加速度计。功耗可能会增加。"**；`重置按钮布局` / `重置主题` 均带二次确认弹窗；实测把「设置」换成「全向」、「竖屏自动」换成「横屏自动」成功，`重置按钮布局` 后恢复默认 6 项 |
| 按应用（页签） | 顶部总开关；`搜索应用`；排序（应用名称 / 包名 / 安装更新时间 / 最近使用）；筛选 chips：`有启动图标`、`有单独设置`；重置全部图标（带确认弹窗）；列表（图标 + 应用名 + 包名 + 已设方向徽标） | 点应用进入同一套 15 项 + `删除设置`（说明："删除所选应用的单独设置，并遵循全局设置。"）。实测 ChatGPT 设「横屏」后列表行尾出现 `横屏` 徽标；重置全部后徽标消失。**依赖「使用情况访问」权限**（`PACKAGE_USAGE_STATS`） |
| 诊断（页签） | `测试方向`：14 个模式（除「设置」）；`判定结果`（等待判定/…）；圆形罗盘仪表（四向图标 + 边界缓冲 ±5° + 平放保持方向图例）；实时加速度计 X / Y / Z 与 `角度`（实测平放：X +0.06 / Y −0.06 / Z +9.79 / 134.7°） | 打开即注册加速度计（采样 66667 µs ≈ 15 Hz）；用于解释"当前姿态下各传感器模式会判成什么方向"，**不改变系统方向** |
| 设置（页签） | `应用主题`（跟随系统 / 浅色 / 深色）；`根据电源类型控制` 开关；`连接电源时的屏幕方向`；`连接耳机时的屏幕方向`；`系统设置警告` 开关（默认开）；`通知隐私` 开关（公开信息 / 私密信息通知）；`通知设置`；`应用信息` | 打开 `根据电源类型控制` 后，单个「连接电源」拆成 **连接有线电源 / 连接无线充电 / 连接底座 / 连接耳机** 4 项，各自弹同一套 15 项选择页并回显徽标（实测给"连接有线电源"设「横屏」→ 行尾 `横屏`，再用 `删除设置` 清除、开关关回）。**插拔电源/耳机/底座的实际触发未验证** |
| 溢出菜单 | 开源许可 / 隐私政策 / 给开发者发邮件 / 分享此应用 / Google Play 商店 | 无「隐私选项」「评分」入口（资源里存在 `dialog_*_review`、"您满意吗？"评分弹窗，本次未触发） |
| 系统入口 | 通知栏控制面板、桌面微件（`WidgetProvider`，240×30 dp 横条，与通知同为 `res/layout/notification.xml`，0x7f0b0026）、快捷设置磁贴（`ControlTileService`，`QS_TILE`） | 通知栏与主界面按钮排实测通过；微件/磁贴仅静态确认（未在桌面/控制中心添加实测） |

**15 种按钮项（= Play 描述里的 14 种方向 + 「设置」按钮）**：竖屏、横屏、反向竖屏、反向横屏（固定方向，overlay 直接请求）；不指定（移除 overlay，遵循当前应用原本方向）；全自动（系统控制传感器）；竖屏自动、横屏自动（固定竖/横 + 传感器自动翻转）；左侧躺、右侧躺、倒立（相对传感器左/右/翻转 180°）；全向（应用自己读传感器在四向间旋转）；顺方向、反向（只在顺/反向间随传感器转）；设置（按钮项，点击拉起 App）。

---

## 3. 首次启动与权限路径

本机实例在测试前已由用户授予 **悬浮窗**、**使用情况访问**，通知权限未授（状态栏可见"通知已被禁用"横幅）。结合清单/资源/实测，权限路径如下：

1. **悬浮窗（必需）**：`SYSTEM_ALERT_WINDOW`，Play 描述明说"必需：在其他应用之上显示——用于显示透明的控制界面，请求更改屏幕方向"。缺权限文案：`需要权限 / 要运行此应用，需要允许"显示在其他应用上层"权限。`（Android Go 有专门提示）。实现是"透明、无尺寸、不可触摸"的覆盖层——**和我们的原理说明几乎一致**。
2. **使用情况访问（可选）**：`PACKAGE_USAGE_STATS`，仅"按应用"自动切换用；缺权限弹窗：`需要权限 / 要使用此功能，需要允许监控其他应用使用情况的权限（使用情况访问权限）。`
3. **通知权限**：Android 13+ 运行时权限。**不是首启就要**——未授时主界面顶部出现警告条"通知已被禁用。请允许发送通知以显示控制面板。"＋`设置`按钮；**点「开始」启动服务时才弹系统原生运行时弹窗**「允许"旋转控制"发送通知？拒绝 / 始终允许」（实测点「始终允许」后横幅消失、服务进入「运行中」）。
4. **系统自动旋转警告**：`系统设置警告` 开关默认开；当系统自动旋转关闭时，主界面状态卡下方出现深色横幅：**"请启用系统的自动旋转设置。否则，可能无法旋转到反向等方向。"**（实测 `accelerometer_rotation=0` 时出现，实测设回 1 后消失；但实测反向竖屏/横屏在自动旋转关闭时依然生效，文案偏保守）。
5. **Android 16+ 大屏设备提示**：资源里有专门对话框（平板/折叠屏/桌面显示器上方向可能不生效，属 OS 规范变更，应用无法修复）。
6. 无隐私政策同意页；隐私政策只在溢出菜单。

---

## 4. 核心体验：方向控制与服务生命周期（实测）

### 4.1 原理与窗口参数（dumpsys 实测）

与 Control Screen Orientation 的"写系统设置"不同，**旋转控制走的是和 ScreenRotator3 一样的 overlay 仲裁路线**：

```
Window{… u0 net.mm2d.android.orientationfaker}:            ← 无 Activity 名，纯 overlay 窗口
  mOwnerUid=10404 appop=SYSTEM_ALERT_WINDOW
  mAttrs={(0,0)(0x0) … ty=APPLICATION_OVERLAY fmt=TRANSLUCENT
          or=SCREEN_ORIENTATION_LANDSCAPE alpha=0.8
          fl=NOT_FOCUSABLE NOT_TOUCHABLE NOT_TOUCH_MODAL LAYOUT_NO_LIMITS HARDWARE_ACCELERATED}
```

- **0×0 尺寸、alpha=0.8、`LAYOUT_NO_LIMITS`**；仅用 `or` 字段请求方向；切换方向 = 更新同一窗口参数（实测 `or` 依次变为 `SCREEN_ORIENTATION_LANDSCAPE / REVERSE_PORTRAIT / REVERSE_LANDSCAPE / PORTRAIT`）。
- 选 **「不指定」= 直接移除 overlay 窗口**（实测验证：窗口列表里只剩 MainActivity；重新选固定方向时重新创建、窗口 token 变化），不是保留窗口写 UNSPECIFIED。服务与通知保持。
- 系统 `accelerometer_rotation / user_rotation` **未被应用修改**（应用无 `WRITE_SETTINGS`、dex 里也没有 `accelerometer_rotation` 字符串）。

### 4.2 五个「固定/基础」方向实测（全部生效）

| 操作 | `mCurrentRotation` | overlay `or=` | 备注 |
|---|---|---|---|
| 在通知栏控制条点「横屏」 | `ROTATION_90` | `LANDSCAPE` | 通知中心不收起，直接转；整排按钮跟着横过来 |
| 点「反向竖屏」 | `ROTATION_180` | `REVERSE_PORTRAIT` | 本机支持 180° |
| 点「反向横屏」 | `ROTATION_270` | `REVERSE_LANDSCAPE` | |
| 点「竖屏」 | `ROTATION_0` | `PORTRAIT` | 系统自动旋转关闭时同样生效 |
| 点「不指定」 | 移除 overlay；自动旋转开时回 `ROTATION_0` | 无窗口 | 见 4.3 的 HyperOS 陷阱 |

### 4.3 系统自动旋转关闭时（HyperOS 实测坑，与所有 overlay 方案共有）

- 自动旋转关（`accelerometer_rotation=0`、`user_rotation=0`）时：主界面挂警告条；固定方向（竖屏/横屏/反向竖屏/反向横屏）**仍能锁**，但「不指定」释放后**屏幕不会回到原来的竖屏**：
  - 实测 A：锁「横屏」→ `ROTATION_90`、`user_rotation` 仍 0；点「不指定」→ overlay 消失，**屏幕停在 `ROTATION_90`，`user_rotation` 变成 1**。
  - 实测 B：锁「反向竖屏」→ 180 → 点「竖屏」→ 0（此时 `user_rotation` 变成 2）→ 点「不指定」→ **屏幕停在 `ROTATION_180`**。
- 说明：应用没有 `WRITE_SETTINGS`，写 `user_rotation` 的是 HyperOS 系统层对 overlay 强制旋转的"持久化"；**我们同机制在 HyperOS 上也会遇到**。对用户的直接观感是："自动旋转关着的时候，点『不指定』屏幕还横着/倒着"。这是一个值得我们在文案或产品逻辑上处理的点（见 §11）。

### 4.4 传感器类模式（平放实测，未能物理倾斜）

真机平放在桌面，无法模拟"躺/倒立"，只测到平放姿态下的行为（倾斜后的判定可信度有限，故不展开）：

- **全向**：选中后服务注册加速度计 **samplingPeriod=200000 µs（5 Hz）**；无 overlay、不写设置；平放时保持当前方向（`ROTATION_0`）。说明它是"应用自己读传感器 → 动态请求方向"的实现（与文案"应用程序控制"一致）。
- **竖屏自动**：选中后 **overlay 直接请求 `REVERSE_PORTRAIT`，屏幕转到 `ROTATION_180`（倒过来的竖屏）**——平放姿态下的可选结果，两次复现；此时自动旋转关闭也照样转。**横屏自动**：overlay 请求 `LANDSCAPE`，转 `ROTATION_90`。两者同为"自动翻转"却在平放时选了不同的朝向，行为不对称、普通用户难以预期。
- **全自动**：资源描述"通过传感器（系统控制）在所有方向上旋转"，界面叫"全自动"（按文案应是把方向交还系统自动旋转）；本次未单独实测。
- 诊断页打开时会以 66667 µs（≈15 Hz）读加速度计，用于罗盘仪表与"判定结果"。

### 4.5 服务生命周期与强杀

- 前台服务 `MainService`：`foregroundId=10`，`foregroundServiceType=specialUse (0x40000000)`，`PROPERTY_SPECIAL_USE_FGS_SUBTYPE="control device orientation"`；通知 `channel=CONTROL`（名称"旋转控制"）、**importance=2（LOW，静默）**、`ONGOING|NO_CLEAR|FOREGROUND_SERVICE`、`groupKey=silent`、`vis=PUBLIC`（`通知隐私` 可改）、自定义 RemoteViews（`res/layout/notification.xml`，与桌面微件同布局）。
- **通知条外观**：`[小圆：应用/当前状态图标] [不指定][竖屏][横屏][反向竖屏][反向横屏][设置] [展开箭头]`，选中项蓝底；HyperOS 默认把它收纳进通知中心「更多通知」（点进去可见整排 6 键，实测），和我们的控制条同等待遇。
- 点「开始」→ 服务启动、通知出现、状态卡变蓝「运行中」；点「停止」→ 服务/通知/overlay 全清、状态卡回「待机中」，系统设置不变。
- **强杀（`am force-stop`，横屏锁定中）**：overlay 随进程消失 → 屏幕立刻回 `ROTATION_0`，**无残留锁定、无系统设置残留**，通知与服务消失，自动旋转设置未被改。重开 App（桌面图标）→ 自动拉起服务并按上次全局模式（横屏）**补锁**回 `ROTATION_90`、状态「运行中」。
- **开机自启**：`WakeUpReceiver` 监听 `BOOT_COMPLETED / LOCKED_BOOT_COMPLETED / MY_PACKAGE_REPLACED / USER_PRESENT`；未重启手机，未验证重启补锁。
- Play 评论存在"service stops working often even with Battery Optimization deactivated""unable to read gyroscope on Pixel 7 … automatic functions don't work"等反馈，说明其后台稳定性与传感器兼容也并非无懈可击。

### 4.6 横屏下的主界面

实测把全局方向锁到横屏后打开 App：主界面只排下标题、按钮排、状态卡和四个页签，**广告位与"最近使用的应用"被挤出屏幕需要滚动**；外观页横屏只露出顶部按钮排与颜色行，网格需滚动才能看到。对比我们专门做的 `layout-land` 一屏五点，竞品的横屏适配明显粗糙。

---

## 5. 按应用自动切换（实测）

- 流程：`按应用` 页签 → 搜索/排序/筛选 → 点应用 → 选方向（15 项之一）或 `删除设置` → 返回列表，行尾出现方向徽标。需先授「使用情况访问」。
- 实测（ChatGPT 设为「横屏」）：切到 ChatGPT（`monkey` 启动）后 ~2–4 s 内出现 overlay `or=SCREEN_ORIENTATION_LANDSCAPE`、屏幕转 `ROTATION_90`；按 HOME 回桌面 → overlay 移除、屏幕回 `ROTATION_0`（桌面无单独规则）。
- 实测（ChatGPT 设为「全向」）：切到 ChatGPT 后服务注册 5 Hz 加速度计、无 overlay（平放保持）；设为「竖屏自动」：overlay 请求 `REVERSE_PORTRAIT` → `ROTATION_180`（见 4.4）。
- 全局模式与按应用规则并存：全局选「不指定」（无 overlay）时，ChatGPT 的按应用规则依然生效（实测）；按应用「删除设置」说明"遵循全局设置"。
- 全部按应用设置可通过列表右上角图标一键重置（确认弹窗："将重置所有每个应用程序的设置。确定要继续吗？"），实测重置后徽标清零。

---

## 6. 商业化与广告（实测 + 静态）

- **无内购**：清单无 `BILLING`、dex 无 `com.android.billingclient`；全部功能（含磁贴/微件/按应用/主题/诊断）免费。
- **有广告**：AdMob（`com.google.android.gms.ads.APPLICATION_ID = ca-app-pub-3057634395460859~4653069539`；新 Google Mobile Ads SDK `com.google.android.libraries.ads.mobile.sdk` + Chromium/WebView 223 个类；Firebase Analytics/Crashlytics/Perf/RemoteConfig/Installations/ABT/datatransport；Play Core）。
- **实测广告表现**：主界面「四个页签」与「最近使用的应用」之间是一块 **约 800×690 px 的大白框，始终显示加载圈**（测试网络下一直没加载出内容）；外观页底部、按应用页底部、诊断页底部同样是带加载圈的白色广告占位。进程里可见绑定的 `org.chromium.content.app.SandboxedProcessService0`（WebView/Chromium 渲染进程）。对国内无 GMS/广告不可达的设备来说，这块就是**常驻空白占位 + 重试**，观感与耗电都不友好。
- Play 数据安全标注：**收集并共享 位置信息、个人信息及其他 3 类数据**（广告/分析 SDK）。

---

## 7. 技术实现要点（静态）

- 仅 10 个类保留 `net.mm2d.orientation` 包名：`App`、`view.MainActivity`、`service.MainService`、`service.WakeUpReceiver`、`control.ControlTileService`、`control.OrientationReceiver`、`view.widget.WidgetProvider`、`room.PackageSettingsDatabase(_Impl)`、`settings.Key$Menu`；其余业务类被 R8 混淆为短名（sensorservice 里进程名 `j61`）。
- **方向控制**：唯一通道是 overlay `LayoutParams.screenOrientation`（见 4.1）；没有 `WRITE_SETTINGS`，不碰 `accelerometer_rotation / user_rotation`。`不指定`=移除窗口；固定方向=改 `or`。
- **控制面板（通知条/微件/主界面按钮排）**：同一套"圆按钮 RemoteViews"（`res/layout/notification.xml`，0x7f0b0026，同时是微件 `initialLayout`，内含 `layout_remote_views.xml` 按钮条；微件最小 240×30 dp、`updatePeriodMillis=86400000`、`widgetCategory=home_screen`）；按钮点击走 `OrientationReceiver`（`ACTION_ORIENTATION`，受 signature 级自定义权限 `net.mm2d.android.orientationfaker.permission` 保护，`exported=false`），通知外包 `PendingIntent`。布局上限 6 个、至少 1 个。
- **按应用**：`Room`（`PackageSettingsDatabase`）+ DataStore + WorkManager；`PACKAGE_USAGE_STATS` 查前台应用 → 命中规则时增删 overlay；`最近使用的应用`用同一套 UsageStats 取最近 4 个应用并直达其规则页。
- **前台服务保活**：`specialUse` 前台服务 + `BOOT_COMPLETED/LOCKED_BOOT_COMPLETED/MY_PACKAGE_REPLACED/USER_PRESENT` 广播唤醒（`WakeUpReceiver`）；`MainService` 带 `permission=` 自定义签名权限、`exported=false`。
- **传感器模式**：`SensorManager` 加速度计（5 Hz 业务 / 15 Hz 诊断），按自研算法（±5° 边界缓冲、平放保持）决定目标方向并更新 overlay；`竖屏自动/横屏自动/左侧躺/右侧躺/倒立/全向/顺方向/反向` 任一被加入面板即弹出"监控加速度计，功耗可能增加"警告。
- **权限与合规**：`FOREGROUND_SERVICE_SPECIAL_USE` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE="control device orientation"`；`data_extraction_rules` / `full_backup_content`；`allowBackup` 默认。R8 混淆但资源/中文文案完整。
- **包体构成**：10,592 类里自有具名 10 个 + 混淆业务类，其余是 AndroidX / Material / Room / WorkManager / Firebase / Play Core / AdMob / Chromium（223 类）/ protobuf / crypto 等；base APK 9.57 MiB。

---

## 8. 主要弱点（按可利用程度排序）

1. **广告位重、依赖 GMS 生态**：主界面中部一整块广告占位，测试网络下永远转圈；Firebase + AdMob + WebView 让包体到 ~10 MB、进程常驻、Play 数据安全要申报"收集/共享 5 类数据"。国内无 GMS 设备上广告位只是空白与重试，与其"免费无内购"的口碑形象相悖。→ 我们"无广告、无网络权限、238 KB"可直接打。
2. **可访问性/自动化几乎为零**：主界面按钮排、四个页签、颜色圆点、外观网格全是自绘 `View`，**没有 resource-id，也没有 contentDescription**（uiautomator 里是一排空节点）；TalkBack 与第三方自动化都不可读。对普通触屏用户无碍，但作为工具类应用是明显短板。
3. **15 种模式认知门槛高、平放判定反直觉**：躺姿/倒立/顺方向/反向/全向/竖屏自动/横屏自动……需要"设置项说明"和"诊断"两页来教学；实测平放时「竖屏自动」判成 `REVERSE_PORTRAIT`（180° 倒屏）而「横屏自动」判成 `LANDSCAPE`（90°），两者不对称，普通用户点一下就可能得到"倒过来的屏幕"。Play 评论也提到"automatic functions don't work"。
4. **系统自动旋转关闭时的割裂体验**：警告条从「运行中」挂到「待机中」；文案只说"可能无法旋转到反向等方向"但固定方向其实都能用；更关键的是「不指定」释放后屏幕停在最后方向（HyperOS 把强制方向写进 `user_rotation`），用户会以为"点了不指定没反应/怎么还是横的"。
5. **额外索要"使用情况访问"**：按应用自动切换这一核心卖点依赖 `PACKAGE_USAGE_STATS` 敏感权限，部分 ROM 会回收、用户会警惕；缺权限时只在点进「按应用」才提示。
6. **横屏适配粗糙**：主界面横屏时广告位与"最近使用的应用"被挤出屏外；外观页横屏只看到按钮排和颜色行，网格要滚动；页面内多处是整屏切换的 Activity（外观/按应用/诊断/设置各自带返回箭头），返回路径比我们的"底部面板"更重。
7. **首屏信息密度高、视觉噪音大**：标题+版本胶囊+6 圆按钮+折叠箭头+状态卡+4 页签+大广告位+最近使用+多层提示条，一屏塞了太多东西；对比我们"五张卡片 + 一个菜单"的克制。
8. **通知控制条在 HyperOS 默认被收进「更多通知」**：与我们同等待遇（不是竞品劣势，也不是优势；设置"不收纳"后即可常驻主区域，属系统策略）。
9. **微件改版有争议**：AppBrain 抓到的近期评论抱怨某次更新"缩小 widget、移除功能"（原文：widget size reduction…removed much of the functionality），说明其入口设计并非一直受认可；磁贴/微件我们本次未实测，不评价其质量。
10. **强杀/省电杀后的体验**：强杀本身干净（overlay 自动释放），但**重开 App 前没有任何提醒**，用户只会觉得"锁怎么没了"；Play 评论有"服务经常停"的抱怨——这是 overlay 前台服务的共性风险，我们靠"状态真话 + 自动补锁"已做得更好，可继续强化说明。

---

## 9. 与 ScreenRotator3 对比

| 维度 | 旋转控制 / Screen Orientation Control 7.11.2 | ScreenRotator3（当前 main 1.0.2.14） |
|---|---|---|
| 装机/口碑 | 1000 万+，4.4 分（~9.06K 条），2013 年起 | 新品 |
| 体积 | ~10.2 MB 安装包（base 9.57 MiB），10,592 类 | **约 238 KB APK（Play 变体）/ 259 KB AAB**（约 1/40） |
| 系统覆盖 | Android 12+（minSdk 32），targetSdk 37 | Android 12+（minSdk 31），targetSdk 36 |
| 锁方向原理 | 0×0、alpha 0.8 透明 `APPLICATION_OVERLAY` 的 `screenOrientation`，**不改系统设置** | 1×1、alpha 0 透明 `APPLICATION_OVERLAY` 的 `screenOrientation`，**不改系统设置** |
| 异常退出副作用 | 无残留（overlay 随进程释放，实测强杀即回正） | 无残留（同机制） |
| 权限 | 15 项：悬浮窗、通知、使用情况访问、自启、网络、广告追踪等 | **4 项：悬浮窗、通知、前台服务 ×2；无网络、无使用情况访问** |
| 方向选项 | **15 项**（14 方向 + 设置）：基础 4 + 不指定 + 自动 3 + 躺姿/倒立/全向/顺方向/反向 | **5 项**：跟随系统、竖屏、反向竖屏、横屏、反向横屏（图标带朝向锚点） |
| 按应用自动切换 | **有**（总开关、搜索、4 种排序、2 种筛选、重置确认、徽标、删除设置、最近使用快捷入口） | 无 |
| 通知栏控制条 | 免费，**1–6 键可自定义 + 5 色配色 + 4 种图标形状 + 主题**，静默通道（LOW） | 免费，固定 5 键、无自定义，通道 DEFAULT、带主题色 |
| 桌面微件 | **有**（240×30 dp 横条，同通知布局） | 无 |
| 快捷设置磁贴 | 有（`ControlTileService`，未实测） | 有（5 行方向选择面板 + 状态副标题） |
| 桌面长按快捷方式 | 无 | **有**（4 个静态快捷方式） |
| 悬浮球 | 无 | **有**（罗盘控制盘，可拖拽吸边） |
| 电源/耳机/底座触发 | **有**（有线/无线/底座/耳机 4 项，可关） | 无 |
| 诊断/教学 | **有**（诊断罗盘 + 实时角度 + 设置项说明 + 耗电警告） | 无（仅 README 原理说明） |
| 首屏结构 | 标题+按钮排+状态卡+4 页签+广告位+最近应用，信息密度高 | 1+2×2 Bento 五张卡 + 状态胶囊 + 右上角菜单 |
| 横屏布局 | 未适配（内容被挤出屏） | 专用 `layout-land` 一屏五点 |
| 服务生命周期 | 手动开始/停止；强杀后重开 App 自动补锁；自启广播 | 自动补锁；无手动停止（切"跟随系统"释放）；磁贴/控制条按需 |
| 广告/内购 | **AdMob 广告**（主界面大块占位，国内转圈），无内购 | **无广告、无内购、无 INTERNET 权限** |
| 隐私 | Play 数据安全：收集/共享 位置、个人信息等 5 类；隐私政策在溢出菜单 | 首启隐私政策同意弹窗；无网络权限 |
| 语言 | 中文完整 + 多语言 | 中英双语，跟随系统 |
| 可访问性 | 自绘 View 无 rid 无 desc | （非本次对比项） |

---

## 10. 可借鉴 / 可行动项

**建议优先（按 ROI）：**

1. **按应用自动切换**——这是竞品最宽的功能护城河，也是我们与它的最大差距。值得抄的体验细节：①页签/入口有总开关，关掉即全部忽略规则；②搜索 + 排序（名称/包名/安装时间/最近使用）+ 筛选（有启动图标/有单独设置）；③应用行显示"图标+名+包名+当前规则徽标"；④单应用规则页第一项是「删除设置（遵循全局设置）」；⑤列表右上角一键重置带确认；⑥**主界面底部"最近使用的应用"点一下直达该应用的规则页**（我们若做，可放进菜单或状态卡附近，避免首屏变挤）。注意：`PACKAGE_USAGE_STATS` 属敏感权限，Play 需申报用途、国内商店也要合规说明；务必做成"不授权也能用全局功能"，并在授权前用一句话讲清"仅用于识别当前前台应用"。
2. **通知控制条/微件的按钮自定义**——不必做 15 项，先做"**从我支持的 5 个方向里选 4–5 个放进控制条**"或"可选停止/自动位"，成本低、感知强；预算允许再加"选中色/背景色"。
3. **桌面微件（240×30 dp 横条，与通知同一 RemoteViews）**——复用我们现有 `notification_controls.xml` 即可，用户不必下拉通知/控制中心就能一键切；这是竞品有而我们缺的"常驻桌面"入口。
4. **诊断/自检页（简化版）**——竞品用罗盘 + 实时 X/Y/Z + 角度来解释"为什么没转/会转成什么"，既降困惑又显专业。我们的"状态真话"（已锁定/未生效）已领先，可再加一页：当前系统方向、是否缺权限、传感器角度、最近一次切换日志。也是 ASO/评论区的加分项。
5. **"跟随系统/不指定"在 HyperOS 关自动旋转时的提示**——竞品的坑我们同样会遇到（实测：自动旋转关时点"不指定"，屏幕停在最后方向）。可在切到"跟随系统"时若检测到 `accelerometer_rotation=0`，用一句提示说明"系统自动旋转已关闭，屏幕将停在当前方向，可在系统设置中开启自动旋转"，避免用户以为失效。
6. **躺姿/倒立/自动翻转等传感器模式（评估）**——竞品的差异化场景词（躺着看手机、碎屏、充电口在上的床头用法），适合做"高级模式"折叠在菜单里，而不是像竞品那样和基础模式平铺；若做，先把平放/边界（±5°、平放保持）的判定逻辑与文案做对，别复现"竖屏自动倒过来"的反直觉行为。需要处理耗电提示（竞品的"监控加速度计，功耗可能增加"警告条可直接借鉴）。
7. **触发式方向（连接电源/无线充/耳机/底座）**——小成本高感知的场景功能（"插上电自动横屏当床头钟/相框"），可评估放到菜单高级项；竞品的"根据电源类型控制"命名与分项拆解（有线/无线/底座/耳机）值得照抄。
8. **服务状态卡（待机中/运行中 + 开始/停止）**——竞品把"服务在不在跑"做成显眼的状态卡和可点的开始/停止，比我们藏在菜单里的"通知栏控制条"开关更直白；但我们的自动补锁更省心，**不要**学它"必须手动开始"。

**不建议学：**

- 首屏中部的大块广告位与 AdMob/Firebase/WebView 全家桶（包体 ×40、隐私声明压力、国内空转）。
- 把 15 个方向模式平铺给普通用户（认知过载）。
- `0×0 + alpha 0.8 + LAYOUT_NO_LIMITS` 的 overlay 写法（我们 `1×1 + alpha 0 + 最小 flag` 更规范，也满足 Android 12+ 不可信覆盖层规则）。
- 把所有交互做成无 id / 无 contentDescription 的自绘 View。
- 用 `PACKAGE_USAGE_STATS` 做不可替代的前置条件。
- 只做中文以外的"多语言外壳"而把高级功能藏在 4 层页面后。

**ASO/商店文案可打的差异点与场景词**：竞品 Play 描述已覆盖 YouTube/流媒体/游戏/阅读/躺着用/碎屏/充电口等场景（评论里也大量出现"救了我的充电口""LCD 碎了要一直转""给不支持横屏的游戏强制横屏"），我们的商店文案可以正面覆盖这些场景词，同时用对比点打它：**无广告、无网络权限、238 KB、中文原生、磁贴选择面板/悬浮球/桌面快捷方式、横屏专用布局**。品牌词可覆盖"旋转控制 / Orientation Control / Screen Orientation Control / 强制横屏 / 方向锁定"。

---

## 11. 实测证据索引（`.workbuddy/tmp/competitor_rotation/`）

- `01_launch.png` 主界面首屏（通知未授时的横幅、6 圆按钮、待机中/开始、四页签、广告占位、最近使用）
- `02_design.png` / `crop_design_grid.jpg` 外观：5 个配色、15 项网格（已选 6 项）、系统主题/重置主题
- `03_design_scrolled.png` 外观下半：图标形状、将状态栏图标设为透明、底部加载中的广告位
- `05_design_help.png` / `06_design_help2.png` 设置项说明（14 项逐条解释）
- `09_each_app.png` 按应用列表（搜索/排序/筛选/重置）；`10_app_select.png` 单应用 15 项选择页；`11_after_app_pick.png` 行尾「横屏」徽标
- `12_diagnostics.png` / `13_diagnostics2.png` 诊断页（罗盘仪表、±5° 图例、X/Y/Z、角度 134.7°）
- `14_settings.png` / `15_settings_power.png` / `16_power_dialog.png` / `17_settings_after_power.png` 设置页、电源类型控制前后、有线电源选择页、徽标
- `18_overflow.png` 溢出菜单；`19_after_start.png` 点「开始」触发的系统通知权限弹窗；`20_service_started.png` 运行中
- `21_shade.png` 通知中心（控制条在「更多通知」里）；`22_more_notif.png` / `crop_notif_row.jpg` 展开后的 6 键控制条
- `23_after_landscape_btn.png` / `24_rev_portrait.png` / `25_rev_landscape.png` 通知栏点按生效（90/180/270）
- `26_main_rev_land.png` 横屏下的主界面；`28_autorotate_off.png` 自动旋转关闭警告条
- `35_main_now.png` / `38_main_panel_custom.png` / `39_main_full_panel.png` 自定义按钮排（换入「全向」「竖屏自动」）
- `37_design_select_full.png` 选中传感器项后的耗电警告条；`40_after_full_sensor.png` 全向被选中
- `45_after_relaunch.png` 强杀重开后自动补锁横屏；`47_reset_layout_dialog.png` / `50_reset_each_app_dialog.png` 重置确认框
- `53_recent_app_tap.png` 最近使用点「屏幕旋转」直达其按应用设置页
- APK 与静态产物：`orientationfaker_base.apk`、`of_split_config.arm64_v8a.apk`、`of_split_config.zh.apk`、`of_split_config.xxhdpi.apk`、`manifest_tree.txt`、`res_zh.txt`、`classes_all.txt`、`own_classes.txt`、`dexout/`
