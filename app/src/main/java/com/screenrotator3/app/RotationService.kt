package com.screenrotator3.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.BatteryManager
import android.provider.Settings
import android.util.Log
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.screenrotator3.app.widget.RotationWidgetUpdater
import java.util.concurrent.atomic.AtomicInteger

/**
 * 常驻前台服务：持有方向控制窗口（[OverlayController]）与可选的悬浮球
 * （[FloatingBallController]），并通过通知栏提供五个方向的快捷切换。
 *
 * 之所以需要前台服务：悬浮窗需要长期挂在 WindowManager 上，
 * 由前台服务承担后台持续运行的合规要求（Android 12+ 的后台启动 / 前台服务限制）。
 *
 * 运行条件：锁定了某个方向、开启了悬浮球、或打开了通知栏控制条。三者都不满足时立刻退出。
 */
class RotationService : Service() {

    private lateinit var overlay: OverlayController
    private lateinit var ball: FloatingBallController
    private lateinit var appMonitor: ForegroundAppMonitor

    /**
     * 用户可见文案统一走这个 Context。
     *
     * 每次通过 [DisplayContext.wrap] 按当前偏好现取、不缓存：这样无论系统语言切换
     * （[onConfigurationChanged] 触发重建）还是用户在设置里切换语言模式
     * （[onLanguageModeChanged] 触发重建），通知、通道与磁贴文案都会按新的语言配置重建。
     */
    private val uiContext: Context get() = DisplayContext.wrap(applicationContext)

    /** 上次看到的系统语言列表，用来区分「系统语言变了」与普通的旋转/深浅色变化。 */
    private var lastLocales = ""

    private var currentMode = RotationMode.AUTO
    private var ballEnabled = false
    private var barEnabled = false
    private var appRulesEnabled = false

    /**
     * 全局暂停标记：暂停时保留 currentMode 与规则接管上下文，但不向系统提交方向、
     * 暂停期间规则变化也不生效；恢复时按最新配置重新计算。
     */
    private var paused = false

    /** 最近一次前台监听上报的其它应用包名；暂停期间只记录不生效，恢复时用于判断规则/基线。 */
    private var lastForegroundPackage: String? = null

    /** 当前正由哪个应用的规则接管方向；null 表示当前处于全局/手动方向。 */
    private var activeRulePackage: String? = null

    /** 进入规则应用前保存的原始方向；退出规则应用后恢复到该方向。 */
    private var baselineMode: RotationMode = RotationMode.AUTO

    /**
     * 桌面规则为「跟随上个应用」时定下的方向：进入桌面那一刻上一个应用生效的方向。
     * 停留桌面期间固定沿用；没有记录时退回全局基线。
     */
    private var followPreviousMode: RotationMode? = null

    /** 用户在某个规则应用内手动改过方向后记录该包名，停留期间不抢回控制权。 */
    private var manualOverridePackage: String? = null

    /**
     * 用户主动选择的全局基线方向（不含规则与条件接管）。
     *
     * 与 [baselineMode]（规则接管前的基线，落盘在 [AppRulePrefs]）分开维护：
     * 条件接管只记录/恢复自己的基线，不污染规则基线；规则接管也不改写全局基线。
     */
    private var globalBaseline: RotationMode = RotationMode.AUTO

    /** 当前真实成立且已启用的自动触发条件集合（充电/耳机，可能同时命中）。 */
    private var activeTriggers: Set<TriggerCondition> = emptySet()

    /** 进入条件会话前保存的全局基线，落盘在 [AutoTriggerPrefs]，进程重建后恢复。 */
    private var triggerBaseline: RotationMode = RotationMode.AUTO

    /** 本次条件会话内用户是否手动改过方向；成立时本次会话不再被条件抢回。 */
    private var triggerManualOverride = false

    private var chargingConnected = false
    private var headsetPlugged = false
    private var triggerReceiverRegistered = false

    /** 注册监听时系统会立即补发粘性广播，先屏蔽重入，由 [syncTriggerMonitoring] 统一读取初始状态。 */
    private var suppressTriggerEvents = false

    private val triggerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (suppressTriggerEvents) return
            if (!AutoTriggerPrefs.isAnyEnabled(this@RotationService)) return
            val i = intent ?: return
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    chargingConnected = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                }
                Intent.ACTION_POWER_CONNECTED -> chargingConnected = true
                Intent.ACTION_POWER_DISCONNECTED -> chargingConnected = false
                AudioManager.ACTION_HEADSET_PLUG -> {
                    headsetPlugged = i.getIntExtra(EXTRA_HEADSET_STATE, 0) == 1
                }
                else -> return
            }
            onTriggerStateChanged()
        }
    }

    /** 最近一次进入 onStartCommand（服务启动命令回调）的启动编号，供异步停服时校验。 */
    private var latestStartId = -1

    /**
     * 面板弹出时判定要藏起来的球（面板后到、球已压在面板内容上）；面板关闭时清零并放回。
     * 只在面板弹出那一刻判定一次：之后球再被拖进/开进面板区域都算后来居上，显示在面板之上。
     */
    private var ballHiddenBySheet = false

    /** 当前服务生命周期内是否已成功调用过一次 startForeground（提升为前台服务）。 */
    private var hasPromoted = false

    override fun onCreate() {
        super.onCreate()
        running = true
        instance = this
        lastLocales = resources.configuration.locales.toLanguageTags()
        overlay = OverlayController(this)
        ball = FloatingBallController(
            context = this,
            onSelect = { mode ->
                // 领号必须在点击当下（收起动画之前）：动画结束后若已有更新选择生效，这次提交会过期被丢弃
                val seq = ModeOrder.issue(this)
                val commit: () -> Unit = { applyMode(mode, seq) }
                commit
            },
            onDismiss = { onBallDismissed() }
        )
        appMonitor = ForegroundAppMonitor(this) { pkg, fromSelf -> onForegroundAppChanged(pkg, fromSelf) }
        // 恢复可能因进程重建残留的规则接管上下文，确保退出规则应用后仍能回到原来的方向
        activeRulePackage = AppRulePrefs.loadActiveRulePackage(this)
        baselineMode = AppRulePrefs.loadBaselineMode(this)
        followPreviousMode = AppRulePrefs.loadFollowPreviousMode(this)
        // 恢复条件接管上下文：基线、仍生效的条件与手动覆盖标记，避免条件方向被误当成全局方向
        activeTriggers = AutoTriggerPrefs.loadActiveConditions(this)
        triggerBaseline = AutoTriggerPrefs.loadBaseline(this)
        triggerManualOverride = AutoTriggerPrefs.loadManualOverride(this)
        // 暂停标记跨进程死亡保留：服务重建后先按落盘状态还原，等命令到达再按新状态流转
        paused = RotationPrefs.loadPaused(this)
        currentMode = RotationPrefs.load(this)
        // 全局基线：优先取单独持久化的值（不含规则/条件方向）；旧版本没有该记录时按接管上下文推导一次并落盘
        globalBaseline = RotationPrefs.loadGlobalBaseline(this) ?: when {
            activeTriggers.isNotEmpty() -> triggerBaseline
            activeRulePackage != null -> baselineMode
            else -> currentMode
        }.also { RotationPrefs.saveGlobalBaseline(this, it) }
        createChannel()
    }

    /**
     * 系统语言切换后重建文案：通知标题/正文、控制条按钮的无障碍描述、通知通道名称与磁贴。
     * 只在语言列表变化时触发；旋转、深浅色等其它配置变化直接忽略。
     * 不碰 [applyState] —— 方向锁定与悬浮窗保持原样，屏幕不该闪一下。
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val locales = newConfig.locales.toLanguageTags()
        if (locales == lastLocales) return
        lastLocales = locales
        refreshDisplay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val trackedStart = intent?.getBooleanExtra(EXTRA_TRACKED_START, false) == true
        // 桌面小部件的总开关（1×1 或网格电源键）：按当前真实状态翻转。点按时刻的服务状态为准，
        // 不依赖小部件渲染时的旧快照；处于全局暂停时视为“关”，点按恢复上次生效的方向。
        val isToggleCommand = intent?.action == ACTION_TOGGLE
        val requested = when {
            isToggleCommand -> {
                val current = RotationPrefs.load(this)
                if (!paused && !current.isAuto) RotationMode.AUTO else RotationPrefs.loadLastActive(this)
            }
            intent?.hasExtra(EXTRA_MODE) == true -> {
                RotationMode.fromKey(intent.getStringExtra(EXTRA_MODE))
            }
            else -> RotationPrefs.load(this)
        }
        ballEnabled = if (intent?.hasExtra(EXTRA_BALL) == true) {
            intent.getBooleanExtra(EXTRA_BALL, false)
        } else {
            FloatingBallPrefs.isEnabled(this)
        }
        // 用户此刻开启球：球是后来出现的一方，之前被面板藏起的判定作废
        if (intent?.getBooleanExtra(EXTRA_BALL, false) == true) ballHiddenBySheet = false
        barEnabled = NotificationBarPrefs.isEnabled(this)
        val appRulesWanted = AppRulePrefs.isEnabled(this) && UsageAccessPermissionPage.hasPermission(this)
        val isAppRulesToggle = intent?.getBooleanExtra(EXTRA_APP_RULES_TOGGLE, false) == true
        val isRulesUpdated = intent?.getBooleanExtra(EXTRA_RULES_UPDATED, false) == true
        val isTriggersUpdated = intent?.getBooleanExtra(EXTRA_TRIGGERS_UPDATED, false) == true
        val isRestoreCommand = intent?.getBooleanExtra(EXTRA_RESTORE, false) == true
        appRulesEnabled = appRulesWanted

        // 条件监听：按需动态注册并读取当前真实插电/耳机状态，维护条件会话上下文（暂停时只记录不转屏）
        syncTriggerMonitoring()

        // 暂停/恢复命令：通知栏暂停键用 TOGGLE（到达这一刻再翻转，避免通知还旧着时传错目标），
        // 主界面/API 明确指定目标状态。任何正常的「选定方向」命令都等同退出暂停并应用该方向。
        val isPauseToggle = intent?.getBooleanExtra(EXTRA_PAUSE_TOGGLE, false) == true
        val isPauseCommand = isPauseToggle || intent?.hasExtra(EXTRA_PAUSED) == true
        val isManualModeCommand = isToggleCommand || (
            intent?.hasExtra(EXTRA_MODE) == true &&
                !isAppRulesToggle && !isRulesUpdated && !isTriggersUpdated &&
                !isRestoreCommand &&
                !intent.hasExtra(EXTRA_BALL) &&
                intent.getBooleanExtra(EXTRA_BAR_TOGGLE, false) != true &&
                !isPauseCommand
            )
        val desiredPaused = when {
            isPauseToggle -> !paused
            isPauseCommand -> intent?.getBooleanExtra(EXTRA_PAUSED, false) == true
            isManualModeCommand -> false
            else -> paused
        }
        // 恢复命令即使暂停标记已被界面预先落盘为 false，也必须按「恢复」重新计算目标状态
        val resumingPause = isPauseCommand && !desiredPaused

        // 方向命令先过顺序门：带序号（快捷方式/磁贴/悬浮球/面板/主界面）的沿用点击时领的号；
        // 通知栏 PendingIntent 无法携带点击时刻，按到达服务这一刻补号。
        val seq = intent?.getLongExtra(EXTRA_SEQ, 0L)?.takeIf { it > 0 } ?: ModeOrder.issue(this)
        val accepted = ModeOrder.accept(seq)

        // 第一件事永远是调用 startForeground（提升为前台服务），所有分支（包括「只刷文案」、
        // 「过期命令」和「马上退出」）都躲不开。
        // 只有由 startSafely（安全启动前台服务）打标投递的请求才抵消 pendingStarts（待兑现启动计数），
        // 避免 PendingIntent（延迟意图）或普通 startService（普通启动服务）误扣计数。
        // 标题取被接受的模式与暂停状态，过期命令不能把通知闪成旧方向/旧暂停态。
        val shownPaused = if (accepted) desiredPaused else RotationPrefs.loadPaused(this)
        promote(if (accepted) requested else RotationPrefs.load(this), shownPaused)
        if (trackedStart) {
            pendingStarts.getAndUpdate { if (it > 0) it - 1 else 0 }
        }

        // 通知栏控制条是系统通知栏里的 RemoteViews，点击不经过本应用的 View，无法 performHapticFeedback：
        // 命令被接受后用轻振动补上点击反馈（系统的触感反馈总开关由 hapticTick 自己遵守）
        if (accepted && intent?.getBooleanExtra(EXTRA_FROM_BAR, false) == true) hapticTick()

        // 晚到的旧命令：方向/开关已经由更新的请求决定，不再改动任何状态
        if (!accepted) {
            Log.d(TAG, "忽略过期方向请求 seq=$seq")
            updateNotification()
            // 若本条过期命令是唯一拉起服务的原因，没有任何状态可维持：履行完前台义务后退出。
            // 暂停与开启的自动触发条件本身算常驻理由，绝不能这样退出。
            if (currentMode.isAuto && !overlay.isAttached && !ball.isAttached && !barEnabled &&
                !appRulesEnabled && !hasTriggerReason() && !paused
            ) {
                if (stopSelfResult(startId) && hasPromoted) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                }
            }
            return START_NOT_STICKY
        }

        paused = desiredPaused

        // 统一目标解析：优先级「用户手动覆盖 > 按应用规则 > 触发条件 > 全局基线」。
        // 只有用户手选方向保持最高优先级直接采纳；其它命令先维护各自层状态，再由 resolveTargetMode 算出目标。
        val targetMode: RotationMode
        val fromRule: Boolean
        if (isManualModeCommand) {
            targetMode = requested
            fromRule = false
        } else if (isPauseCommand) {
            if (paused) {
                targetMode = currentMode
            } else {
                // 恢复：按当前真实前台应用与最新规则/条件配置一次性算对
                syncRuleStateOnResume()
                targetMode = resolveTargetMode()
            }
            fromRule = true
        } else {
            if (!appRulesEnabled) {
                clearRuleTakeover()
                manualOverridePackage = null
            } else if (isRulesUpdated) {
                // 规则列表发生了增删改：若当前正被某个应用接管，按新规则同步或解除接管
                val activePkg = activeRulePackage
                if (activePkg != null && AppRulePrefs.getRule(this, activePkg) == null) {
                    clearRuleTakeover()
                }
            }
            val selfRulesEditing = isRulesUpdated && appMonitor.isSelfInForeground()
            targetMode = if (paused || selfRulesEditing) currentMode else resolveTargetMode()
            fromRule = true
        }

        // 既没锁方向、也没开悬浮球、也没要控制条、也没启用按应用自动旋转、也没开启自动触发条件 —— 没有理由常驻。
        // 暂停自身就是一个常驻理由（供恢复使用），绝不能在这里 release。
        if (!paused && targetMode.isAuto && !ballEnabled && !barEnabled &&
            !appRulesEnabled && !hasTriggerReason()
        ) {
            release(startId, seq)
            return START_NOT_STICKY
        }

        // 暂停期间缺少悬浮窗权限只降级为不挂保活窗，不影响服务/通知供恢复使用
        if (!paused && !Settings.canDrawOverlays(this)) {
            Log.w(TAG, "悬浮窗权限未授予，停止服务")
            release(startId, seq)
            return START_NOT_STICKY
        }

        // 从设置面板开启悬浮球时带了「通知栏控制条」行的 y：先把球摆到它上方再挂窗口
        val anchorTopPx = intent?.getIntExtra(EXTRA_BALL_ANCHOR, 0) ?: 0
        if (anchorTopPx > 0) ball.placeAbove(anchorTopPx)

        // 若是用户主动通过主界面/磁贴/快捷方式/通知栏改方向（非规则开关/规则变更/条件更新/悬浮球或控制条开关指令），
        // 记录为新全局基线；主界面手动选择还会清空规则接管上下文
        val isFromMainScreen = intent?.getBooleanExtra(EXTRA_FROM_MAIN, false) == true
        if (isRestoreCommand) {
            Log.d(
                TAG,
                "restore applied=${requested.key} target=${targetMode.key} baseline=${globalBaseline.key} " +
                    "activeRule=$activeRulePackage manual=$manualOverridePackage"
            )
        }
        applyState(
            targetMode,
            startId,
            seq,
            fromRule = fromRule,
            suppressCurrentRule = !isFromMainScreen
        )
        if ((isRulesUpdated || resumingPause) && appRulesEnabled) {
            appMonitor.reevaluateNow()
        }
        // 不用 START_STICKY（粘性重启策略）：进程若被系统回收，静默拉起会按旧偏好重新锁方向，
        // 与“从最近任务划掉即释放”的语义冲突。宁可等用户手动再选一次。
        return START_NOT_STICKY
    }

    /**
     * 把服务提升为前台。
     *
     * 只在 [onStartCommand] 入口或未提升前的兜底拆除路径调用 —— 哪怕这次启动最终会立刻退出。
     */
    private fun promote(mode: RotationMode, paused: Boolean = false) {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(mode, paused),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        )
        hasPromoted = true
    }

    override fun onDestroy() {
        running = false
        hasPromoted = false
        latestStartId = -1
        if (instance === this) instance = null
        unregisterTriggerReceivers()
        appMonitor.stop()
        overlay.detach()
        ball.detach()
        RotationRuntime.onReleased()
        super.onDestroy()
    }

    /**
     * 用户从最近任务划掉本应用时，等同于点“自动（跟随系统）”：释放锁定。
     *
     * 注意：部分厂商 ROM（定制系统）划卡会直接杀进程、不回调此方法，那种情况下悬浮窗随进程销毁，
     * 释放结果相同，只是 [RotationPrefs] 里的旧模式不会被清成 auto（自动模式）。
     *
     * 只会对主界面所在任务执行释放：[ShortcutActionActivity] / [TileMenuActivity] 跑在各自
     * 独立的 taskAffinity 任务里，它们完成退出、任务被系统回收时同样会回调 onTaskRemoved，
     * 不能把刚才通过快捷方式/磁贴锁定的方向误当成「用户划卡」释放掉（真机实测：快捷方式选横屏
     * 后约 300ms 服务就释放锁定，桌面立刻把屏幕拉回竖屏）。
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (isTransientTask(rootIntent)) {
            super.onTaskRemoved(rootIntent)
            return
        }
        // 极端时序下若服务刚创建尚未进入 onStartCommand（服务启动命令回调），先兑现前台义务再退出
        if (!hasPromoted) {
            promote(RotationMode.AUTO, RotationPrefs.loadPaused(this))
        }
        // 划卡是用户当下最新的动作：领新号并用它封住此前所有还在路上的旧请求
        val seq = ModeOrder.issue(this)
        if (ModeOrder.accept(seq)) {
            release(seq = seq)
        }
        super.onTaskRemoved(rootIntent)
    }

    /**
     * 被移除的任务是否只是快捷方式 / 磁贴 / 桌面小部件的中转界面，而非应用主任务。
     *
     * 桌面小部件点击经 [com.screenrotator3.app.widget.WidgetActionActivity] 以独立任务启动，
     * 它 finish 后空任务被系统回收同样会回调 [onTaskRemoved]；若不在此放行，刚在 onStartCommand
     * 里锁定的方向会被立刻当成「划卡」释放（真机实测：方向网格小部件点方向按钮毫无反应）。
     */
    private fun isTransientTask(rootIntent: Intent?): Boolean {
        val className = rootIntent?.component?.className ?: return false
        return className == ShortcutActionActivity::class.java.name ||
            className == TileMenuActivity::class.java.name ||
            className == com.screenrotator3.app.widget.WidgetActionActivity::class.java.name
    }

    override fun onBind(intent: Intent?) = null

    /** 悬浮球选中某个方向后走这里：服务已经在跑，只需换锁定状态。 */
    private fun applyMode(mode: RotationMode, seq: Long) {
        if (!ModeOrder.accept(seq)) {
            Log.d(TAG, "忽略过期的悬浮球选择 seq=$seq")
            return
        }
        // 暂停期间从悬浮球选方向：等同退出暂停并应用该方向（applyState 会以非暂停态落盘）
        paused = false
        applyState(mode, seq = seq, fromRule = false)
    }

    /**
     * 监听到前台应用切换：匹配用户预设的规则，或退出规则应用后按统一解析结果恢复。
     *
     * [fromSelf] 表示这次切换是「刚离开本应用回到该应用」（见 [ForegroundAppMonitor]）。
     * 此时清掉上一次停留的手动覆盖标记：给规则应用（含桌面）手选过方向后进入本应用再返回，
     * 视为新的一次停留，规则应重新接管；否则手选过方向的那一整个停留期（且跨本应用中转）
     * 都会跳过规则，表现为「从本应用回桌面时桌面规则时灵时不灵」。
     */
    private fun onForegroundAppChanged(pkg: String, fromSelf: Boolean) {
        lastForegroundPackage = pkg
        if (fromSelf) manualOverridePackage = null
        Log.d(
            TAG,
            "onForeground pkg=$pkg fromSelf=$fromSelf rulesEnabled=$appRulesEnabled paused=$paused " +
                "manual=$manualOverridePackage activeRule=$activeRulePackage current=$currentMode " +
                "target=${resolveTargetMode()}"
        )
        if (!appRulesEnabled) return
        if (!Settings.canDrawOverlays(this)) return

        // 已经离开此前手动覆盖过方向的应用，清除临时覆盖标记
        if (manualOverridePackage != null && pkg != manualOverridePackage) {
            manualOverridePackage = null
        }
        // 暂停期间只记录前台变化，不改接管上下文、不触发任何旋屏；
        // 实际结果等恢复时由统一解析函数按当前前台与最新规则一次性算出
        if (paused) return
        // 仍停留在用户手动覆盖过方向的应用内：手动方向优先，规则与条件都不抢回
        if (pkg == manualOverridePackage) return

        syncRuleStateForForeground(pkg)
        val target = resolveTargetMode()
        if (target != currentMode) {
            val seq = ModeOrder.issue(this)
            if (ModeOrder.accept(seq)) {
                Log.d(TAG, "onForeground apply $target (from $currentMode) for $pkg")
                applyState(target, seq = seq, fromRule = true)
            }
        }
    }

    /**
     * 维护规则层状态（只改 [activeRulePackage] / [baselineMode] / [manualOverridePackage]，
     * 不改全局基线与条件上下文，也不直接提交方向）。
     */
    private fun syncRuleStateForForeground(pkg: String?) {
        if (!appRulesEnabled) {
            clearRuleTakeover()
            manualOverridePackage = null
            return
        }
        if (manualOverridePackage != null && pkg != manualOverridePackage) {
            manualOverridePackage = null
        }
        if (pkg != null && pkg == manualOverridePackage) return
        if (pkg == null) {
            if (activeRulePackage != null) clearRuleTakeover()
            return
        }
        val rule = AppRulePrefs.getRule(this, pkg)
        if (rule != null) {
            // 仅在首次进入规则应用组时保存规则基线（取全局基线，不把条件方向污染进规则上下文）；
            // 从规则应用 A 直接切到规则应用 B 时保留进入 A 之前的基线。
            if (activeRulePackage == null) {
                baselineMode = globalBaseline
            }
            activeRulePackage = pkg
            // 「跟随上个应用」在进入那一刻取当前生效方向（上一个应用把屏幕锁到哪就停在哪），
            // 停留期间固定沿用；普通规则不保留该值。
            followPreviousMode = if (rule == AppRule.FollowPrevious) currentMode else null
            AppRulePrefs.saveTakeoverState(
                this,
                activeRulePackage,
                baselineMode,
                followPreviousMode
            )
        } else if (activeRulePackage != null) {
            clearRuleTakeover()
        }
    }

    /** 从暂停恢复时按当前真实前台应用同步规则层状态。 */
    private fun syncRuleStateOnResume() {
        if (!appRulesEnabled) {
            clearRuleTakeover()
            manualOverridePackage = null
            return
        }
        val foreground = appMonitor.readCurrentPackage() ?: lastForegroundPackage
        syncRuleStateForForeground(foreground)
    }

    /**
     * 统一的目标方向解析函数：
     * 优先级「用户手动覆盖 > 按应用规则 > 触发条件 > 全局基线」。
     *
     * 各层只维护自己的状态（规则层 [activeRulePackage]、条件层 [activeTriggers]、
     * 全局基线 [globalBaseline]），不互相覆写基线。
     */
    private fun resolveTargetMode(): RotationMode {
        // 规则应用内用户手动覆盖期间：本次停留以用户手选方向为准（规则与条件都不抢回）
        if (appRulesEnabled && manualOverridePackage != null) return globalBaseline
        val activePkg = activeRulePackage
        if (activePkg != null && activePkg != manualOverridePackage) {
            when (val rule = AppRulePrefs.getRule(this, activePkg)) {
                is AppRule.Fixed -> return rule.mode
                // 桌面跟随上个应用：沿用进入桌面时定下的方向；没有记录（如冷启动找不到上一个应用）退回全局基线
                AppRule.FollowPrevious -> return followPreviousMode ?: globalBaseline
                null -> Unit
            }
        }
        if (activeTriggers.isNotEmpty() && !triggerManualOverride) {
            return triggerTargetMode()
        }
        return globalBaseline
    }

    /** 当前生效条件的目标方向：同时命中时「充电时 > 耳机时」。 */
    private fun triggerTargetMode(): RotationMode {
        val condition = when {
            TriggerCondition.CHARGING in activeTriggers -> TriggerCondition.CHARGING
            TriggerCondition.HEADSET in activeTriggers -> TriggerCondition.HEADSET
            else -> return globalBaseline
        }
        return AutoTriggerPrefs.targetMode(this, condition)
    }

    private fun clearRuleTakeover() {
        activeRulePackage = null
        baselineMode = RotationMode.AUTO
        followPreviousMode = null
        manualOverridePackage = null
        AppRulePrefs.clearTakeoverState(this)
    }

    // ---------------------------------------------------------------- 自动触发条件（充电 / 耳机）

    /** 服务是否因「至少开启了一个自动触发条件」而必须常驻。 */
    private fun hasTriggerReason(): Boolean = AutoTriggerPrefs.isAnyEnabled(this)

    private fun readChargingConnected(): Boolean {
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        return plugged != 0
    }

    private fun readHeadsetPlugged(): Boolean {
        val sticky = registerReceiver(null, IntentFilter(AudioManager.ACTION_HEADSET_PLUG))
        return sticky?.getIntExtra(EXTRA_HEADSET_STATE, 0) == 1
    }

    /**
     * 同步条件监听器与当前真实硬件状态，并维护条件会话上下文（不直接提交方向）。
     *
     * 必须用当前真实状态初始化：开启条件或服务重建时已经插电/插着耳机要立即生效，
     * 不要求重新插拔；不成立时不得误触发。监听全部动态注册、随服务生命周期注销。
     */
    private fun syncTriggerMonitoring() {
        val anyEnabled = AutoTriggerPrefs.isAnyEnabled(this)
        if (!anyEnabled) {
            unregisterTriggerReceivers()
            chargingConnected = false
            headsetPlugged = false
            syncTriggerContext()
            return
        }
        registerTriggerReceiversIfNeeded()
        chargingConnected = readChargingConnected()
        headsetPlugged = readHeadsetPlugged()
        syncTriggerContext()
    }

    private fun registerTriggerReceiversIfNeeded() {
        if (triggerReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(AudioManager.ACTION_HEADSET_PLUG)
        }
        // 这些均为系统受保护广播，第三方应用无法伪造；声明导出一致性以便系统进程送达
        suppressTriggerEvents = true
        try {
            ContextCompat.registerReceiver(
                this,
                triggerReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            triggerReceiverRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "注册条件监听广播失败", t)
        } finally {
            suppressTriggerEvents = false
        }
    }

    private fun unregisterTriggerReceivers() {
        if (!triggerReceiverRegistered) return
        triggerReceiverRegistered = false
        runCatching { unregisterReceiver(triggerReceiver) }
            .onFailure { Log.w(TAG, "注销条件监听广播失败", it) }
    }

    /** 依据已启用条件与真实硬件状态，维护当前条件会话（基线、命中集合、手动覆盖标记）。 */
    private fun syncTriggerContext(): Boolean {
        val realActive = buildSet {
            if (AutoTriggerPrefs.isEnabled(this@RotationService, TriggerCondition.CHARGING) &&
                chargingConnected
            ) {
                add(TriggerCondition.CHARGING)
            }
            if (AutoTriggerPrefs.isEnabled(this@RotationService, TriggerCondition.HEADSET) &&
                headsetPlugged
            ) {
                add(TriggerCondition.HEADSET)
            }
        }
        if (realActive.isEmpty()) {
            if (activeTriggers.isNotEmpty() || triggerManualOverride) {
                activeTriggers = emptySet()
                triggerManualOverride = false
                triggerBaseline = RotationMode.AUTO
                AutoTriggerPrefs.clearTakeover(this)
                return true
            }
            return false
        }
        if (activeTriggers.isEmpty()) {
            // 新条件会话：记录进入条件前的全局基线
            activeTriggers = realActive
            triggerBaseline = globalBaseline
            triggerManualOverride = false
            AutoTriggerPrefs.saveTakeover(this, activeTriggers, triggerBaseline, triggerManualOverride)
            return true
        }
        if (activeTriggers != realActive) {
            // 连续会话内命中集合变化（两条件同开只退出一个、或会话中新增命中）：
            // 保留进入时的基线与手动覆盖状态，目标方向交由统一解析按优先级重算
            activeTriggers = realActive
            AutoTriggerPrefs.saveTakeover(this, activeTriggers, triggerBaseline, triggerManualOverride)
            return true
        }
        return false
    }

    /**
     * 播放某个条件广播后：更新会话上下文，仅当条件成立情况真的发生变化、且不在本应用界面时
     * 才提交新方向。
     *
     * 系统会周期性重发粘性的 ACTION_BATTERY_CHANGED（真机约每分钟一次），即使插拔状态毫无变化。
     * 不能把这种广播当成重新评估一切的时机：本应用自己的界面不参与前台规则，但 activeRulePackage
     * 仍停留在进入本应用前的那个应用（常见是桌面），一旦按旧上下文解析就会把桌面规则套到规则页上，
     * 表现为改完桌面规则后静置一两分钟屏幕自己转了。
     */
    private fun onTriggerStateChanged() {
        val changed = syncTriggerContext()
        val selfForeground = appMonitor.isSelfInForeground()
        Log.d(TAG, "onTriggerStateChanged changed=$changed self=$selfForeground")
        if (!changed) return
        if (paused) return
        if (!Settings.canDrawOverlays(this)) return
        if (selfForeground) return
        val target = resolveTargetMode()
        if (target == currentMode) return
        val seq = ModeOrder.issue(this)
        if (!ModeOrder.accept(seq)) return
        applyState(target, seq = seq, fromRule = true)
    }

    private fun clearTriggerTakeover() {
        activeTriggers = emptySet()
        triggerManualOverride = false
        triggerBaseline = RotationMode.AUTO
        AutoTriggerPrefs.clearTakeover(this)
    }

    /** 同步前台应用监听器的启停状态。 */
    private fun syncAppMonitor() {
        val shouldRun = appRulesEnabled &&
            UsageAccessPermissionPage.hasPermission(this) &&
            Settings.canDrawOverlays(this)
        if (shouldRun) {
            appMonitor.start()
        } else {
            appMonitor.stop()
        }
    }

    /**
     * 长按悬浮球直接关闭：与设置面板里关掉开关走同一套状态流转（开关落盘、摘掉窗口、
     * 刷新通知与控制中心磁贴、广播给界面），方向锁定或通知栏控制条仍在时服务继续常驻。
     */
    private fun onBallDismissed() {
        if (!ballEnabled) return
        ballEnabled = false
        FloatingBallPrefs.setEnabled(this, false)
        val seq = ModeOrder.issue(this)
        // 应用界面没开时系统 Toast 在部分 ROM 上会被拦截（实测 HyperOS 不弹），改用应用自己的悬浮窗提示
        val text = uiContext.getString(R.string.toast_ball_dismissed)
        if (!OverlayHint.show(this, text)) {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        }
        applyState(currentMode, seq = seq, fromRule = true)
    }

    private fun applyState(
        mode: RotationMode,
        startId: Int = latestStartId,
        seq: Long = ModeOrder.latestIssued(),
        fromRule: Boolean = true,
        suppressCurrentRule: Boolean = true
    ) {
        if (!fromRule) {
            // 用户手动切换了方向：更新全局基线。
            // 条件会话期间同时记下手动覆盖标记并同步条件基线，保证本次条件会话不再抢回；
            // 条件解除后下次重新进入条件时才会再次接管。
            globalBaseline = mode
            RotationPrefs.saveGlobalBaseline(this, mode)
            if (activeTriggers.isNotEmpty()) {
                triggerBaseline = mode
                triggerManualOverride = true
                AutoTriggerPrefs.saveTakeover(
                    this,
                    activeTriggers,
                    triggerBaseline,
                    triggerManualOverride
                )
            }
            // 若是从悬浮球/通知栏/磁贴等在规则应用内部手动切换，暂停该应用本次停留期间的规则接管；
            // 若是从本应用主界面主动调整全局方向，则清空接管上下文，下次进入规则应用时仍正常生效。
            if (appRulesEnabled) {
                val activePkg = activeRulePackage
                if (activePkg != null) {
                    manualOverridePackage = if (suppressCurrentRule) activePkg else null
                    activeRulePackage = null
                    followPreviousMode = null
                    AppRulePrefs.clearTakeoverState(this)
                } else if (!suppressCurrentRule) {
                    manualOverridePackage = null
                }
            } else {
                manualOverridePackage = null
            }
        }

        if (paused) {
            // 全局暂停：保留 mode 与接管上下文（供恢复时计算），撤掉方向请求并挂 UNSPECIFIED 保活窗。
            // 暂停期间前台应用监听/悬浮球/控制条仍要正常维护，只是不再把屏幕转走；
            // 暂停本身是常驻理由，所以这里绝不走 release()。
            currentMode = mode
            RotationPrefs.save(this, mode, seq, paused = true, recordLastActive = !fromRule)
            FloatingBallPrefs.setEnabled(this, ballEnabled)
            // 先摘掉锁定窗口，再按需挂一个不提交方向请求的 UNSPECIFIED 保活窗；
            // 保活窗失败仅降级为不挂窗（例如权限被收回），不影响暂停状态与服务常驻。
            overlay.detach()
            if (!overlay.holdKeepAlive()) {
                Log.w(TAG, "暂停保活窗口创建失败，退化为不挂窗")
            }
            RotationRuntime.onPaused()
            ball.setMode(mode)
            ball.setPaused(true)
            syncBall()
            syncAppMonitor()
            updateNotification()
            RotationTileService.requestRefresh(this)
            RotationWidgetUpdater.requestUpdate(this)
            sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
            return
        }

        if (mode.isAuto && !ballEnabled && !barEnabled && !appRulesEnabled && !hasTriggerReason()) {
            release(startId, seq)
            return
        }

        currentMode = mode
        RotationPrefs.save(this, mode, seq, paused = false, recordLastActive = !fromRule)
        FloatingBallPrefs.setEnabled(this, ballEnabled)

        if (mode.isAuto) {
            // 开启「按应用自动旋转」或自动触发条件时保留一个不提交方向请求的常驻窗口（UNSPECIFIED）：
            // 厂商省电策略（实测 Redmi / HyperOS 的 Greezer）会在其它应用进入前台后冻结本应用进程，
            // 即便有前台服务与常驻通知也不例外；进程被冻结后监听就停了，规则/条件永远无法触发。
            // 持有这个 1×1 透明窗口可避免被冻结，方向仍交还系统决定，效果与移除窗口一致。
            if (appRulesEnabled || hasTriggerReason()) {
                if (!overlay.holdKeepAlive()) {
                    // 仅放弃保活窗：保活失败不应连带复位悬浮球开关、摘掉悬浮球或停掉通知栏控制条
                    Log.w(TAG, "保活方向窗口创建失败，退化为不挂保活窗")
                }
            } else {
                overlay.detach()
            }
            RotationRuntime.onReleased()
        } else if (overlay.lock(mode)) {
            // 只有窗口真的挂上去了，才承认“方向由我们持有”
            RotationRuntime.onApplied(mode)
        } else {
            Log.w(TAG, "方向控制窗口创建失败，停止服务")
            RotationRuntime.onReleased()
            release(startId, seq)
            return
        }

        ball.setMode(mode)
        ball.setPaused(false)
        syncBall()
        syncAppMonitor()

        updateNotification()
        RotationTileService.requestRefresh(this)
        RotationWidgetUpdater.requestUpdate(this)
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
    }

    /**
     * 按「用户要不要球 + 面板弹出时是否判定藏球」同步悬浮球窗口。
     *
     * 隐藏时必须真的摘掉窗口（[FloatingBallController.detach]），不能只把 View 设成 GONE ——
     * 窗口还在，落在它那 54dp 上的点击就仍会被它消费（真机实测会把「通知栏控制条」的开关点成罗盘）。
     * 球的位置（贴哪边、多高）存在 controller 里，关闭面板重新挂上会回到原处。
     */
    private fun syncBall() {
        if (ballEnabled && !ballHiddenBySheet) {
            if (!ball.isAttached && !ball.attach()) {
                Log.w(TAG, "悬浮球创建失败，回退为关闭")
                ballEnabled = false
                FloatingBallPrefs.setEnabled(this, false)
            }
        } else {
            ball.detach()
        }
    }

    /**
     * 设置面板弹出（[rowTopPx] > 0）/ 关闭（0）时调用。
     *
     * 弹出时只判定一次：此刻球已压在「通知栏控制条」行及以下（两者有重叠）→ 面板后到，藏球；
     * 球整颗在行上方就不打扰它。球在面板打开期间才移进/开进重叠区的，算后来居上，
     * 不在这里重复判定，它会直接显示在面板之上。关闭时撤销藏球判定，把球放回原位。
     */
    private fun applySheetGeometry(rowTopPx: Int) {
        ballHiddenBySheet = rowTopPx > 0 && ballEnabled && ball.overlapsFrom(rowTopPx)
        syncBall()
    }

    /**
     * 移除悬浮窗、退出前台，交还系统决定方向。
     *
     * 使用 stopSelfResult(startId)（按启动编号停止并校验结果）避免误杀队列中更新的启动请求；
     * 仅在确认没有后续启动请求（返回 true）时才调用 stopForeground（退出前台并移除通知），
     * 防止队列尚有后续请求时提前降级制造非前台空窗期。
     */
    private fun release(startId: Int = latestStartId, seq: Long = ModeOrder.latestIssued()) {
        Log.i(TAG, "释放方向锁定：当前 ${currentMode.key}")
        clearRuleTakeover()
        clearTriggerTakeover()
        unregisterTriggerReceivers()
        appMonitor.stop()
        // 划卡/彻底释放要清掉暂停状态：保持既有「划卡 = 跟随系统并退出」的语义
        paused = false
        lastForegroundPackage = null
        globalBaseline = RotationMode.AUTO
        RotationPrefs.saveGlobalBaseline(this, RotationMode.AUTO)
        RotationPrefs.save(this, RotationMode.AUTO, seq, paused = false)
        // 划卡即释放：悬浮球开关也一并复位为关，避免重开应用后开关仍显示「开」却没有球
        FloatingBallPrefs.setEnabled(this, false)
        RotationRuntime.onReleased()
        ball.setPaused(false)
        overlay.detach()
        ball.detach()
        // 释放后状态已变成「跟随系统」，小部件必须同步回未锁定态
        RotationWidgetUpdater.requestUpdate(this)

        val stopped = if (startId >= 0) {
            stopSelfResult(startId)
        } else {
            stopSelf()
            true
        }

        if (stopped) {
            if (hasPromoted) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            }
            sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
        } else {
            Log.d(TAG, "队列中仍有更新的启动请求，暂不退出前台服务 (startId=$startId)")
        }
    }

    private fun updateNotification() {
        val notification = buildNotification(currentMode, paused)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    /**
     * 系统语言变化后重建文案：通知标题/正文、控制条按钮的无障碍描述、通知通道名称。
     * 用户切换语言模式后也走这里（见 [onLanguageModeChanged]）。
     * 不碰 [applyState] —— 方向锁定与悬浮窗保持原样，屏幕不该闪一下。
     */
    private fun refreshDisplay() {
        updateChannelText()
        updateNotification()
        RotationTileService.requestRefresh(this)
        RotationWidgetUpdater.requestUpdate(this)
    }

    /**
     * 同 id 重建通道可以更新 name/description（重要性只能降不能升，那也不影响这里）。
     * 取回系统里的通道对象再改字段，避免把用户改过的音效/震动重置回默认值。
     */
    private fun updateChannelText() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return
        channel.name = uiContext.getString(R.string.notify_channel_name)
        channel.description = uiContext.getString(R.string.notify_channel_desc)
        manager.createNotificationChannel(channel)
    }

    /**
     * 创建常驻通知的通道。
     *
     * 重要性用 [NotificationManager.IMPORTANCE_DEFAULT] 而不是 LOW：LOW 会被 Android 12+
     * 归入「静默通知」，折叠后 [Notification.DecoratedCustomViewStyle] 的自定义视图不再渲染，
     * 五个方向按钮就跟看不见了。这里用 DEFAULT 但把提示音、震动、灯全部关掉，体验仍是静默。
     *
     * 不能用「把 IMPORTANCE_LOW 改成 DEFAULT」的方式升级：Android 8 起通道一旦创建，
     * 重要性只能由 App 下调、不能上调，重复 create 传更高的值会被系统静默忽略。
     * 所以走换 id 迁移——建新通道，删旧通道，避免设置里留两条同名条目。
     *
     * 注意（真机实测，Redmi / HyperOS）：通道重要性提到 DEFAULT 甚至 HIGH、恢复默认提示音，系统仍然把
     * 这条通知收进「更多通知」。原因不在重要性，而是 MIUI 按「自定义通知」（自带 RemoteViews 布局）
     * 这个维度收纳，且没有对应的 App API 可以关闭。用户侧的一次性解法：
     * 展开「更多通知」→ 长按本通知 → 「不收纳」→ 确定（提示「自定义通知不收纳到"更多通知"」），
     * 设置后控制条直接常驻通知中心主区域，重装后需重做。详见 README「已知限制」。
     */
    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        for (legacy in LEGACY_CHANNEL_IDS) {
            if (manager.getNotificationChannel(legacy) != null) {
                manager.deleteNotificationChannel(legacy)
            }
        }

        val channel = NotificationChannel(
            CHANNEL_ID,
            uiContext.getString(R.string.notify_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = uiContext.getString(R.string.notify_channel_desc)
            setShowBadge(false)
            // 常驻控制条不该打扰：静音、不震动、不亮灯
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(current: RotationMode, paused: Boolean): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = when {
            // 暂停是独立状态：标题不显示某方向、也不显示「跟随系统」
            paused -> uiContext.getString(R.string.notify_title_paused)

            // 不再用字符串拼接：语序、标点、空格都交给翻译
            !current.isAuto -> uiContext.getString(
                R.string.notify_title_mode,
                uiContext.getString(current.labelRes)
            )

            ballEnabled -> uiContext.getString(R.string.notify_title_auto)
            appRulesEnabled -> uiContext.getString(R.string.notify_title_auto_app_rules)
            hasTriggerReason() -> uiContext.getString(R.string.notify_title_auto_triggers)
            else -> uiContext.getString(R.string.notify_title_auto_plain)
        }

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_rotation)
            .setContentTitle(title)
            .setContentIntent(contentIntent)
            .setColor(getColor(R.color.accent))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            // 默认是 DEFERRED：首次挂到前台后会延迟约 10 秒才展示，
            // 这段「空窗期」里通知容易被系统或 ROM 归入折叠区。立即展示更符合常驻控制条的预期。
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)

        if (!barEnabled) {
            // 控制条被关掉，但前台服务仍然需要一条通知。退化成最朴素的一条文本，
            // 不给它挂 RemoteViews，也不留任何可点的方向按钮；暂停时纯文本也要体现暂停态。
            return builder
                .setContentText(
                    uiContext.getString(
                        if (paused) R.string.notify_text_bar_off_paused else R.string.notify_text_bar_off
                    )
                )
                .build()
        }

        // 通知栏里只放图标、不放文字：下拉栏高度有限，五个方向加一个暂停/恢复图标已足够表达
        val views = RemoteViews(packageName, R.layout.notification_controls)
        for ((viewId, mode) in SLOT_IDS) {
            views.setInt(
                viewId,
                "setBackgroundResource",
                if (!paused && mode == current) R.drawable.bg_notif_slot_active else R.drawable.bg_notif_slot
            )
            views.setOnClickPendingIntent(viewId, modePendingIntent(mode))
            // RemoteViews 布局里的 android:contentDescription 由宿主进程按当前系统语言解析；
            // 系统语言变化时这里也会随通知重建一起刷新。
            views.setContentDescription(viewId, uiContext.getString(mode.labelRes))
        }
        // 第六个槽：暂停/恢复。暂停时按钮切为「恢复」并高亮，五个方向槽都不点亮
        views.setInt(
            R.id.slot_pause,
            "setBackgroundResource",
            if (paused) R.drawable.bg_notif_slot_active else R.drawable.bg_notif_slot
        )
        views.setImageViewResource(R.id.slot_pause, if (paused) R.drawable.ic_resume else R.drawable.ic_pause)
        views.setContentDescription(
            R.id.slot_pause,
            uiContext.getString(if (paused) R.string.notify_slot_desc_resume else R.string.notify_slot_desc_pause)
        )
        views.setOnClickPendingIntent(R.id.slot_pause, pausePendingIntent())

        return builder
            .setContentText(uiContext.getString(if (paused) R.string.status_paused else current.labelRes))
            .setCustomContentView(views)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .build()
    }

    private fun modePendingIntent(mode: RotationMode): PendingIntent {
        val intent = Intent(this, RotationService::class.java)
            .setAction(ACTION_SET_MODE)
            .putExtra(EXTRA_MODE, mode.key)
        // 用 getForegroundService：即使服务已被系统回收，点通知栏图标也能合法拉起前台服务
        return PendingIntent.getForegroundService(
            this,
            100 + mode.ordinal,
            intent.putExtra(EXTRA_FROM_BAR, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun pausePendingIntent(): PendingIntent {
        val intent = Intent(this, RotationService::class.java)
            .setAction(ACTION_SET_PAUSED)
            .putExtra(EXTRA_PAUSE_TOGGLE, true)
            .putExtra(EXTRA_FROM_BAR, true)
        return PendingIntent.getForegroundService(
            this,
            200,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    companion object {
        private const val TAG = "RotationService"

        /**
         * 通道 id 带版本后缀：重要性从 LOW 提到 DEFAULT 时，旧通道无法原地提级，
         * 只能换 id 重建。以后再要改重要性，同样改这里的后缀并把旧 id 加进
         * [LEGACY_CHANNEL_IDS]。
         */
        private const val CHANNEL_ID = "screen_rotation_v2"

        /** 1.0 用的旧通道（IMPORTANCE_LOW），创建新通道时顺手删掉，免得设置里出现两条同名项。 */
        private val LEGACY_CHANNEL_IDS = listOf("screen_rotation")

        private const val NOTIFICATION_ID = 1001

        /** 广播：方向或悬浮球状态发生变化，界面用它刷新。 */
        const val ACTION_STATE_CHANGED = "com.screenrotator3.app.action.STATE_CHANGED"

        private const val ACTION_SET_MODE = "com.screenrotator3.app.action.SET_MODE"
        private const val ACTION_SET_PAUSED = "com.screenrotator3.app.action.SET_PAUSED"

        /** 桌面小部件 1×1 开关 / 网格电源键：在服务收到点击时才判断开/关。 */
        internal const val ACTION_TOGGLE = "com.screenrotator3.app.action.WIDGET_TOGGLE"

        /**
         * 小部件按钮直接启动前台服务的 Intent：不带序号，由服务收到时补号，
         * 因此可以安全地预先放进 PendingIntent，点击时不需要经过广播或打开界面。
         */
        fun widgetSetIntent(context: Context, mode: RotationMode): Intent =
            Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)

        fun widgetToggleIntent(context: Context): Intent =
            Intent(context, RotationService::class.java)
                .setAction(ACTION_TOGGLE)

        /** 方向请求的顺序号：调用方在用户点击那一刻领取，随 Intent 带进服务做新旧判定。 */
        const val EXTRA_SEQ = "extra_seq"

        internal const val EXTRA_MODE = "extra_mode"
        private const val EXTRA_BALL = "extra_ball"

        /** 暂停目标状态（true 暂停 / false 恢复）；通知栏用 TOGGLE 让服务到达时再翻转。 */
        private const val EXTRA_PAUSED = "extra_paused"
        private const val EXTRA_PAUSE_TOGGLE = "extra_pause_toggle"

        /** 由通知栏控制条上的按钮发起：RemoteViews 没有本应用的 View，收到后由服务补一次轻振动。 */
        private const val EXTRA_FROM_BAR = "extra_from_bar"

        /** 从设置面板开启悬浮球时带上：面板内「通知栏控制条」行的屏幕 y 坐标。 */
        private const val EXTRA_BALL_ANCHOR = "extra_ball_anchor"
        private const val EXTRA_FROM_MAIN = "extra_from_main"

        /** 进程被杀后由界面恢复上次方向：不是用户重新手选，不得改写全局基线或规则接管状态。 */
        private const val EXTRA_RESTORE = "extra_restore"
        private const val EXTRA_BAR_TOGGLE = "extra_bar_toggle"
        private const val EXTRA_APP_RULES_TOGGLE = "extra_app_rules_toggle"
        private const val EXTRA_RULES_UPDATED = "extra_rules_updated"
        private const val EXTRA_TRIGGERS_UPDATED = "extra_triggers_updated"
        private const val EXTRA_TRACKED_START = "extra_tracked_start"

        /** AudioManager.ACTION_HEADSET_PLUG 粘性广播里的插入状态（1 = 已插入）。 */
        private const val EXTRA_HEADSET_STATE = "state"

        private val SLOT_IDS = linkedMapOf(
            R.id.slot_auto to RotationMode.AUTO,
            R.id.slot_portrait to RotationMode.PORTRAIT,
            R.id.slot_landscape to RotationMode.LANDSCAPE,
            R.id.slot_reverse_portrait to RotationMode.REVERSE_PORTRAIT,
            R.id.slot_reverse_landscape to RotationMode.REVERSE_LANDSCAPE
        )

        /**
         * 已发出但尚未在 onStartCommand 里 startForeground 兑现的「启动义务」笔数。
         *
         * 大于 0 时系统侧的 fgRequired 还是 true，此时任何 stopService 都会直接触发
         * ForegroundServiceDidNotStartInTimeException（见 [stopOrFinishInService]）。
         */
        private val pendingStarts = AtomicInteger(0)

        /**
         * 服务进程内是否活着。进程被杀时随之归零，因此它表达的是「此刻」而不是「上次」。
         * 界面用它判断要不要为「只开了控制条」这种情况补拉一次服务。
         */
        @Volatile
        private var running = false

        fun isRunning(): Boolean = running

        /** 存活中的服务实例。摘球是同进程内的界面动作，直接调用，不必再走广播。 */
        @Volatile
        private var instance: RotationService? = null

        /**
         * 设置面板弹出时上报「通知栏控制条」行的屏幕 y 坐标，关闭时传 0。
         *
         * 服务只在弹出这一刻判定一次：球已压到这条线及以下（重叠）→ 面板后到，藏球；
         * 球整颗在这条线以上就不打扰它。面板开着时球才进来的算后来居上，不藏。
         */
        fun setSheetGeometry(rowTopPx: Int) {
            instance?.applySheetGeometry(rowTopPx)
        }

        /**
         * 设置里切换语言模式后调用：服务在跑就重建通知栏 / 通道 / 磁贴文案；
         * 服务没在跑就只请求刷新磁贴，下次起服务时自然按新语言构建。
         */
        fun onLanguageModeChanged(context: Context) {
            val service = instance
            if (service != null) {
                service.refreshDisplay()
            } else {
                RotationTileService.requestRefresh(context)
                RotationWidgetUpdater.requestUpdate(context)
            }
        }

        /** 切换到指定方向；[RotationMode.AUTO] 表示释放锁定。返回是否成功交给服务处理。 */
        fun setMode(context: Context, mode: RotationMode): Boolean =
            setMode(context, mode, ModeOrder.issue(context), fromMainScreen = false)

        /** 用指定序号提交：延迟补做（等授权/等动画）沿用点击当下领的号，避免覆盖更新的选择。 */
        fun setMode(
            context: Context,
            mode: RotationMode,
            seq: Long,
            fromMainScreen: Boolean = false
        ): Boolean {
            // 先落盘（带序号保护，旧请求不会覆盖新选择）：界面/磁贴立刻读到的就是新状态，避免与进程退出竞态
            RotationPrefs.save(context, mode, seq)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)
                .putExtra(EXTRA_SEQ, seq)
                .putExtra(EXTRA_FROM_MAIN, fromMainScreen)

            if (mode.isAuto && !FloatingBallPrefs.isEnabled(context) &&
                !NotificationBarPrefs.isEnabled(context) &&
                !(AppRulePrefs.isEnabled(context) && UsageAccessPermissionPage.hasPermission(context)) &&
                !triggersReady(context)
            ) {
                return stopOrFinishInService(context, intent)
            }
            return startSafely(context, intent)
        }

        /**
         * 界面重新打开时恢复上次仍应生效的方向（服务/进程可能刚被杀过）。
         *
         * 与 [setMode] 的区别：这不是用户重新手选了「当前显示的方向」，所以不写全局基线、
         * 也不清规则接管/手动覆盖状态；服务按持久化的规则/条件上下文重新解析目标。
         * 例如进程死在桌面规则（反向横屏）里时，恢复后仍按桌面规则横屏，全局基线保持竖屏，
         * 离开桌面到无规则应用会回到竖屏，而不是把横屏永久写成全局默认。
         */
        fun restoreApplied(context: Context): Boolean {
            val mode = RotationPrefs.load(context)
            val seq = ModeOrder.issue(context)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)
                .putExtra(EXTRA_RESTORE, true)
                .putExtra(EXTRA_SEQ, seq)
            return startSafely(context, intent)
        }

        /**
         * 打开/关闭通知栏控制条。
         *
         * 打开就是让服务活起来 —— 前台服务一挂，通知（含那排五个按钮）立刻可见；
         * 关闭时若还有别的理由常驻（方向锁定、悬浮球、按应用自动旋转），服务不退出，只是把通知降级成纯文本。
         */
        fun setNotificationBarEnabled(context: Context, enabled: Boolean): Boolean {
            NotificationBarPrefs.setEnabled(context, enabled)
            val mode = RotationPrefs.load(context)
            val seq = ModeOrder.issue(context)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)
                .putExtra(EXTRA_BAR_TOGGLE, true)
                .putExtra(EXTRA_SEQ, seq)

            val paused = RotationPrefs.loadPaused(context)
            if (!enabled && !paused && mode.isAuto && !FloatingBallPrefs.isEnabled(context) &&
                !(AppRulePrefs.isEnabled(context) && UsageAccessPermissionPage.hasPermission(context)) &&
                !triggersReady(context)
            ) {
                return stopOrFinishInService(context, intent)
            }
            return startSafely(context, intent)
        }

        /**
         * 打开/关闭悬浮球；关闭后若没有锁定方向、控制条或按应用自动旋转，服务随之退出。
         * [anchorTopPx] 是面板内「通知栏控制条」行的屏幕 y：开启时把球重置到它上方。
         */
        fun setBallEnabled(context: Context, enabled: Boolean, anchorTopPx: Int = 0): Boolean {
            FloatingBallPrefs.setEnabled(context, enabled)
            val mode = RotationPrefs.load(context)
            val seq = ModeOrder.issue(context)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)
                .putExtra(EXTRA_BALL, enabled)
                .putExtra(EXTRA_BALL_ANCHOR, if (enabled) anchorTopPx else 0)
                .putExtra(EXTRA_SEQ, seq)

            val paused = RotationPrefs.loadPaused(context)
            if (!enabled && !paused && mode.isAuto && !NotificationBarPrefs.isEnabled(context) &&
                !(AppRulePrefs.isEnabled(context) && UsageAccessPermissionPage.hasPermission(context)) &&
                !triggersReady(context)
            ) {
                return stopOrFinishInService(context, intent)
            }
            return startSafely(context, intent)
        }

        /**
         * 打开/关闭「按应用自动旋转」。
         *
         * 开启后只要已同时获得悬浮窗权限和使用情况访问权限，服务就会常驻监听前台应用切换；
         * 关闭时若当前正处于规则接管状态，服务会先恢复进入规则应用之前的原始方向。
         */
        fun setAppRulesEnabled(context: Context, enabled: Boolean): Boolean {
            AppRulePrefs.setEnabled(context, enabled)
            val mode = RotationPrefs.load(context)
            val seq = ModeOrder.issue(context)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)
                .putExtra(EXTRA_APP_RULES_TOGGLE, true)
                .putExtra(EXTRA_SEQ, seq)

            val active = enabled && UsageAccessPermissionPage.hasPermission(context)
            val paused = RotationPrefs.loadPaused(context)
            if (!active && !paused && !FloatingBallPrefs.isEnabled(context) &&
                !NotificationBarPrefs.isEnabled(context) && !triggersReady(context)
            ) {
                val restore = if (AppRulePrefs.loadActiveRulePackage(context) != null) {
                    AppRulePrefs.loadBaselineMode(context)
                } else {
                    mode
                }
                if (restore.isAuto) {
                    return stopOrFinishInService(context, intent)
                }
            }
            return startSafely(context, intent)
        }

        /**
         * 全局暂停 / 恢复。
         *
         * 先按序号落盘暂停标记（界面/通知/磁贴立刻读到新状态），再交由服务撤掉方向请求或按
         * 当前前台应用与最新规则恢复。暂停/恢复与快速方向点击共用 [ModeOrder] 序号保护，
         * 避免连点时晚到的旧命令覆盖新选择。
         */
        fun setPaused(
            context: Context,
            paused: Boolean,
            seq: Long = ModeOrder.issue(context)
        ): Boolean {
            RotationPrefs.savePaused(context, paused, seq)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_PAUSED)
                .putExtra(EXTRA_PAUSED, paused)
                .putExtra(EXTRA_SEQ, seq)

            if (!paused) {
                // 恢复后若仍停在「跟随系统」且没有任何别的常驻理由，和选「自动」一样走服务内 release
                val mode = RotationPrefs.load(context)
                val rulesActive = AppRulePrefs.isEnabled(context) &&
                    UsageAccessPermissionPage.hasPermission(context)
                if (mode.isAuto && !FloatingBallPrefs.isEnabled(context) &&
                    !NotificationBarPrefs.isEnabled(context) && !rulesActive &&
                    !triggersReady(context)
                ) {
                    return stopOrFinishInService(context, intent)
                }
            }
            return startSafely(context, intent)
        }

        /** 通知服务应用规则已增删改，若当前正被某个应用接管则立即重新同步。 */
        fun notifyRulesChanged(context: Context): Boolean {
            if (!running) return false
            val mode = RotationPrefs.load(context)
            val seq = ModeOrder.issue(context)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)
                .putExtra(EXTRA_RULES_UPDATED, true)
                .putExtra(EXTRA_SEQ, seq)
            return startSafely(context, intent)
        }

        /**
         * 自动触发条件的开关 / 目标方向变化后通知服务重新评估：
         * 开启任一条件时拉起服务常驻并按当前真实硬件状态立即生效；
         * 关闭最后一个条件且无其它常驻理由时按「先 startForeground 再退」流程退出。
         */
        fun notifyAutoTriggersChanged(context: Context): Boolean {
            val mode = RotationPrefs.load(context)
            val seq = ModeOrder.issue(context)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)
                .putExtra(EXTRA_TRIGGERS_UPDATED, true)
                .putExtra(EXTRA_SEQ, seq)

            val paused = RotationPrefs.loadPaused(context)
            if (!paused && mode.isAuto && !FloatingBallPrefs.isEnabled(context) &&
                !NotificationBarPrefs.isEnabled(context) &&
                !(AppRulePrefs.isEnabled(context) && UsageAccessPermissionPage.hasPermission(context)) &&
                !triggersReady(context)
            ) {
                return stopOrFinishInService(context, intent)
            }
            return startSafely(context, intent)
        }

        /** 自动触发条件是否构成常驻理由：至少开启一个条件且具备悬浮窗权限。 */
        private fun triggersReady(context: Context): Boolean =
            AutoTriggerPrefs.isAnyEnabled(context) && Settings.canDrawOverlays(context)

        /**
         * 后台启动前台服务受限时返回 false，调用方（如磁贴）可回退到打开界面。
         *
         * 成功时给 Intent（意图对象）打上跟踪标记并记一笔 [pendingStarts]：只有这条请求进入
         * onStartCommand（服务启动命令回调）并执行过 [promote] 后才抵消计数，保证计数与
         * 系统侧前台启动义务一一对应。
         */
        private fun startSafely(context: Context, intent: Intent): Boolean {
            intent.putExtra(EXTRA_TRACKED_START, true)
            pendingStarts.incrementAndGet()
            return runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure {
                    intent.removeExtra(EXTRA_TRACKED_START)
                    pendingStarts.decrementAndGet()
                    Log.w("RotationService", "启动前台服务失败", it)
                }
                .isSuccess
        }

        /**
         * 让服务退出：绝不直接调用 context.stopService（停止服务）。
         *
         * 只要服务正在运行（可能正有通知栏 PendingIntent 延迟意图在途中）或仍有待兑现的
         * [pendingStarts]（待兑现启动计数），就一律把停止意图排进服务命令队列，由服务内部
         * 先完成 startForeground（提升前台）后再按启动编号安全退出；若服务本来就没在运行，
         * 直接发送状态变化广播刷新界面即可，避免误杀系统异步拉起中的服务。
         */
        private fun stopOrFinishInService(context: Context, intent: Intent): Boolean {
            if (running || pendingStarts.get() > 0) {
                if (startSafely(context, intent)) return true
                if (running && runCatching { context.startService(intent) }.isSuccess) return true
                return false
            }
            context.sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(context.packageName))
            return true
        }
    }
}
