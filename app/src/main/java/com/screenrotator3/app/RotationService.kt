package com.screenrotator3.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.provider.Settings
import android.util.Log
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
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

    /** 用户在某个规则应用内手动改过方向后记录该包名，停留期间不抢回控制权。 */
    private var manualOverridePackage: String? = null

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
        appMonitor = ForegroundAppMonitor(this) { pkg -> onForegroundAppChanged(pkg) }
        // 恢复可能因进程重建残留的规则接管上下文，确保退出规则应用后仍能回到原来的方向
        activeRulePackage = AppRulePrefs.loadActiveRulePackage(this)
        baselineMode = AppRulePrefs.loadBaselineMode(this)
        // 暂停标记跨进程死亡保留：服务重建后先按落盘状态还原，等命令到达再按新状态流转
        paused = RotationPrefs.loadPaused(this)
        currentMode = RotationPrefs.load(this)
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
        val requested = if (intent?.hasExtra(EXTRA_MODE) == true) {
            RotationMode.fromKey(intent.getStringExtra(EXTRA_MODE))
        } else {
            RotationPrefs.load(this)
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
        val wasAppRulesEnabled = appRulesEnabled
        appRulesEnabled = appRulesWanted

        // 暂停/恢复命令：通知栏暂停键用 TOGGLE（到达这一刻再翻转，避免通知还旧着时传错目标），
        // 主界面/API 明确指定目标状态。任何正常的「选定方向」命令都等同退出暂停并应用该方向。
        val isPauseToggle = intent?.getBooleanExtra(EXTRA_PAUSE_TOGGLE, false) == true
        val isPauseCommand = isPauseToggle || intent?.hasExtra(EXTRA_PAUSED) == true
        val isManualModeCommand = intent?.hasExtra(EXTRA_MODE) == true &&
            !isAppRulesToggle && !isRulesUpdated &&
            !intent.hasExtra(EXTRA_BALL) &&
            intent.getBooleanExtra(EXTRA_BAR_TOGGLE, false) != true &&
            !isPauseCommand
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
            // 暂停本身算常驻理由，暂停期间绝不能这样退出。
            if (currentMode.isAuto && !overlay.isAttached && !ball.isAttached && !barEnabled &&
                !appRulesEnabled && !paused
            ) {
                if (stopSelfResult(startId) && hasPromoted) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                }
            }
            return START_NOT_STICKY
        }

        paused = desiredPaused

        // 关闭「按应用自动旋转」时，若当前正处于规则接管状态，先恢复进入规则应用前的原始方向
        var targetMode = requested
        var fromRule = false
        if (isPauseCommand) {
            // 暂停保留当前方向与接管上下文；恢复时按当前前台应用与最新规则配置重新计算目标：
            // 命中规则 → 规则方向；否则回到暂停前的全局基线（不能退化成 AUTO，也不能丢掉 baseline）
            targetMode = if (paused) currentMode else resolveResumeMode()
            fromRule = true
        } else if ((isAppRulesToggle || (wasAppRulesEnabled && !appRulesEnabled)) &&
            !appRulesEnabled && activeRulePackage != null
        ) {
            targetMode = baselineMode
            clearRuleTakeover()
            fromRule = true
        } else if (isRulesUpdated) {
            // 规则列表发生了增删改：如果当前正被某个应用接管，立刻按新规则同步或恢复原方向
            val activePkg = activeRulePackage
            if (activePkg != null) {
                val updatedRule = AppRulePrefs.getRule(this, activePkg)
                if (updatedRule != null) {
                    targetMode = updatedRule
                } else {
                    targetMode = baselineMode
                    clearRuleTakeover()
                }
                fromRule = true
            }
        }

        // 既没锁方向、也没开悬浮球、也没要控制条、也没启用按应用自动旋转 —— 没有理由常驻。
        // 暂停自身就是一个常驻理由（供恢复使用），绝不能在这里 release。
        if (!paused && targetMode.isAuto && !ballEnabled && !barEnabled && !appRulesEnabled) {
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

        // 若是用户主动通过主界面/磁贴/快捷方式/通知栏改方向（非规则开关/规则变更/悬浮球或控制条开关指令），记录为新基线
        val isFromMainScreen = intent?.getBooleanExtra(EXTRA_FROM_MAIN, false) == true
        applyState(
            targetMode,
            startId,
            seq,
            fromRule = fromRule || !isManualModeCommand,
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

    /** 被移除的任务是否只是快捷方式/磁贴的中转界面，而非应用主任务。 */
    private fun isTransientTask(rootIntent: Intent?): Boolean {
        val className = rootIntent?.component?.className ?: return false
        return className == ShortcutActionActivity::class.java.name ||
            className == TileMenuActivity::class.java.name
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

    /** 监听到前台应用切换：匹配用户预设的规则，或退出规则应用后恢复进入前的原始方向。 */
    private fun onForegroundAppChanged(pkg: String) {
        lastForegroundPackage = pkg
        if (!appRulesEnabled) return
        if (!Settings.canDrawOverlays(this)) return

        // 已经离开此前手动覆盖过方向的应用，清除临时覆盖标记
        if (manualOverridePackage != null && pkg != manualOverridePackage) {
            manualOverridePackage = null
        }
        // 暂停期间只记录前台变化，不改接管上下文、不触发任何旋屏；
        // 实际结果等恢复时由 resolveResumeMode 按当前前台与最新规则一次性算出
        if (paused) return
        // 仍停留在用户手动覆盖过方向的应用内，不强行抢回控制权
        if (pkg == manualOverridePackage) return

        val rule = AppRulePrefs.getRule(this, pkg)
        if (rule != null) {
            // 仅在首次进入规则应用组时保存进入前的原始方向；
            // 从规则应用 A 直接切到规则应用 B 时保留进入 A 之前的基线。
            if (activeRulePackage == null) {
                baselineMode = currentMode
            }
            activeRulePackage = pkg
            AppRulePrefs.saveTakeoverState(this, activeRulePackage, baselineMode)
            if (currentMode != rule) {
                val seq = ModeOrder.issue(this)
                if (ModeOrder.accept(seq)) {
                    applyState(rule, seq = seq, fromRule = true)
                }
            }
        } else if (activeRulePackage != null) {
            val restore = baselineMode
            clearRuleTakeover()
            if (currentMode != restore) {
                val seq = ModeOrder.issue(this)
                if (ModeOrder.accept(seq)) {
                    applyState(restore, seq = seq, fromRule = true)
                }
            }
        }
    }

    /**
     * 从暂停恢复时决定目标方向。
     *
     * 规则与规则监听在暂停期间没有被清掉，但前台应用可能已经换过：以当前真实前台为准
     * - 命中规则 → 回到该规则方向，首次进入规则组仍保留/建立全局基线；
     * - 未命中规则但此前在规则接管中 → 回到进入规则应用前的基线并清掉接管上下文；
     * - 否则 → 回到暂停前的全局方向（不会因暂停变成 AUTO）。
     */
    private fun resolveResumeMode(): RotationMode {
        val foreground = if (appRulesEnabled) {
            // 优先现查一次，避免暂停期间进程被杀、内存里没有最近前台记录
            appMonitor.readCurrentPackage() ?: lastForegroundPackage
        } else {
            lastForegroundPackage
        }
        val rule = if (appRulesEnabled && foreground != null && foreground != manualOverridePackage) {
            AppRulePrefs.getRule(this, foreground)
        } else {
            null
        }
        if (rule != null && foreground != null) {
            if (activeRulePackage == null) {
                baselineMode = currentMode
            }
            activeRulePackage = foreground
            AppRulePrefs.saveTakeoverState(this, activeRulePackage, baselineMode)
            return rule
        }
        if (activeRulePackage != null) {
            val restore = baselineMode
            clearRuleTakeover()
            return restore
        }
        return currentMode
    }

    private fun clearRuleTakeover() {
        activeRulePackage = null
        baselineMode = RotationMode.AUTO
        manualOverridePackage = null
        AppRulePrefs.clearTakeoverState(this)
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
            // 用户手动切换了方向：更新全局基线意图。
            // 若是从悬浮球/通知栏/磁贴等在规则应用内部手动切换，暂停该应用本次停留期间的规则接管；
            // 若是从本应用主界面主动调整全局方向，则清空接管上下文，下次进入规则应用时仍正常生效。
            baselineMode = mode
            val activePkg = activeRulePackage
            if (activePkg != null) {
                manualOverridePackage = if (suppressCurrentRule) activePkg else null
                activeRulePackage = null
                AppRulePrefs.clearTakeoverState(this)
            } else if (!suppressCurrentRule) {
                manualOverridePackage = null
            }
        }

        if (paused) {
            // 全局暂停：保留 mode 与接管上下文（供恢复时计算），撤掉方向请求并挂 UNSPECIFIED 保活窗。
            // 暂停期间前台应用监听/悬浮球/控制条仍要正常维护，只是不再把屏幕转走；
            // 暂停本身是常驻理由，所以这里绝不走 release()。
            currentMode = mode
            RotationPrefs.save(this, mode, seq, paused = true)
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
            sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
            return
        }

        if (mode.isAuto && !ballEnabled && !barEnabled && !appRulesEnabled) {
            release(startId, seq)
            return
        }

        currentMode = mode
        RotationPrefs.save(this, mode, seq, paused = false)
        FloatingBallPrefs.setEnabled(this, ballEnabled)

        if (mode.isAuto) {
            // 开启「按应用自动旋转」时保留一个不提交方向请求的常驻窗口（UNSPECIFIED）：
            // 厂商省电策略（实测 Redmi / HyperOS 的 Greezer）会在其它应用进入前台后冻结本应用进程，
            // 即便有前台服务与常驻通知也不例外；进程被冻结后前台应用监听就停了，规则永远无法触发。
            // 持有这个 1×1 透明窗口可避免被冻结，方向仍交还系统决定，效果与移除窗口一致。
            if (appRulesEnabled) {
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
        appMonitor.stop()
        // 划卡/彻底释放要清掉暂停状态：保持既有「划卡 = 跟随系统并退出」的语义
        paused = false
        lastForegroundPackage = null
        RotationPrefs.save(this, RotationMode.AUTO, seq, paused = false)
        // 划卡即释放：悬浮球开关也一并复位为关，避免重开应用后开关仍显示「开」却没有球
        FloatingBallPrefs.setEnabled(this, false)
        RotationRuntime.onReleased()
        ball.setPaused(false)
        overlay.detach()
        ball.detach()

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

        /** 方向请求的顺序号：调用方在用户点击那一刻领取，随 Intent 带进服务做新旧判定。 */
        const val EXTRA_SEQ = "extra_seq"

        private const val EXTRA_MODE = "extra_mode"
        private const val EXTRA_BALL = "extra_ball"

        /** 暂停目标状态（true 暂停 / false 恢复）；通知栏用 TOGGLE 让服务到达时再翻转。 */
        private const val EXTRA_PAUSED = "extra_paused"
        private const val EXTRA_PAUSE_TOGGLE = "extra_pause_toggle"

        /** 由通知栏控制条上的按钮发起：RemoteViews 没有本应用的 View，收到后由服务补一次轻振动。 */
        private const val EXTRA_FROM_BAR = "extra_from_bar"

        /** 从设置面板开启悬浮球时带上：面板内「通知栏控制条」行的屏幕 y 坐标。 */
        private const val EXTRA_BALL_ANCHOR = "extra_ball_anchor"
        private const val EXTRA_FROM_MAIN = "extra_from_main"
        private const val EXTRA_BAR_TOGGLE = "extra_bar_toggle"
        private const val EXTRA_APP_RULES_TOGGLE = "extra_app_rules_toggle"
        private const val EXTRA_RULES_UPDATED = "extra_rules_updated"
        private const val EXTRA_TRACKED_START = "extra_tracked_start"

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
                !(AppRulePrefs.isEnabled(context) && UsageAccessPermissionPage.hasPermission(context))
            ) {
                return stopOrFinishInService(context, intent)
            }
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
                !(AppRulePrefs.isEnabled(context) && UsageAccessPermissionPage.hasPermission(context))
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
                !(AppRulePrefs.isEnabled(context) && UsageAccessPermissionPage.hasPermission(context))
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
                !NotificationBarPrefs.isEnabled(context)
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
                    !NotificationBarPrefs.isEnabled(context) && !rulesActive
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
