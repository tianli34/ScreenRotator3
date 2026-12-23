# 竞品分析：Rotation / 屏幕旋转方向控制（com.pranavpandey.rotation）v29.4.0

> 分析日期：2026-12-21
> 说明：用户口述的「Rotition」经真机核对即本应用 **Rotation**（应用内名称 Rotation，副标题「屏幕方向管理器」，Play 中文标题「Rotation: 屏幕旋转方向控制」，包名 `com.pranavpandey.rotation`）。
> 方法：真机安装使用（HyperOS 3.0.5.0 / Android 15，Redmi 23049RAD8C，1080×2400 @440dpi，zh_CN；adb / dumpsys 校验系统状态、窗口参数、服务与通知）+ APK 静态分析（aapt2 / dexdump / 资源与字符串提取）+ Google Play 公开信息。
> 实测截图与 APK 副本存于 `.workbuddy/tmp/competitor_rotition/`（不入库）。测试结束后已恢复设备：停止服务并清除竞品数据（`pm clear`）、收回使用情况访问、无障碍服务还原为仅「超级小爱」、`accelerometer_rotation=0 / user_rotation=0`、动画缩放恢复 1、回桌面；未卸载应用。

## 0. 一句话结论

这是**功能最全、但也是「最重、最贵、最绕」的屏幕方向管理器**：Play 1000 万+ 下载、4.4 分（约 5 千条评价），15 种方向模式 + 按应用/呼叫/锁屏/耳机/充电/底座/折叠屏铰链触发 + 事件优先级 + 悬浮球按需旋转 + 2 个桌面小部件 + 2 个磁贴 + 快捷方式 + 通知切换 + 动态主题引擎 + 备份还原 + Tasker/Locale 扩展（40+ 动作）+ 7 页教程 + 6 项安装向导 + 内置帮助/诊断。技术上走**三条腿**：透明 overlay 的 `screenOrientation`（主通道，`1×1`、`alpha 0.8`、`APPLICATION_OVERLAY`，开无障碍后改走 `ACCESSIBILITY_OVERLAY`）、`WRITE_SETTINGS` 改 `accelerometer_rotation`（「开启/关闭自动旋转」等系统默认类模式）、以及可选的无障碍服务（按应用识别/锁屏强制/锁方向）。代价同样明显：**包体 10.3 MB（约 8,571 个类，AdMob/GMS/Chromium/Gson 全家桶）、常驻内存 PSS 约 131 MB（我们约 18 MB）、25 项权限、AdMob 广告 + Rotation Key 内购（按需旋转/通知弹窗/数据备份/扩展/去广告 5 项付费）**，国内无 GMS 设备上点「购买」会被导去小米商店→浏览器搜索、拿不到价格；中文是机翻且存在**开关短标签互换**（`关闭自动旋转` 的短标签叫「开启」、`开启` 的短标签叫「关闭自动旋转」）、「倒车自动」「力传感器」「按需旋转平铺」等错译；无障碍弹窗宣称「不会访问窗口内容」但配置里 `canRetrieveWindowContent=true`；强杀后**不会自动补锁**、重开 App 显示「Rotation服务没有运行」需手动点「启动」，且它改过的系统自动旋转设置（0→1）不会还原。对比我们：**极小包体（约 1/40）、无广告无网络权限、内存约 1/7、中文原生、5 个模式直给不绕、跟随系统不写系统设置、强杀后重开自动补锁**；差距最大仍是**按应用自动切换**与**事件触发（充电/耳机/锁屏）**，最值得先抄的是**通知「暂停/恢复」**、**桌面小部件**和**「充电时/耳机时」两个触发条件**。

---

## 1. 基本信息

| 项 | 值 |
|---|---|
| 包名 | `com.pranavpandey.rotation` |
| 应用内名称 / 副标题 / Play 标题 | Rotation / 屏幕方向管理器 / **Rotation: 屏幕旋转方向控制**（英文 Rotation: Orientation Manager） |
| 版本 | 29.4.0（versionCode 374），Play 更新于 2026-09-12；本机安装时间 2026-12-21 10:57 |
| 开发者 | Pranav Pandey（印度个人开发者，`support@pranavpandey.com`，+91 99106 11923） |
| 体积 | 单 APK **10,331,681 B（9.85 MiB）**；单 dex 7,514,956 B；约 **8,571 个类**、8,404 个资源项 |
| SDK | minSdk **32**（Android 12，与我们同门槛）；targetSdk / compileSdk **37**（Android 17） |
| 技术栈 | 自有包 `com.pranavpandey.rotation` **90 个类（未混淆、保留完整包名）** + 自有 UI 库 `com.pranavpandey.android.dynamic.*`（136 类，含 Dynamic Support / Dynamic Theme / Dynamic Billing / Dynamic Engine）；Gson（214 类）；AndroidX / Material / ViewPager2 / Room / WorkManager / DataStore；**AdMob（`com.google.android.gms.ads`，762 个 `com.google.android.*` 类，含 Chromium/WebView 沙箱）**；**Play Billing**（`com.android.billingclient`）；GMS（`GoogleApiActivity`、`datatransport` 等）；**无 Firebase Crashlytics/Analytics 类**（仅 GMS 基础库与 ads） |
| 语言 | 默认英文 + **14 种 locale**（de/es/fr/hi/in/it/ja/ko/pt/ru/tr/zh-CN/zh-TW）；**简体中文为机翻**，见 §8 |
| Play 表现 | **1000 万+ 下载（1M+）**，**4.4 分**（中文区 4,995 条评价，其他区 5.85K 条；不同区服 3.8–4.5），免费、**含广告**、**含内购**（Rotation Key） |
| 数据安全声明（Play） | 「不与第三方分享数据 / 不收集数据」（但免费版描述明说联网权限用于展示广告，且 APK 含 AdMob + 广告 ID 权限） |
| 权限清单（25 项） | `INTERNET`、`ACCESS_NETWORK_STATE`、`SYSTEM_ALERT_WINDOW`、`WRITE_SETTINGS`、`READ_SETTINGS`、`PACKAGE_USAGE_STATS`、`QUERY_ALL_PACKAGES`、`READ_PHONE_STATE`、`RECEIVE_BOOT_COMPLETED`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`POST_NOTIFICATIONS`、`USE_FULL_SCREEN_INTENT`、`VIBRATE`、`WAKE_LOCK`、`com.android.vending.BILLING`、`AD_ID`、`ACCESS_ADSERVICES_AD_ID/ATTRIBUTION/TOPICS`、`GET_TASKS(maxSdk 19)`、`WRITE_EXTERNAL_STORAGE(maxSdk 18)`、`READ_EXTERNAL_STORAGE(maxSdk 18)`、`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`、`com.pranavpandey.theme.permission.DYNAMIC_THEME`、`READ_THEME` |
| 广告/计费 | AdMob App ID `ca-app-pub-9291940052579173~7929093891`，dex 内 **4 个广告位**（`…/1138669730`、`…/1666349276`、`…/4167274248`、`…/5578440333`）；内购商品 **Rotation Key**（`com.pranavpandey.rotation.key`，外部商品，经 Google Play 分发） |

> 安装包为单 APK 交付（非 split），`extractNativeLibs=false`、`supportsRtl=true`、`enableOnBackInvokedCallback=true`、`localeConfig` 指向 `res/xml/locales_config.xml`；`dataExtractionRules/fullBackupContent` 指向同一 xml。

---

## 2. 功能地图（实测）

**首次启动**：`SplashActivity` → **`TutorialActivity`（7 页引导）** → `SetupActivity`（安装向导）→ `HomeActivity`（单 Activity + 抽屉 + 多 Fragment 页：主页 / 条件 / 设置 / 支持 / 关于）。抽屉 8 项：**主页、条件、设置、支持、关于、评价、分享、优质的**；抽屉头显示当前事件状态（实测「充电时 / 之前的 (开启)」——插着 USB 时命中「充电时」事件）。

### 2.1 7 页教程（实测，可左右滑）

1. 欢迎（「欢迎来到 Rotation，这是 Android 最直观、最可定制的屏幕方向管理器…」；左下角「语言」按钮）
2. 全局设定（默认方向，可到 首页 > 方向选择）
3. 事件、应用程序和优先级（通话/锁定/耳机/充电/停靠栏/前台应用）
4. 无障碍（可选，用于强制锁定方向；「它不会访问窗口内容或任何其他敏感数据」）
5. 应用程序、通知和小部件（设置、通知切换、快捷方式、小部件、主题）
6. 按需旋转、扩展和更多（「优质的」按钮 → 计费页）
7. 谢谢！运行设置进行配置（「安装」按钮 → SetupActivity）

### 2.2 安装向导 SetupActivity（实测 6 项，可滚动）

| 分组 | 项 | 说明/状态 | 实测 |
|---|---|---|---|
| 系统 | **无障碍** | 「使用无障碍服务提供更好的体验并强制锁定屏幕方向…此功能是可选的，请接受以继续。」 | 点「接受」→ 系统无障碍设置页（已下载的应用）；未直接开关 |
| 服务 | **Rotation服务（强制方向）** | 「启动该服务以强制自定义方向。」 | 点「开始」→ 先弹 `PermissionsActivity`（权限页）+ 系统通知权限弹窗；授权后按钮变「运行」、Toast「Rotation服务开始」 |
| 全局设定 | **默认方向** | 「所有应用程序和条件的基本方向…」 | 回显「开启」 |
| 条件 | **应用方向（每个应用设置）** | 「根据前台应用程序启用更改方向。」 | 「启用」→ 切到条件页 |
| 条件 | **活动优先** | 「如果发生两个或更多的事件」 | 摘要「呼叫 > 锁定 > 耳机 > 充电时 > 停靠栏 > 应用」→「编辑」 |
| 设置 | **开始启动** | 「设备启动时重新启动服务 / 服务只有在设备关闭时才开始运行。」 | 「启用」 |

右下角 FAB「完成」→ HomeActivity。

### 2.3 主页 · 方向（实测）

顶栏：抽屉按钮 + 标题「Rotation / 主页」+ **暂停/恢复**（⏸/▶）+ **锁定**（🔒）+ 溢出（⋮）；页签 **方向 | 按需旋转**；两条常驻横幅：**无障碍**（「此功能是可选的，请接受以继续。」——即使已启用无障碍仍显示）与绿色 **忽略优化**（「为避免因内存不足或电池不足而导致服务中断」）。

- 分组标题「全局」+ 当前模式名（如「强制横屏」「Rotation服务没有运行」）。
- **15 个方向模式卡片**（每张卡：图标 + 名称 + 分类标签 + 选中时展开一行说明；选中项深色高亮）：
  1. 关闭自动旋转（系统默认）— 无传感器参考，保持竖屏
  2. 开启（系统默认）— 由设备方向传感器决定
  3. 强制自动旋转（覆盖系统）— 覆盖系统设置并强制启用自动旋转
  4. 强制竖屏（覆盖系统）
  5. 强制横屏（覆盖系统）
  6. 强制反向竖屏（**实验性**）
  7. 强制反向横屏（覆盖系统）
  8. 强制传感器竖屏（覆盖系统）
  9. 强制传感器横屏（覆盖系统）
  10. 全局强制传感器（覆盖系统）— 允许四个方向
  11. 传感器自动旋转（覆盖系统）— 仅正竖/正横
  12. 反向自动旋转（覆盖系统）— 仅反向竖/反向横（中文短标签误译为「倒车自动」）
  13. 力传感器到左侧位置（覆盖系统，实为 sensor start：设备向左转 90° 后由传感器决定）
  14. 力传感器到正确位置（覆盖系统，实为 sensor end：向右转 90°）
  15. 力传感器反转位置（覆盖系统，实为 sensor reverse：屏幕颠倒 180°）
- 「概述」分组：**应用方向**开关（默认关，需使用情况访问）、**活动优先**（呼叫 > 锁定 > 耳机 > 充电时 > 停靠栏 > 应用）、**Toast消息**开关（默认开）、**扩展**开关（默认开，Tasker/Locale 发起的操作）。
- 「高级」：**锁定方向**开关（默认关，「下一个事件发生时自动更新方向。启用忽略所有事件，直到执行复位操作。用于将设备锁定在特定的方向上一段时间。」）。
- 右下 FAB：服务未运行时为「▶ 启动」，运行时为「■ 停止」。
- **列表重排**：选中某张卡后该卡展开说明、下方所有卡片下移（约 60–110 px），快速连点容易点到下一项——实测多次点错，属于真实体验痛点。

### 2.4 主页 · 按需旋转（付费功能，实测）

- 「优质的」卡片（解锁更多功能并支持开发）
- 切换：**悬浮窗**（禁用/启用；「通过悬浮窗完成的事件修改将永远被记住。」「重置位置」）、**适应方向**（「始终显示悬浮窗。单击悬浮窗设置当前方向，然后双击选择事件方向。」）
- 一般：**悬浮窗视图**（方向 / 悬浮球图标 = App 图标）、**悬浮窗大小**（滑块 76）、**悬浮窗大小（隐藏状态）**（60%）、**悬浮球主题**、**悬浮窗阴影**（7）、**主题色**、**默认/重置**
- 文案提示：「必须运行服务才能修改按需旋转设置。」

### 2.5 条件页（实测）

页签 **活动 | 应用**；同样带无障碍横幅。

- **活动**：一般——**呼叫方向**（「设备振铃，呼叫或主动呼叫时的方向。全局设定 [需要权限]」）、**锁定方向**（「设备锁定时的方向。无变化 [无障碍]」）、**耳机方向**（「连接耳机时的方向。之前的」）；电源——**充电时的屏幕方向**（「当设备连接到电源时的方向。之前的」）、**停靠栏方向**（「当设备在停靠栏时的方向。之前的」）；应用引擎——**应用方向**开关；高级——**活动优先**。
- **应用**：顶栏搜索/排序/溢出（实测溢出为排序方式：**类别 / 名称**）；**应用引擎：应用方向**开关 + **活动优先**；下方是「系统」「用户」应用列表（图标 + 应用名 + 包名 + 当前规则，如「全局设定」，行尾齿轮=设置）；点任意一行弹出**5×4=20 图标**选择浮层（15 种方向模式 + 设置/暂停/之前的/无变化/锁定）+「更多信息」。
- 实测把「铺得清-开发者版」「音乐」设为「强制横屏」后，行尾出现横屏图标 + 「强制横屏」。

### 2.6 设置页（3 个页签，实测）

- **应用**：一般——开始启动、通知（开）、动作（开，[刷新]）、Toast消息（开）、扩展（开）；高级——语言（系统）、振动、运动（动态动画）；主题——设计（自动）、调色板（系统）、动态主题（自动，可下载 Palettes）、应用主题（自动，日/夜预览）、应用快捷方式主题、通知主题、Toast 消息主题、导航栏主题、背景感知、对比度、字体比例、背景不透明、边角大小、海拔、自定义/重置等一大段主题引擎配置（页面极长）。
- **通知**：行为——**通知类别**（跳系统通知渠道设置：「设置低优先级以隐藏状态栏和锁定屏幕通知」）、**通知切换**（开=在通知中显示 15 个方向切换键，可编辑/排序；关=显示暂停/恢复/停止）、**按需旋转通知**（[Rotation Key] 付费：点按通知弹出方向对话框）；高级——锁定方向；主题——通知主题预览。
- **小部件**：服务（+）、切换（+）（「没有添加小部件。」）；**磁贴**——按需旋转平铺（[Rotation Key]）、关闭抽屉（执行操作后不改通知抽屉状态）；设置——**第一个方向**（关闭自动旋转）、**第二个方向**（开启）——供「切换方向」磁贴/快捷方式使用。

### 2.7 支持页（3 个页签，实测）

- **数据**：优质的卡片；保存——**创建备份**（「保存或共享当前应用程序设置和数据。小部件设置将不会被备份」[分享]）、应用主题、日间主题、夜间主题、通知主题（可勾选）；加载——**恢复备份**（「备份未找到。」）、**导入备份**（从设备或其他存储导入）。
- **帮助**：内置完整帮助（系统：警告/无障碍；定向模式：15 种逐条解释）。
- **联系**：疑难解答——**重新启动应用程序**、**重置为默认**（带确认「这会将所有用户设置重置为默认值」）、**反馈**（拉起邮件，自动带设备信息：`Rotation #google (29.4.0 | 374 | false, Xiaomi, 23049RAD8C, 15)`）；贡献——翻译 [WEB]。

### 2.8 关于页（2 个页签，实测）

- **信息**：应用名 + 「屏幕方向管理器」+「印度制造」；版本 `29.4.0 | 374`；隐私政策；功能导览（重看教程）；优质的；贡献者（译者：Deutsch Flubberlutsch、Español Dave、Français Google Gemini | Nitesh Jha | Autres、हिंदी …、Indonesia …）。
- **告示**：开源许可等（未逐条展开）。

### 2.9 系统入口（静态 + 部分实测）

| 入口 | 组件 | 实测/静态 |
|---|---|---|
| 前台服务通知 | `RotationService`，channel `notification_channel_service`，importance=**2（LOW，静默）**，`ONGOING|NO_CLEAR|FOREGROUND_SERVICE`，color `0xff4b4d50`，vis PRIVATE | 通知标题「Rotation服务正在运行」，正文「之前的 (强制横屏)。 点按即可打开应用」（「之前的」为 Previous 的错译）；**3 个动作：暂停 / 停止 / 锁定**；展开后可见（实测） |
| 快捷设置磁贴 | `RotationTileService`（切换服务 / 按需旋转）、`RotationTileOrientation`（在「第一个方向/第二个方向」间切换） | 静态确认（manifest `BIND_QUICK_SETTINGS_TILE`，exported=true）；MIUI 的 `cmd statusbar` 无 add-tile，未实测点击 |
| 桌面小部件 | `ServiceWidgetProvider`（服务）**250×40 dp**；`TogglesWidgetProvider`（切换）**250×110 dp**；`updatePeriodMillis=21600000`（6h）；`resizeMode=3`（横竖可调）；`widgetCategory=3`；`configure=WidgetActivity`；`widgetFeatures=1` | 静态确认（`dumpsys appwidget` 可见两个 provider 已注册）；未实际添加到桌面 |
| 快捷方式 | `ShortcutsActivity` + 动态快捷方式图标 `ic_app_shortcut_{start,stop,pause,resume,lock,reset}.xml`；另有「切换方向」双方向快捷方式 | 静态确认（图标/Activity/文案），未长按桌面图标实测 |
| 通知切换 | 开启后通知条显示最多 15 个方向切换键（可编辑排序、重置） | 静态 + 设置页实测（默认关） |
| Tasker/Locale 扩展 | `ActionActivity`/`ExtensionActivity`（`EDIT_SETTING`/`FIRE_SETTING`），40+ 动作 | 静态确认（导出 Activity + `ActionReceiver` 处理 `FIRE_SETTING`） |

---

## 3. 首次启动与权限路径（实测）

本机测试前用户已授予 **悬浮窗** 与 **修改系统设置**（appops 均为 allow，约 5h53m 前授予），通知未授、使用情况访问未授、无障碍未启用。实测路径：

1. **教程 7 页** → 点「安装」进 `SetupActivity`。
2. **点「开始」（启动 Rotation 服务）** → 先拉起 `PermissionsActivity`（权限页）：
   - 一般：**显示通知**（状态「被拒绝」，按钮「转到应用程序信息」）——同时弹出系统通知权限弹窗（「允许"Rotation"发送通知？拒绝 / 始终允许」）；
   - 高级：**在其他应用上层显示**（「允许」）。
   - 用 `pm grant` 授权后返回 Setup，按钮变「运行」+ Toast「Rotation服务开始」，前台服务通知出现。
3. **无障碍（可选）**：点「接受」跳系统无障碍设置 → 已下载的应用 → 开启 Rotation；开启后 `dumpsys accessibility` 显示 `Service[label=Rotation, feedbackType[FEEDBACK_GENERIC], capabilities=1, eventTypes=[TYPE_WINDOW_STATE_CHANGED, TYPE_WINDOW_CONTENT_CHANGED], notificationTimeout=200]`。
4. **使用情况访问（可选，按应用自动切换才需要）**：`PACKAGE_USAGE_STATS`；未授权时「应用方向」开关无法生效（本次用 `appops set … GET_USAGE_STATS allow` 授权后实测）。
5. **修改系统设置（WRITE_SETTINGS）**：首次启动不强制要求，但**选择「关闭自动旋转 / 开启 / 强制自动旋转」等系统默认类模式时会实际写入 `accelerometer_rotation`**（见 §4.2）。
6. 无隐私政策同意页；隐私政策只在「关于」里。

---

## 4. 核心体验：方向控制与服务生命周期（实测）

### 4.1 原理与窗口参数（dumpsys 实测）

Rotation 不是单一通道，**按模式与无障碍状态切换实现**：

**A. 透明 overlay（固定方向类模式的主通道）**

```
Window{… u0 com.pranavpandey.rotation}:                      ← 无 Activity 名，纯 overlay 窗口
  mOwnerUid=10405 appop=SYSTEM_ALERT_WINDOW
  mAttrs={(0,0)(1x1) sim={adjust=pan} disableCutout=false
          ty=APPLICATION_OVERLAY fmt=TRANSPARENT or=SCREEN_ORIENTATION_LANDSCAPE alpha=0.8
          fl=NOT_FOCUSABLE NOT_TOUCHABLE SHOW_WHEN_LOCKED HARDWARE_ACCELERATED}
```

- **1×1 像素、`alpha=0.8`、`TRANSPARENT`、`SHOW_WHEN_LOCKED`**；仅靠 `or` 字段请求方向。
- 实测 `or` 取值：`SCREEN_ORIENTATION_SENSOR`（强制自动旋转）、`SCREEN_ORIENTATION_PORTRAIT`（强制竖屏）、`SCREEN_ORIENTATION_LANDSCAPE`（强制横屏）；选择「关闭自动旋转」时 **overlay 不设置 `or`**（保持空），同时写系统 `accelerometer_rotation=0`。
- **无障碍启用后窗口类型变为 `ACCESSIBILITY_OVERLAY`**（`Window #0 … ty=ACCESSIBILITY_OVERLAY … or=SCREEN_ORIENTATION_LANDSCAPE`，不再带 `alpha=0.8`/`appop=SYSTEM_ALERT_WINDOW`）；强杀后系统自动把 Rotation 从无障碍列表移除，重开服务又回到 `APPLICATION_OVERLAY`。

**B. 写系统设置（系统默认类模式）**

- 有 `WRITE_SETTINGS` 且本机已授权；dex 内可见 `accelerometer_rotation` 字符串。
- 实测：初始 `accelerometer_rotation=0`；选「强制自动旋转」后 **变为 1**；选「关闭自动旋转」后 **变为 0**；`user_rotation` 全程 0。
- 关键副作用：**强杀后系统自动旋转设置停留在 1，没有还原**（初始是 0）。

**C. 无障碍服务（可选）**

- 与前台服务是**同一个类** `com.pranavpandey.rotation.service.RotationService`（manifest 同时声明 `BIND_ACCESSIBILITY_SERVICE` 与 `FOREGROUND_SERVICE_SPECIAL_USE`，`PROPERTY_SPECIAL_USE_FGS_SUBTYPE="rotation"`）。
- `res/xml/service_config.xml`：`accessibilityEventTypes=0x820`（`TYPE_WINDOW_STATE_CHANGED` + `TYPE_WINDOW_CONTENT_CHANGED`）、`accessibilityFeedbackType=0x10`（generic）、`notificationTimeout=200ms`、**`canRetrieveWindowContent=true`**。
- 文案与配置矛盾：安装向导/教程/Play 描述都写「**它不会访问窗口内容或任何其他敏感数据**」，但服务配置明确申请并可读取窗口内容（推测用于识别前台应用/对话框，仍属宣传与实现不一致，见 §7）。

### 4.2 方向模式实测（本机 HyperOS / MIUI 桌面）

| 操作 | overlay `or=` | 系统设置 | 屏幕方向 | 备注 |
|---|---|---|---|---|
| 选「强制自动旋转」 | `SCREEN_ORIENTATION_SENSOR` | `acc` 0→**1** | 0 | 写系统设置 |
| 选「关闭自动旋转」 | 无 `or`（保持空） | `acc`→**0** | 0 | 写系统设置 |
| 选「强制竖屏」 | `SCREEN_ORIENTATION_PORTRAIT` | 不变 | 0 | |
| 选「强制横屏」 | `SCREEN_ORIENTATION_LANDSCAPE` | 不变 | **1（ROTATION_90）** | 主界面横屏变两列卡片（适配较好） |
| 选「强制反向竖屏（实验性）」 | **无 `or`** | `acc`→1 | 0（未生效） | 与 Play 描述「部分小米设备默认桌面上反向竖屏不可用」一致 |
| 选「强制反向横屏」 | **无 `or`** | `acc`→1 | 0（未生效） | 同机 MIUI 桌面未生效 |
| 无障碍开启后再选「强制横屏」 | `ACCESSIBILITY_OVERLAY` + `or=LANDSCAPE` | 不变 | 1 | 窗口类型随无障碍切换 |

- 横屏下的主界面：卡片改为**两列网格**（截图 36），比 OrientationControl 的"内容被挤出屏"明显好；但顶部横幅、FAB 仍在。
- 反向模式在这台 MIUI 设备上**只改状态、不出效果**：全局标题显示「强制反向横屏」，overlay 却没有 `or`，`acc=1`——用户会以为"点了没反应"。

### 4.3 按应用自动切换（实测）

- 开启条件页「应用方向」开关（需使用情况访问）；列表显示 系统/用户 应用 + 当前规则（「全局设定」）。
- 选「音乐（com.miui.player）」→ 20 图标浮层选「强制横屏」→ 行尾出现横屏图标 + 「强制横屏」。
- 启动音乐（`monkey` 拉起）→ 约 1–2 s 内 overlay `or=SCREEN_ORIENTATION_LANDSCAPE`、`mCurrentOrientation=1`（横屏）。
- 按 HOME 回桌面 → overlay 恢复全局模式 `or=SCREEN_ORIENTATION_SENSOR`、方向回 0。
- 说明其实现为 `UsageStatsManager`（dex 有 `UsageStatsManager`/`UsageEvents`）+ 前台应用监听，命中规则即改 overlay；未单独测「活动优先」多事件叠加、呼叫/耳机/充电/底座触发（仅确认充电时抽屉头显示「充电时」）。

### 4.4 服务生命周期、暂停/恢复与强杀（实测）

- 前台服务 `RotationService`：`isForeground=true`、`foregroundId=1`、`types=0x40000000 (specialUse)`；通知 3 动作、LOW 通道、静默。
- **暂停**：点顶栏 ⏸ → 图标变 ▶、Toast「**Rotation服务暂停**」、通知正文变「暂停服务。点按即可打开应用」。
- **恢复**：点 ▶ → 图标变 ⏸、Toast「之前的 (强制反向横屏)」（「之前的」= Previous，指回到上一方向）。
- **停止**：点 FAB「■」或通知动作后，服务/overlay 移除、屏幕回正、首页「全局 Rotation服务没有运行」、FAB 变「▶ 启动」。
- **强杀（`am force-stop`，强制横屏中）**：
  - 屏幕立刻回 `mCurrentOrientation=0`，overlay 窗口消失，服务停止，无残留锁定；
  - `accelerometer_rotation` **仍为 1**（不还原，见 §4.1 B）；
  - 无障碍绑定被系统自动移除（`enabled_accessibility_services` 只剩超级小爱）；
  - **重开 App 不会自动补锁**：首页显示「全局 Rotation服务没有运行」，之前选的「强制横屏」只是高亮保留，FAB 是「▶ 启动」；必须手动点「启动」才恢复（点启动后服务/overlay 重新创建并应用所选模式）。
  - 对比：OrientationControl 重开即自动补锁；我们也是自动补锁——这是 Rotation 的明显短板（Play 评论亦有「app dies 后只能重启手机才能恢复」「经常自己关掉」的抱怨）。
- 开机自启：`BootReceiver` 监听 `BOOT_COMPLETED`、`UpdateReceiver` 监听 `MY_PACKAGE_REPLACED`；未重启验证。

### 4.5 横屏下的主界面

- 方向页横屏：卡片变**两列**（截图 36），可用；顶栏/横幅仍在，FAB 正常。
- 对比我们专用 `layout-land` 一屏五点，Rotation 的横屏是"响应式重排"而非专门设计，但已属可接受。

---

## 5. 付费墙与商业化（Rotation Key + 广告）

- **免费可用**：15 种方向模式、按应用方向、事件触发（呼叫/锁定/耳机/充电/底座/铰链）、事件优先级、通知（暂停/恢复/停止/锁定 + 通知切换）、2 个磁贴、2 个小部件、快捷方式、动态主题引擎、教程/安装向导/帮助、备份（查看）/恢复（本地已有备份）。
- **Rotation Key（Google Play 外部商品，一次性/订阅由 Play 决定）解锁 5 项**（dex 类名可一一对应）：
  1. `RemoveAds` 移除广告（「从应用中永久删除广告」）
  2. `RotateOnDemand` 按需旋转（悬浮球/悬浮窗，含悬浮球主题、大小、透明度、隐藏态、阴影、主题色）
  3. `NotificationOnDemand` 按需旋转通知（点通知弹方向对话框）
  4. `DataOperations` 数据操作（创建备份/分享/导入/恢复）
  5. `RotationExtension` Rotation 扩展（Tasker/Locale 40+ 动作）
- **计费页实测**（`DynamicBillingActivity`）：购买 / 功能卡片（移除广告、按需…）/ Rotation Key 卡（移除广告、按需旋转、通知、数据操作、Rotation 扩展）/「购买」/「恢复」。
- **国内无 GMS 设备实测购买链路失败**：点「购买」→ 系统日志 `START … dat=market://details/... cmp=com.xiaomi.market/.ui.JoinActivity` → 小米商店「未找到该应用」→ 拉起浏览器搜索（`m.so.com`）；同时 `BillingClient: getSkuDetails() failed for queryProductDetailsAsync. Response code: 6`（ERROR）；计费页不显示价格，点购买只是跳出应用。
- **广告**：AdMob（App ID + 4 个广告位；Chromium/WebView 沙箱服务随 App 启动，实测 `dumpsys activity services` 可见 `org.chromium.content.app.SandboxedProcessService0:0` 挂在 Rotation 进程下）；本次测试网络/设备下未在界面看到可见广告位（可能因无 GMS/广告请求失败未展示）。
- **内存代价**：`dumpsys meminfo` **TOTAL PSS 133,860 KB（约 131 MB）**，Native Heap 36 MB、Dalvik 18 MB；对比我们 `com.screenrotator3.app` 18,063 KB（约 17.6 MB），约为 **1/7**。

---

## 6. 技术实现要点（静态）

- **自有代码未混淆**：`com.pranavpandey.rotation` 下 90 个类全部保留语义名（`activity.*`、`service.RotationService/RotationTileService/RotationTileOrientation`、`receiver.ActionReceiver/BootReceiver/UpdateReceiver/ThemeReceiver`、`provider.ServiceWidgetProvider/TogglesWidgetProvider`、`view.HomeView/GlobalSelector/OrientationSelector/AppsView/EventsView/HelpView/SetupView/ActionsView/AppInfoView/NoticeView/ShortcutsView/WidgetPreview*`、`model.OrientationMode/AppSettings/AppWidget*/Action`、`billing.feature.*`、`billing.product.RotationKey`、`setting.*Preference`、`tutorial.*`、`util.ActionUtils`）。
- **UI 全部基于自有 Dynamic Support 库**（`com.pranavpandey.android.dynamic.support.*`：`DynamicTextView`、`DynamicCardView`、`DynamicRecyclerView`、`DynamicPreference`、`DynamicBillingActivity` 等），带 `ads_*` 资源 id（**有 resource-id**，这点优于 OrientationControl 的无 id 自绘 View）；动态主题（壁纸取色/背景感知/日夜间/通知主题/小部件主题/悬浮球主题/主题码导入导出）。
- **方向控制**：`WindowManager.addView` + `LayoutParams.screenOrientation`（`TYPE_APPLICATION_OVERLAY`，无障碍连接时用 `TYPE_ACCESSIBILITY_OVERLAY`）；`or` 为空/无 `or` 时不强制；系统默认类模式写 `Settings.System.ACCELEROMETER_ROTATION`（`accelerometer_rotation`）。
- **模式与数据**：SQLite 库 `OrientationModes.db`（表 `orientation_modes(_id, orientation, category, usage, status, shortcut, notification, order_mode, order_notification)`）+ SharedPreferences（`pref_orientation_*`、`pref_rotation_*`、`pref_settings_adaptive_orientation` 等）；Room/WorkManager 仅作为依赖存在。
- **按应用/事件**：`UsageStatsManager` 查前台应用；`BroadcastReceiver` 监听充电/耳机/通话/锁屏/底座（`DynamicStateReceiver` 处理 `PHONE_STATE` 等）；无障碍 `OrientationMonitor` 监听窗口变化；事件优先级：呼叫 > 锁定 > 耳机 > 充电时 > 停靠栏 > 应用。
- **导出组件与安全面**：`ActionReceiver` **exported=true 且无权限保护**，处理 `com.pranavpandey.rotation.intent.action.ROTATION_ACTION`（extra `ACTION` 为 Gson JSON）与 Tasker `FIRE_SETTING` → 任意应用可向其发广播触发动作；`SplashActivity/ShortcutsActivity/ExtensionActivity/ActionActivity/WidgetActivity` 亦 exported=true 无权限；`RotationService` 由 `BIND_ACCESSIBILITY_SERVICE` 保护、两个 Tile 由 `BIND_QUICK_SETTINGS_TILE` 保护、`ThemeReceiver` 由自有签名权限保护。
- **备份**：mime `application/vnd.rotation.backup`（`application/*`），FileProvider 导出/分享。
- **类构成**：约 8,571 类里自有 90 + 自有 UI 库 136，其余为 `com.google.android.*`（762，含 AdMob/GMS/Chromium）、Gson 214、AndroidX/Material/RecyclerView/ViewPager2、Play Billing、WorkManager、Room 等。

---

## 7. 主要弱点（按可利用程度排序）

1. **重：包体 10.3 MB、内存 PSS 约 131 MB、25 项权限、AdMob + GMS + Chromium 沙箱**。一个"转屏工具"常驻 131 MB 内存、拉起 Chromium 沙箱进程，与其"轻量工具"定位严重不符；我们 **约 0.24 MB、约 18 MB、4 项权限、无网络权限** 可直接对比。
2. **中文机翻 + 关键标签互换**：
   - `mode_auto_rotate_off_short` = **「开启」**、`mode_auto_rotate_on_short` = **「关闭自动旋转」**（短标签对调，通知/磁贴/小部件里最容易露馅）；
   - 「倒车自动」「倒车传感器」（reverse → 倒车）、「力传感器到左侧/正确/反转位置」（force sensor → 力传感器）、「按需旋转平铺」（tile → 平铺）、「活动优先」（events priority → 活动）、「之前的」（previous）、「开始启动」（start on boot）、「扩展方向/水平方向」（hinge）、「小部件」（widget）、「切换」（toggles）、`Rotation Key` 未译；
   - Play 评论：「选项特别多且翻译令人困惑」「overly complicated for what should be a simple app」。
3. **购买链路在国内不可用**：无 GMS 时点购买 → 小米商店查无此应用 → 浏览器搜索；BillingClient 返回 code 6；付费 5 项功能在国行机上等于不可解锁。对国内用户，"免费版+广告"就是完整体验。
4. **无障碍文案与实现矛盾**：所有入口都写「不会访问窗口内容或任何其他敏感数据」，但 `service_config.xml` 明确 `canRetrieveWindowContent=true` 且监听 `WINDOW_CONTENT_CHANGED`。对隐私敏感用户/应用商店审核是风险点，也是我们"无需无障碍"的对比素材。
5. **强杀后不自动补锁、需手动「启动」；且不还原系统自动旋转设置**：强杀后 `accelerometer_rotation` 停在 1（初始 0），重开 App 显示「Rotation服务没有运行」，必须点「启动」。用户视角就是"锁突然没了/自动旋转被打开了"；Play 评论多条「经常自己关掉」「只能重启手机恢复」。
6. **15 种模式认知过载 + 反向模式在 MIUI 上无效**：普通用户只需要竖/横/跟随系统；15 张卡片 + 「覆盖系统/系统默认/实验性」标签 + 选中即展开导致列表跳动，实测连续点错多次；「强制反向竖屏/横屏」在 MIUI 桌面只改状态不出效果（Play 描述也承认小米默认桌面反向竖屏不可用）。
7. **入口多而深、首屏信息密度高**：7 页教程 → 6 项安装向导 → 主页（2 横幅 + 15 卡片 + 概述 + 高级 + 按需旋转页 + 条件页 + 3 页签设置 + 3 页签支持 + 2 页签关于 + 计费页）；两条常驻横幅（无障碍即使已启用仍显示、忽略优化）占掉首屏约 1/6；主题引擎配置长达数屏。
8. **自动化/可访问性不友好**：测试全程 `uiautomator dump` 均报 `ERROR: could not get idle state`（`dumpsys activity top` 可见主线程持续 `SendWindowContentChangedAccessibilityEvent`，界面在不停刷新无障碍事件），第三方自动化与部分读屏场景不可用；对比 OrientationControl 至少能正常 dump。
9. **导出组件无权限保护**：`ActionReceiver` 等 exported 且无 permission，任意应用可发 `ROTATION_ACTION`（Gson JSON）触发动作；`QUERY_ALL_PACKAGES` + `READ_PHONE_STATE` + `PACKAGE_USAGE_STATS` 权限面偏大。
10. **广告/数据声明张力**：Play 数据安全写「不收集/不共享」，但 APK 带 AdMob + `AD_ID` + `ACCESS_ADSERVICES_*` + 4 个广告位，免费版描述也写联网用于广告。

---

## 8. 与 ScreenRotator3 对比

| 维度 | Rotation 29.4.0 | ScreenRotator3（当前 main 1.0.2.14） |
|---|---|---|
| 装机/口碑 | **1000 万+，4.4 分**（约 5 千条） | 新品 |
| 体积 | **10.33 MB**（单 dex 7.5 MB，约 8,571 类） | **约 0.24 MB**（约 1/40） |
| 运行内存（PSS） | **约 131 MB**（含 AdMob/GMS） | **约 18 MB**（约 1/7） |
| 系统覆盖 | Android 12+（minSdk 32），targetSdk 37 | Android 12+（minSdk 31），targetSdk 36 |
| 权限 | **25 项**（网络、广告 ID、使用情况、读电话状态、修改系统设置、查询所有应用等） | **4 项**（悬浮窗、通知、前台服务 ×2；无网络、无使用情况访问、无 WRITE_SETTINGS） |
| 锁方向原理 | overlay `screenOrientation`（`1×1`、`alpha 0.8`、`APPLICATION_OVERLAY`；无障碍时 `ACCESSIBILITY_OVERLAY`）+ **写 `accelerometer_rotation`**（系统默认类模式）+ 可选无障碍 | 1×1、alpha 0 透明 `APPLICATION_OVERLAY` 的 `screenOrientation`，**从不写系统设置、无无障碍** |
| 异常退出副作用 | 方向无残留；**但 `accelerometer_rotation` 残留被改值**；重开不自动补锁 | 无残留；重开自动补锁 |
| 方向选项 | **15 种**（含反向/传感器/躺姿/倒立/锁定当前/之前的/无变化/暂停） | **5 项**：跟随系统、竖屏、反向竖屏、横屏、反向横屏（图标带朝向锚点） |
| 按应用自动切换 | **有**（应用引擎、搜索/排序、20 图标选择器、行尾徽标、最近规则；需使用情况访问） | 无 |
| 事件触发 | **有**：呼叫 / 锁定 / 耳机 / 充电 / 停靠 / 折叠屏铰链 + 活动优先（可自定义优先级） | 无 |
| 按需旋转 | 付费：悬浮球/悬浮窗 + 通知弹窗 + 磁贴弹窗 + 适应方向 | 免费：罗盘悬浮球（可拖拽吸边） |
| 通知栏 | 3 动作（暂停/恢复、停止、锁定）+ 可选 1–15 个切换键；LOW 静默通道 | 固定 5 键方向控制条（DEFAULT 通道、带主题色）；**无暂停/停止动作** |
| 桌面小部件 | **2 个**（服务 250×40 dp、切换 250×110 dp，可配置、可调大小） | 无 |
| 快捷设置磁贴 | 2 个（切换服务/按需旋转、双方向切换） | 1 个（5 行方向选择面板 + 状态副标题） |
| 桌面快捷方式 | 动态动作快捷方式（启动/停止/暂停/恢复/锁定/重置/切换方向） | 4 个静态方向快捷方式 |
| 通知切换 | 有（通知内 15 个方向键可编辑） | 无（控制条固定 5 键） |
| 主题/外观 | 完整动态主题引擎（日/夜、壁纸取色、背景感知、通知/小部件/悬浮球主题、主题码导入导出） | 跟随系统浅/深色，强调色 4368FF |
| 备份/恢复 | 付费（创建/分享/导入/恢复） | 无 |
| 自动化扩展 | 付费（Tasker/Locale，40+ 动作） | 无 |
| 诊断/教学 | 7 页教程 + 6 项向导 + 内置帮助（15 模式逐条解释） | 首启隐私弹窗 + README 原理说明 |
| 首屏结构 | 2 横幅 + 页签 + 15 卡片 + 概述 + 高级；信息密度高 | 1+2×2 Bento 五张卡 + 状态胶囊 + 右上角菜单 |
| 横屏布局 | 卡片两列重排（可用但非专门设计） | 专用 `layout-land` 一屏五点 |
| 服务生命周期 | 手动启动/暂停/恢复/停止；强杀后重开**不自动补锁** | 自动补锁；无手动暂停/停止 |
| 广告/内购 | **AdMob 广告 + Rotation Key 内购**（国行机不可购） | **无广告、无内购、无 INTERNET 权限** |
| 中文质量 | 机翻，含标签互换/错译 | 原生中文 |
| 语言 | 14 种 | 中英双语，跟随系统 |
| 可访问性/自动化 | 有 resource-id，但持续刷新无障碍事件导致 `uiautomator` 无法 idle | （非本次对比项） |

---

## 9. 可借鉴 / 可行动项

**建议优先（按 ROI）：**

1. **按应用自动切换**——三份竞品（Control Screen Orientation 无、OrientationControl 有、Rotation 有）里两家都有，是行业标配级护城河，也是我们最大差距。Rotation 值得抄的细节：①入口有总开关（「应用方向」）；②列表行 = 图标 + 应用名 + 包名 + 当前规则（「全局设定」/方向图标 + 名称）；③20 图标选择器虽多但一眼可选，我们可做精简版（只放我们支持的 5 项 + 「遵循全局」）；④「活动优先」可后置；⑤**务必做成"不授使用情况访问也能用全局"**，并在授权前一句话讲清"仅用于识别前台应用"；⑥Rotation 的 `QUERY_ALL_PACKAGES` 我们不要学，用 `queries`/启动器可见应用即可。
2. **通知条加「暂停 / 恢复」**——成本极低、感知强：相机/扫码/游戏等"被我们锁横/锁竖搞乱界面"的场景，用户点一下暂停即可（Rotation 的 `mode_pause` 说明也明说"用于因相机等强制方向导致界面错位的应用"）。可复用现有控制条：暂停时 5 个方向键置灰 + 显示「恢复」；或通知加一个动作按钮。顺带可加「停止」。
3. **触发条件：先做「充电时」和「耳机/蓝牙耳机时」两个**——"插上电自动横屏当床头钟/相框"是高频场景（Rotation 中文评论里就有"充电线不够长，换个方向就不扯线"）；实现只需 `ACTION_POWER_CONNECTED/DISCONNECTED` 广播 + 复用现有 overlay 模式；「锁屏时」「呼叫时」「底座」「折叠屏铰链」可后续评估（锁屏/呼叫需要 `READ_PHONE_STATE` 等权限，慎重）。
4. **桌面小部件（250×40 dp 横条，复用 `notification_controls.xml`）**——竞品两家都有小部件（OrientationControl 一个横条、Rotation 两个），我们一个都没有；这是"不下拉通知/不进控制中心就能切"的常驻入口，成本低。
5. **快捷方式补齐动作类**——我们现在只有 4 个静态方向快捷方式；可加「暂停/恢复」「切换方向（在两个选定方向间切换）」「停止」，参照 Rotation 的 `ic_app_shortcut_*` 与「第一个方向/第二个方向」设置。
6. **「跟随系统」在系统自动旋转关闭时的一句提示**（上一份报告已提）——Rotation 靠写 `accelerometer_rotation` 规避这个问题（并留下残留副作用），我们不写设置，更应在切到「跟随系统」且 `accelerometer_rotation=0` 时提示"系统自动旋转已关闭，屏幕将停在当前方向"。

**不建议学：**

- 15 种方向模式平铺给普通用户（认知过载 + 列表重排导致点错）；我们 5 项直给是优势，不要为"看起来功能多"而膨胀。
- 用 `WRITE_SETTINGS` 改系统自动旋转（副作用残留、与系统设置打架、还要多一个高危权限）。
- 无障碍服务（尤其"声称不读窗口内容却申请 canRetrieveWindowContent"）；我们无无障碍是干净的卖点。
- 15 项权限、AdMob/GMS/Chromium 全家桶、131 MB 常驻内存。
- 7 页教程 + 6 项向导 + 两条常驻横幅的首屏；我们的首屏克制是优势。
- 把核心能力（按需旋转/备份/扩展/去广告）放在国内不可购买的付费墙后。
- 导出无权限保护的 `ActionReceiver`。

**ASO/商店文案可打的差异点与场景词**：Rotation 的 Play 描述已覆盖"强制横屏/强制竖屏/反向/传感器/充电/耳机/车载/床头/游戏/阅读"等词；我们的商店文案可正面覆盖这些场景词（充电看视频、床头时钟、导航横屏、躺床上刷手机、强制横屏游戏），同时用对比点打它：**无广告、无网络权限、约 0.24 MB、约 18 MB 内存、原生中文、不写系统设置、无无障碍、强杀重开自动补锁、悬浮球/磁贴/桌面快捷方式免费**。品牌词可覆盖"Rotation / Rotition / 屏幕旋转方向控制 / 屏幕方向管理器 / 强制横屏 / 方向锁定"。

---

## 10. 实测证据索引（`.workbuddy/tmp/competitor_rotition/`）

- `01_launch.png`～`08_tutorial.png` 7 页教程（欢迎/全局设定/事件与优先级/无障碍/设置和主题/按需旋转与优质的/谢谢与安装）
- `09_after_setup_tap.png`、`10_setup_scrolled1.png`、`11_setup_scrolled2.png`、`12_setup_top.png` 安装向导 6 项
- `13_after_start_tap.png` 权限页 + 系统通知权限弹窗；`14b.png` 弹窗；`15_after_grant.png` 授权后「运行」+「Rotation服务开始」
- `16_home.png`、`17_home_scrolled1.png`、`18_home_scrolled2.png`、`19_home_scrolled3.png`、`20_home_scrolled4.png` 主页方向页（15 模式 + 概述 + 高级）
- `21_drawer.jpg` 抽屉 8 项；`23_settings_try.jpg`、`24/25_conditions_*.jpg` 条件页活动页签；`26_conditions_apps.jpg` 应用页签；`27_app_orientation_picker.jpg` 20 图标浮层
- `30_force_portrait.jpg` 强制自动旋转（or=SENSOR）；`32_force_land.jpg`/`33d.jpg` 强制竖屏（or=PORTRAIT）；`36_landscape_now.jpg` 强制横屏（or=LANDSCAPE、横屏两列卡片）
- `37_shade.jpg`、`38_shade_expanded.jpg` 通知条与展开后的 暂停/停止/锁定；`40_after_lock_home.jpg` 服务停止后的「Rotation服务没有运行」+「启动」FAB
- `41_restarted.jpg`～`45_settings_bottom.jpg` 设置-应用页（含主题引擎）；`47/48_settings_notif*.jpg` 通知页；`49_settings_widgets.jpg` 小部件/磁贴页
- `52_support.jpg`～`55_support_contact.jpg` 支持页（数据/帮助/联系）；`56_about.jpg` 联系-反馈拉起邮件；`61_about.jpg` 关于-信息；`62_premium.jpg` 计费页（Rotation Key 5 项）
- `63_buy_click.jpg` 点「购买」跳到浏览器广告页；`65_billing_now.jpg` 计费页无价格
- `68_ondemand_tab.jpg`～`70_ondemand3.jpg` 按需旋转页（悬浮球/适应方向/主题色/阴影/隐藏态）
- `79_apps_tab.jpg`、`80_app_engine_on.jpg` 应用方向开启；`96_popup_tap.jpg`、`98_music_landscape.jpg` 按应用设为强制横屏；`99_music_foreground.jpg` 音乐前台横屏；`100_home_after_music.jpg` 回桌面恢复全局
- `107_after_forcestop.jpg` 强杀后回正；`108_relaunch_after_kill.jpg` 重开不自动补锁；`110_pause.jpg` 暂停 Toast；`112_resumed.jpg` 恢复 Toast
- 静态产物：`rotition_base.apk`、`badging.txt`、`manifest_tree.txt`、`resources.txt`、`strings_zh.txt`、`dexout/classes.dex`、`dex_dump.txt`、`tiles_before.txt`
