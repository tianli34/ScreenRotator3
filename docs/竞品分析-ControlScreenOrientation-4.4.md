# 竞品分析：Control Screen Orientation（ahapps.controlthescreenorientation）v4.4

> 分析日期：2026-12-21
> 方法：真机安装使用（HyperOS 3.0.5.0 / Android 15，Redmi 23049RAD8C，1080×2400 @440dpi，adb 校验系统状态）+ APK 静态分析（aapt2 / dexdump）+ Google Play 公开信息。
> 实测截图与 APK 副本存于 `.workbuddy/tmp/competitor/`（不入库）。

## 0. 一句话结论

这是一款**靠"通知栏一排按钮"打天下、靠付费墙+横幅广告变现的老派工具**，Play 下载量 1000 万+、评分 4.2，说明"通知栏直接切方向"这个需求真实且巨大；但它的实现陈旧（写系统设置 `accelerometer_rotation`/`user_rotation`）、权限要求重（悬浮窗+修改系统设置都是硬门槛）、本地化几乎为零（只有英文+阿拉伯语，中文系统下仍全英文）、高级功能（磁贴/主题/保留通知）被 Google Play 内购锁死且无 GMS 设备完全无法购买。对比我们，**免费功能完整度、技术路线干净程度、包体、中文体验都是明显优势**；值得学的是它停止服务有二次确认、以及"开机自启"作为显式开关。（更正：竞品通知条在测试机上显示于主区域，是因为测试前已由用户手动对该应用设置过 HyperOS 的「不收纳」，并非竞品自身更强；默认情况下两款应用的自定义通知都会被收纳，详见 §4.2。）

---

## 1. 基本信息

| 项 | 值 |
|---|---|
| 包名 | `ahapps.controlthescreenorientation` |
| 应用内名称 / Play 商店标题 | Control Screen Orientation / **control screen rotation** |
| 版本 | 4.4（versionCode 24），Play 更新于 2026-04-23 |
| 开发者 | AHMED FAROUK MOHAMED MOHAMED（埃及，`ah.apps357@gmail.com`） |
| 体积 | APK 4.49 MB（单 dex，无 native so） |
| SDK | minSdk 23（Android 6），target/compileSdk 36（Android 16） |
| 技术栈 | 13 个自有类 + AndroidX / Material / ConstraintLayout / RecyclerView / Preference / **Play Billing 8.3.0** / GMS / Firebase datatransport |
| 语言 | 自有文案仅 **默认英文 + 阿拉伯语（257 条）**，无中文；APK 声称的 80+ locale 来自 AndroidX 等库资源 |
| Play 表现 | 1000 万+ 下载，4.2 分（约 3.2 万条评价），含广告 + 应用内购买，3+ 分级 |
| 数据安全声明 | 不收集、不共享数据；清单确实**没有 INTERNET 权限** |

---

## 2. 功能地图与付费墙（实测）

主界面是单列滚动列表：顶部黑底标题栏（`UPGRADE`）+ 标注 `ad` 的横幅广告（"Get Free Apps / DOWNLOAD"），其下分区排列。

| 分组 | 项目 | 免费/付费 | 实测行为 |
|---|---|---|---|
| GENERAL | Start service | 免费 | 开关启动前台服务；未开时仅切开关 |
| GENERAL | Automatic start after reboot | 免费 | 开关，写偏好；对应 `BOOT_COMPLETED` 接收器 |
| SETTINGS | Notification settings | 免费 | 跳系统「应用通知设置」页 |
| SETTINGS | Select screen orientation | 免费 | 单选弹窗：Sensor orientation / 0 / 90 / 180 / 270 + OK |
| SETTINGS | Add a button to the notification for stopping the service | 免费 | 打开后通知控制条末尾多一个 `X` 按钮 |
| SETTINGS | Do not remove the notification after stopping the service | **锁定** | 点击弹「This feature is locked. You must buy the full version…」 |
| SETTINGS | Enable quick settings tile | **锁定** | 同上，磁贴是付费功能 |
| SETTINGS | App theme | **锁定** | 仅外观（浅/深/跟随？）也收费 |
| SETTINGS | Buy the full version | 付费 | 走 Google Play Billing；本机报错（见 §6） |
| 底部 | Help / Share this app / About | 免费 | Help 教用户加磁贴；About 只有版本 4.4、Licenses、Privacy Policy、Terms of service |

> 入口 `UPGRADE` 与 `Buy the full version` 指向同一内购；本机没有 GMS，直接弹：
> `Billing service is unavailable. Please make sure that you are signed in Google play and have the last version of Google play services. Error code: 3 / Error. Please try again later. Error code: 5`。
> 结果是：**在本机/国内未装 GMS 的设备上，三个付费功能永久不可用，但广告照常显示。**

**免费能力边界**：旋转 0/90/180/270/传感器、常驻通知控制条、停止按钮、开机自启、帮助/分享/关于。
**付费卖点**：快捷设置磁贴（核心便捷入口）、停止后保留通知（作为"快速启动通知"）、App 主题（纯外观）。

---

## 3. 首次启动与权限路径（实测顺序）

1. 冷启动先弹自绘对话框：`The app needs "post notifications" permission. You can control this app's service from the app's notification`，带 `Do not show this again` 复选框、CANCEL / ALLOW。
2. 点 ALLOW → 系统运行时权限弹窗（"允许…发送通知？"）。
3. 允许后**自动跳到系统「显示在其他应用的上层」页**（本机 HyperOS 上页面出现后权限即被置为 allow，随后回到主界面；`WRITE_SETTINGS` 也在启动服务时变为 allow）。
4. 权限缺一不可：`Control_service` 在 `onStartCommand` 入口同时检查 `Settings.canDrawOverlays()` 与 `Settings.System.canWrite()`，任一为 false 直接失败并提示：
   - `Starting the service has been failed. The application needs "display over other apps" permission…`
   - `The app needs "Modify system settings" permission. This app can not work without this permission…`

没有隐私政策同意页；隐私政策只藏在 About 里。首次启动把通知、悬浮窗、修改系统设置三件套一次性压给用户，且"为什么需要悬浮窗"没有任何解释——对一个用 `WRITE_SETTINGS` 锁方向的应用来说，悬浮窗权限并不是显而易见必需的。

---

## 4. 核心体验：选择方向与通知栏控制条（实测）

### 4.1 方向选择弹窗
- 选项只有 5 个：`Sensor orientation`（传感器/自动）与 `0 / 90 / 180 / 270`，描述是"把屏幕固定在与设备默认方向成 0/90/180/270 度"，**不出现竖屏/横屏/反向竖屏/反向横屏这些用户词**。
- 0/90/180/270 全部实测生效（`user_rotation` 分别为 0/1/2/3，`mCurrentOrientation` 同步变化），本机支持 180 反向竖屏。
- 选 Sensor 时写 `accelerometer_rotation=1`，方向交还系统（实测回 ROTATION_0），`user_rotation` 保留旧值不清。
- 一个隐藏点：代码与资源里保留了 7 种内部方向码（`l / rl / sl / p / rp / sp / s`）和一套 7 图标通知布局（横屏/反向横屏/传感器横屏/竖屏/反向竖屏/传感器竖屏/自动），但 v4.4 免费版 UI 只暴露 5 项；Play 商店描述仍写 7 种方向——**商店描述与当前 UI 不完全一致**，7 向 UI 可能是旧版或未验证的高级形态。

### 4.2 通知栏控制条
- 前台服务 `Control_service`（`foregroundServiceType=specialUse`，带 Play 要求的 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` 说明），通知 id=7，通道 `main_channel`，`importance=DEFAULT(3)`，`ONGOING|NO_CLEAR`，自定义 RemoteViews（`setCustomContentView` + `setCustomBigContentView`）。
- 控制条外观：`[传感器图标] [0] [90] [180] [270] [可选 X] [展开箭头]`，当前方向按钮填充青色高亮。
- 点击按钮**立刻生效**，不打开 App：实测点 0/90/180/270 后系统 `accelerometer_rotation=0`、`user_rotation=0/1/2/3`，屏幕立即旋转（连通知栏一起横过来/倒过来）；点传感器图标恢复自动旋转。
- 展开后显示标题"Control Screen Orientation · 现在" + 同一排按钮；点 X 进入停止流程（见 §5）。
- **关于"控制条出现在通知中心主区域"的更正**：测试时竞品的控制条直接显示在通知中心主区域、整排按钮展开可见，经用户确认，这是因为**测试前已由用户手动对该应用设置过 HyperOS 的「不收纳」**（长按自定义通知 → 不收纳）。HyperOS 默认会把自定义 RemoteViews 通知折叠进「更多通知」，两款应用规则相同；这不是竞品在体验上的优势，也不存在可排查的通知参数差异，该项已从"可借鉴项"中移除。

### 4.3 开机自启
- `Automatic start after reboot` 为免费开关；清单声明 `RECEIVE_BOOT_COMPLETED` + 导出 `bootReceiver`（仅监听 `BOOT_COMPLETED`）。本次未重启手机，未验证重启后自动启动与补锁。

---

## 5. 服务生命周期与停止流程（实测）

- 服务 `onCreate` 时先保存当前 `accelerometer_rotation`、`user_rotation`，添加一个 **1×1 透明 `TextView` 悬浮窗**（API 26+ `TYPE_APPLICATION_OVERLAY=2038`，API 23–25 `TYPE_PHONE=2002`，`FLAG_NOT_FOCUSABLE|FLAG_NOT_TOUCHABLE` 等，gravity TOP|START）；`onStartCommand` 校验两项权限并写系统设置，然后 `startForeground`。
- 停止路径：通知栏 `X`（需先在设置里打开「Add a button…」）→ 打开 `ActivityDialogStopService`，App 内弹确认框：
  `Do you want to stop " Control Screen Orientation " service?`（OK / CANCEL）。
  点 OK 后：服务销毁、通知移除，并**恢复进入服务前保存的 `accelerometer_rotation` / `user_rotation`**（实测由 accel=0,user=0 恢复为 accel=1,user=0）；主界面 `Start service` 开关回到关闭。
- 重新打开 App 会按已保存的偏好**自动拉起服务并补锁**（实测强杀后重开 App，服务恢复、通知回来、屏幕再次锁到 180）。
- **异常退出不恢复**（实测 `am force-stop` 后）：进程死了、服务和通知都没了，但系统设置仍是 `accelerometer_rotation=0`、`user_rotation=2`——**自动旋转被永久关掉**，屏幕回正只是因为服务不在/系统重算，用户转动手机不会再自动旋转，必须重开 App 或自己去系统设置里改。这是"写系统设置"路线最实在的副作用（Play 评论里"constantly turns itself off"、"开了之后 YouTube 无法全屏"等反馈也指向同类问题）。

---

## 6. 商业化与广告（实测+静态）

- 内购：Google Play Billing 8.3.0，单档「完整版」；`UPGRADE` 与 `Buy the full version` 同入口；无 GMS 环境报 error 3/5（Billing unavailable / SERVICE_DISCONNECTED），无替代支付或激活码，**国内设备付费功能=死功能**。
- 广告：顶部常驻横幅，左上角有小字 `ad`，文案轮换（"Get Free Apps" / "Download awesome apps for your android device" / "Download free apps for your android device"），绿色 DOWNLOAD 按钮。**无任何第三方广告 SDK 类**（无 AdMob/Meta 等），且清单无 INTERNET 权限——基本可判定是**自运营/联盟的本地 banner，点击后跳浏览器或商店**，不拉远端广告；所以"包含广告"更多是导流位，不是广告变现主力，变现靠内购。
- 评分弹窗 `Would you like to rate this app on Google play?`（本次未触发）。

---

## 7. 技术实现要点（静态）

- 自有类仅 13 个，甚至保留拼写错误：`Orentation_select`、`portrat`、`discription`、`priorty`、`don_not_remove_note_when_stop`——典型的个人开发者快速迭代产物，无代码混淆。
- 方向控制的核心不是悬浮窗 `LayoutParams.screenOrientation`，而是 **`Settings.System.putInt(accelerometer_rotation=0)` + `putInt(user_rotation=0..3)`**；传感器模式写回 `accelerometer_rotation=1`。1×1 悬浮窗更多是保活/触发系统重算与权限门槛。
- 权限清单（8 项）：`SYSTEM_ALERT_WINDOW`、`WRITE_SETTINGS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`POST_NOTIFICATIONS`、`RECEIVE_BOOT_COMPLETED`、`com.android.vending.BILLING`、`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`。**无 INTERNET**。
- 磁贴 `QSTService`：清单里 `enabled=false`，只有解锁完整版后才启用；`onClick` 逻辑极简（内部 `orInt` 记方向后循环/复用），没有选择面板。免费用户 Help 页却用两张长图教用户怎么拖磁贴——照做也只会发现开关锁着，体验割裂。
- 通知样式实现粗糙：为每个选中状态各烘焙一套布局/背景（`notification_close_*_selected` 7 套 + `landscape_notification_selected` 等），而不是运行时 tint；`setCustomContentView` 与 bigContentView 同布局。
- 资源与包体：4.49 MB 中绝大多数是 AndroidX/Material/ConstraintLayout + GMS/Billing 类（4922 个类，自有仅 13 个）。

---

## 8. 主要弱点（按可利用程度排序）

1. **权限重且解释不足**：`WRITE_SETTINGS` + `SYSTEM_ALERT_WINDOW` 双重硬门槛；首次启动连跳通知→悬浮窗，失败文案才补解释。商店审核与用户信任都是风险点。
2. **强杀/崩溃后残留系统状态**：`accelerometer_rotation` 停在 0，自动旋转被关闭且无提示；只有正常通过 X→确认框停止才恢复。
3. **无 GMS 设备付费墙完全不可用**：国内/鸿蒙/无 Play 设备上磁贴、主题、保留通知永远锁着，UPGRADE 只是报错弹窗。
4. **中文等本地化缺失**：仅英文+阿拉伯语，中文系统下全英文界面、全英文通知；Play 中文评论也直接吐槽"全英文"。
5. **核心便捷功能收费、外观也收费**：磁贴是最应该免费的入口却锁付费；主题（纯外观）也付费，免费版界面是 Android 5 风格黑顶栏+青绿开关+硬横幅广告，观感廉价。
6. **方向语义不直观**：用 0/90/180/270 角度而非"竖屏/横屏/反向…"；对普通用户（尤其 180 反向竖屏）理解成本高，且不显示当前系统方向。
7. **商店文案与 UI 不一致**：描述列 7 种方向，当前弹窗只有 5 项。
8. **状态"真话"不足**：没有"已锁定/未生效"状态反馈；服务失败只靠一次性 Toast/弹窗；没有悬浮球、桌面快捷方式、按应用规则等现代入口。
9. **UI 过时**：无 Material You/动态色/深色跟随（深色还要付费），列表行长文案被截断，信息层级弱。
10. **依赖旧式系统设置修改**：在越来越收紧的 Android 版本/厂商 ROM 上（如评论里的 YouTube 全屏冲突、各家旋转表现不一）更易出兼容问题；我们的悬浮窗 `screenOrientation` 方案不碰全局设置、进程死亡自动释放，正好打这一点。

---

## 9. 与 ScreenRotator3 对比

| 维度 | Control Screen Orientation 4.4 | ScreenRotator3（当前 main） |
|---|---|---|
| 装机/口碑 | 1000 万+，4.2 分（约 3.2 万条评价） | 新品 |
| 体积 | 4.49 MB | **244 KB APK / 265 KB AAB**（约 1/18） |
| 系统覆盖 | Android 6+（minSdk 23） | Android 12+（API 31，覆盖主流在售机） |
| 锁方向原理 | 改 `accelerometer_rotation` + `user_rotation` + 1×1 悬浮窗 | 1×1 透明悬浮窗 `LayoutParams.screenOrientation`，**不改系统设置** |
| 权限 | 悬浮窗 + 修改系统设置 + 通知 + 自启（+GMS 计费） | 悬浮窗（+通知，用于控制条）；无 WRITE_SETTINGS |
| 异常退出副作用 | 自动旋转被关、需手动恢复 | 悬浮窗消失即自动释放 |
| 方向选项 | 传感器 + 0/90/180/270（角度语义） | 自动/竖屏/反向竖屏/横屏/反向横屏（图标+名称+朝向锚点） |
| 通知栏控制条 | 免费，5 键+可选 X；HyperOS 默认同样被收进「更多通知」（测试时主区域展示系用户手动设了「不收纳」） | 免费，5 键带锚点图标；HyperOS 默认被收进「更多通知」，需用户设"不收纳" |
| 快捷设置磁贴 | **付费**，简单循环，无选择面板 | **免费**，5 行方向选择面板 + 状态副标题 |
| 悬浮球 | 无 | 有（罗盘控制盘，可拖拽吸边） |
| 桌面长按快捷方式 | 无 | 有（4 个静态快捷方式） |
| 主题/深色 | 付费 | 免费（跟随系统/浅/深） |
| 开机自启 | 免费开关 | 打开 App 自动补锁（无独立开机广播开关） |
| 停止防误触 | 通知栏 X → App 内确认框 | 通知栏直接切回自动；无确认框 |
| 语言 | 英文+阿拉伯语；中文系统仍英文 | 跟随系统，中英双语 |
| 内购/广告 | Play 内购 + 本地 banner 广告；无 GMS 不可购 | 无广告、无内购 |
| 中文市场适配 | 差（英文 only、依赖 GMS） | 好（中文文案、无 GMS 依赖） |

---

## 10. 可借鉴 / 可行动项

**建议借鉴（按优先级）：**
1. **~~通知控制条进入 HyperOS 通知中心主区域~~（已作废）**：经核实竞品测试机上的主区域展示来自用户手动设置的「不收纳」，并非竞品实现差异。HyperOS 对自定义通知的折叠是系统级策略，App 侧无法通过通道重要性/`setOngoing`/布局高度等参数绕过；可行做法只是像现在这样在 README/引导里说明「长按通知 → 不收纳」。
2. **停止/切换的防误触确认**：竞品在通知栏 X 上加了二次确认（虽然多一步，但避免误停服务导致方向突变）。可评估给「停止/切回自动」加轻量确认或撤销提示，或至少保留我们现有的"点一下即切"但提供触感/Toast 反馈。
3. **"开机自启"作为显式开关**：竞品把它做成用户可见开关（免费），心智清晰；我们目前是"打开 App 自动补锁"，可在设置面板补一行「开机自动恢复上次方向」说明或开关，减少用户疑惑。
4. **通知栏可选停止按钮**：竞品把"是否在通知条显示停止按钮"做成免费可选项；我们的通知条目前只有 5 个方向，可评估加入可选的停止/自动按钮（或长按自动回自动），但是否显示停止按钮只影响按钮数，不改变 HyperOS 对自定义通知的收纳策略。
5. **商店文案/对比页主打差异点**：针对竞品弱点直接打——「不改系统设置、不残留自动旋转关闭」「无 GMS/国内机完整可用」「磁贴/悬浮球/主题全部免费」「中文跟随系统」「244 KB 极小包体」。同时可在 ASO 中覆盖竞品品牌词（control screen orientation / control screen rotation）与"反向竖屏/倒屏/屏幕坏了 旋转"等场景词（Play 评论显示大量用户是为碎屏、充电口朝上、耳机孔在上等场景而来）。

**不建议学：**
- 用 `WRITE_SETTINGS` 改全局旋转（权限重、异常残留、与现代 ROM 冲突多）。
- 把磁贴/主题等基础体验锁付费、用本地横幅广告占首屏。
- 首启连推三项权限、无隐私同意。

---

## 11. 实测证据索引（`.workbuddy/tmp/competitor/`）

- `01_main.png` 首启通知权限自绘弹窗；`03_main_s.jpg` 授权后主界面
- `06_select_orientation_s.jpg` 方向选择弹窗；`07_app_theme_s.jpg` / `26_qs_tile_s.jpg` / `27_persist_notif_s.jpg` 付费锁定弹窗
- `08_buy_s.jpg` Billing 不可用报错；`09_help_s.jpg`～`11_help3_s.jpg` Help 磁贴教程；`13_about_s.jpg` 关于页
- `16_shade_s.jpg` / `21_expanded_s.jpg` 通知控制条（默认 5 键 / 展开）；`23_shade_stopbtn_s.jpg` 开启 X 后的 6 键；`24_after_stop_s.jpg` 停止确认框
- `19_after270.png` / `20_after180_s.jpg` 旋转生效
- `control-screen-orientation-4.4.apk` APK 副本；`manifest_tree.txt`、`res.txt`、`dex_dump.txt` 静态分析中间产物
