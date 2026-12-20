package com.screenrotator3.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.provider.Settings
import android.util.Log
import android.widget.RemoteViews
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

    /**
     * 用户可见文案统一走这个 Context。
     *
     * 不能用 this.getString：Service 的 base context 在 attach 时就定死了，
     * 应用内切语言不会重建服务（重建等于把悬浮窗拆了重挂），this.resources 永远是旧语言。
     */
    private lateinit var uiContext: Context

    private var currentMode = RotationMode.AUTO
    private var ballEnabled = false
    private var barEnabled = false

    /** 面板等自家界面打开时临时摘掉球：球窗口浮在最上层，会吃掉面板上的点击。 */
    private var ballSuppressed = false

    /** 最近一次进入 onStartCommand（服务启动命令回调）的启动编号，供异步停服时校验。 */
    private var latestStartId = -1

    /** 当前服务生命周期内是否已成功调用过一次 startForeground（提升为前台服务）。 */
    private var hasPromoted = false

    override fun onCreate() {
        super.onCreate()
        running = true
        instance = this
        // applicationContext 未经任何包装，是干净 base；语言由 DisplayContext 重新算
        uiContext = DisplayContext.wrapLocale(applicationContext)
        overlay = OverlayController(this)
        ball = FloatingBallController(this) { mode ->
            // 领号必须在点击当下（收起动画之前）：动画结束后若已有更新选择生效，这次提交会过期被丢弃
            val seq = ModeOrder.issue(this)
            val commit: () -> Unit = { applyMode(mode, seq) }
            commit
        }
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val trackedStart = intent?.getBooleanExtra(EXTRA_TRACKED_START, false) == true
        val refreshOnly = intent?.action == ACTION_REFRESH_DISPLAY
        val requested = if (!refreshOnly && intent?.hasExtra(EXTRA_MODE) == true) {
            RotationMode.fromKey(intent.getStringExtra(EXTRA_MODE))
        } else {
            RotationPrefs.load(this)
        }
        ballEnabled = if (intent?.hasExtra(EXTRA_BALL) == true) {
            intent.getBooleanExtra(EXTRA_BALL, false)
        } else {
            FloatingBallPrefs.isEnabled(this)
        }
        barEnabled = NotificationBarPrefs.isEnabled(this)

        // 方向命令先过顺序门：带序号（快捷方式/磁贴/悬浮球/面板/主界面）的沿用点击时领的号；
        // 通知栏 PendingIntent 无法携带点击时刻，按到达服务这一刻补号。
        val seq = if (refreshOnly) {
            0L
        } else {
            intent?.getLongExtra(EXTRA_SEQ, 0L)?.takeIf { it > 0 } ?: ModeOrder.issue(this)
        }
        val accepted = refreshOnly || ModeOrder.accept(seq)

        // 第一件事永远是调用 startForeground（提升为前台服务），所有分支（包括「只刷文案」、
        // 「过期命令」和「马上退出」）都躲不开。
        // 只有由 startSafely（安全启动前台服务）打标投递的请求才抵消 pendingStarts（待兑现启动计数），
        // 避免 PendingIntent（延迟意图）或普通 startService（普通启动服务）误扣计数。
        // 标题取被接受的模式，过期命令不能把通知闪成旧方向。
        promote(if (accepted) requested else RotationPrefs.load(this))
        if (trackedStart) {
            pendingStarts.getAndUpdate { if (it > 0) it - 1 else 0 }
        }

        // 语言变化后只重建文案，绝不重跑 applyState（应用状态逻辑，那会重挂一次悬浮窗，
        // 甚至把刚释放的方向又锁回去）。必须放在下面「该不该退出」的判断之前。
        if (refreshOnly) {
            if (!shouldStayRunning()) {
                release(startId)
                return START_NOT_STICKY
            }
            refreshDisplay()
            return START_NOT_STICKY
        }

        // 晚到的旧命令：方向/开关已经由更新的请求决定，不再改动任何状态
        if (!accepted) {
            Log.d(TAG, "忽略过期方向请求 seq=$seq")
            updateNotification()
            // 若本条过期命令是唯一拉起服务的原因，没有任何状态可维持：履行完前台义务后退出
            if (currentMode.isAuto && !overlay.isAttached && !ball.isAttached && !barEnabled) {
                if (stopSelfResult(startId) && hasPromoted) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                }
            }
            return START_NOT_STICKY
        }

        // 既没锁方向、也没开悬浮球、也没要控制条 —— 没有理由常驻
        if (requested.isAuto && !ballEnabled && !barEnabled) {
            release(startId, seq)
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "悬浮窗权限未授予，停止服务")
            release(startId, seq)
            return START_NOT_STICKY
        }

        applyState(requested, startId, seq)
        // 不用 START_STICKY（粘性重启策略）：进程若被系统回收，静默拉起会按旧偏好重新锁方向，
        // 与“从最近任务划掉即释放”的语义冲突。宁可等用户手动再选一次。
        return START_NOT_STICKY
    }

    /**
     * 把服务提升为前台。
     *
     * 只在 [onStartCommand] 入口或未提升前的兜底拆除路径调用 —— 哪怕这次启动最终会立刻退出。
     */
    private fun promote(mode: RotationMode) {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(mode),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        )
        hasPromoted = true
    }

    override fun onDestroy() {
        running = false
        hasPromoted = false
        latestStartId = -1
        if (instance === this) instance = null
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
            promote(RotationMode.AUTO)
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
        applyState(mode, seq = seq)
    }

    private fun applyState(
        mode: RotationMode,
        startId: Int = latestStartId,
        seq: Long = ModeOrder.latestIssued()
    ) {
        if (mode.isAuto && !ballEnabled && !barEnabled) {
            release(startId, seq)
            return
        }

        currentMode = mode
        RotationPrefs.save(this, mode, seq)
        FloatingBallPrefs.setEnabled(this, ballEnabled)

        if (mode.isAuto) {
            overlay.detach()
            RotationRuntime.onReleased()
        } else if (overlay.apply(mode)) {
            // 只有窗口真的挂上去了，才承认“方向由我们持有”
            RotationRuntime.onApplied(mode)
        } else {
            Log.w(TAG, "方向控制窗口创建失败，停止服务")
            RotationRuntime.onReleased()
            release(startId, seq)
            return
        }

        ball.setMode(mode)
        syncBall()

        updateNotification()
        RotationTileService.requestRefresh(this)
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
    }

    /**
     * 按「用户要不要球 + 球是否被面板临时收起」同步悬浮球窗口。
     *
     * 收起时必须真的把窗口摘掉（[FloatingBallController.detach]），不能只把 View 设成 GONE：
     * 窗口还在，落在它那 54dp 上的点击就仍会被它消费——真机上正是这样把「通知栏控制条」
     * 的开关点成了罗盘。位置（贴哪边、多高）存在 controller 里，重新挂上会回到原处。
     */
    private fun syncBall() {
        if (ballEnabled && !ballSuppressed) {
            if (!ball.isAttached && !ball.attach()) {
                Log.w(TAG, "悬浮球创建失败，回退为关闭")
                ballEnabled = false
                FloatingBallPrefs.setEnabled(this, false)
            }
        } else {
            ball.detach()
        }
    }

    /** 面板打开/关闭：临时收起或放回悬浮球。 */
    private fun applyBallSuppressed(suppressed: Boolean) {
        if (ballSuppressed == suppressed) return
        ballSuppressed = suppressed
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
        RotationPrefs.save(this, RotationMode.AUTO, seq)
        // 划卡即释放：悬浮球开关也一并复位为关，避免重开应用后开关仍显示「开」却没有球
        FloatingBallPrefs.setEnabled(this, false)
        RotationRuntime.onReleased()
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
        val notification = buildNotification(currentMode)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    /** 服务此刻还该不该活着：三种常驻理由（锁方向 / 悬浮球 / 控制条）都不成立就该退出。 */
    private fun shouldStayRunning(): Boolean =
        !RotationPrefs.load(this).isAuto ||
            FloatingBallPrefs.isEnabled(this) ||
            NotificationBarPrefs.isEnabled(this)

    /**
     * 应用内切语言后重建文案：通知标题/正文、控制条按钮的无障碍描述、通知通道名称。
     * 不碰 [applyState] —— 方向锁定与悬浮窗保持原样，屏幕不该闪一下。
     */
    private fun refreshDisplay() {
        uiContext = DisplayContext.wrapLocale(applicationContext)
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

    private fun buildNotification(current: RotationMode): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = when {
            // 不再用字符串拼接：语序、标点、空格都交给翻译
            !current.isAuto -> uiContext.getString(
                R.string.notify_title_mode,
                uiContext.getString(current.labelRes)
            )

            ballEnabled -> uiContext.getString(R.string.notify_title_auto)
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
            // 不给它挂 RemoteViews，也不留任何可点的方向按钮。
            return builder
                .setContentText(uiContext.getString(R.string.notify_text_bar_off))
                .build()
        }

        // 通知栏里只放图标、不放文字：下拉栏高度有限，五个带方向锚点的图标已经足够表达
        val views = RemoteViews(packageName, R.layout.notification_controls)
        for ((viewId, mode) in SLOT_IDS) {
            views.setInt(
                viewId,
                "setBackgroundResource",
                if (mode == current) R.drawable.bg_notif_slot_active else R.drawable.bg_notif_slot
            )
            views.setOnClickPendingIntent(viewId, modePendingIntent(mode))
            // RemoteViews 布局里的 android:contentDescription 由宿主进程按「系统语言」解析，
            // 应用内切语言管不到它；只有代码写进去的文本才跟随应用内语言。
            views.setContentDescription(viewId, uiContext.getString(mode.labelRes))
        }

        return builder
            .setContentText(uiContext.getString(current.labelRes))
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

        /** 应用内切语言后由界面投递：只刷新通知与通道文案，不重挂悬浮窗。 */
        private const val ACTION_REFRESH_DISPLAY = "com.screenrotator3.app.action.REFRESH_DISPLAY"

        /** 方向请求的顺序号：调用方在用户点击那一刻领取，随 Intent 带进服务做新旧判定。 */
        const val EXTRA_SEQ = "extra_seq"

        private const val EXTRA_MODE = "extra_mode"
        private const val EXTRA_BALL = "extra_ball"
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
         * 设置面板打开时临时收起悬浮球，关闭时放回。
         *
         * 球是独立窗口、浮在一切之上：它那 54dp 正好压住面板里的开关时，点击会被球吃掉
         * （真机实测：点「通知栏控制条」开关弹出来的是罗盘，开关永远点不到）。
         * 服务没在跑时没有任何球可收，直接忽略。
         */
        fun setBallSuppressed(suppressed: Boolean) {
            instance?.applyBallSuppressed(suppressed)
        }

        /**
         * 语言变化后同步常驻通知与通道文案。
         *
         * 服务没在跑时绝不为刷文案把它拉起来 —— 只更新「已经存在」的通道，也不新建通道，
         * 免得从没开过控制条的用户在系统设置里凭空多出一条。
         */
        fun onDisplayChanged(context: Context) {
            if (running) {
                runCatching {
                    // 已经在前台的服务再投递一次即可。不用 startForegroundService：
                    // 对没在跑的服务用它会强制 5 秒内 startForeground，这里不需要冒那个险。
                    context.startService(
                        Intent(context, RotationService::class.java)
                            .setAction(ACTION_REFRESH_DISPLAY)
                    )
                }
                return
            }
            refreshChannelTextIfExists(context)
        }

        private fun refreshChannelTextIfExists(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return
            val ui = DisplayContext.wrapLocale(context.applicationContext)
            channel.name = ui.getString(R.string.notify_channel_name)
            channel.description = ui.getString(R.string.notify_channel_desc)
            manager.createNotificationChannel(channel)
        }

        /** 切换到指定方向；[RotationMode.AUTO] 表示释放锁定。返回是否成功交给服务处理。 */
        fun setMode(context: Context, mode: RotationMode): Boolean =
            setMode(context, mode, ModeOrder.issue(context))

        /** 用指定序号提交：延迟补做（等授权/等动画）沿用点击当下领的号，避免覆盖更新的选择。 */
        fun setMode(context: Context, mode: RotationMode, seq: Long): Boolean {
            // 先落盘（带序号保护，旧请求不会覆盖新选择）：界面/磁贴立刻读到的就是新状态，避免与进程退出竞态
            RotationPrefs.save(context, mode, seq)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)
                .putExtra(EXTRA_SEQ, seq)

            if (mode.isAuto && !FloatingBallPrefs.isEnabled(context) &&
                !NotificationBarPrefs.isEnabled(context)
            ) {
                return stopOrFinishInService(context, intent)
            }
            return startSafely(context, intent)
        }

        /**
         * 打开/关闭通知栏控制条。
         *
         * 打开就是让服务活起来 —— 前台服务一挂，通知（含那排五个按钮）立刻可见；
         * 关闭时若还有别的理由常驻（方向锁定、悬浮球），服务不退出，只是把通知降级成纯文本。
         */
        fun setNotificationBarEnabled(context: Context, enabled: Boolean): Boolean {
            NotificationBarPrefs.setEnabled(context, enabled)
            val mode = RotationPrefs.load(context)
            val seq = ModeOrder.issue(context)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)
                .putExtra(EXTRA_SEQ, seq)

            if (!enabled && mode.isAuto && !FloatingBallPrefs.isEnabled(context)) {
                return stopOrFinishInService(context, intent)
            }
            return startSafely(context, intent)
        }

        /** 打开/关闭悬浮球；关闭后若没有锁定方向与控制条，服务随之退出。 */
        fun setBallEnabled(context: Context, enabled: Boolean): Boolean {
            FloatingBallPrefs.setEnabled(context, enabled)
            val mode = RotationPrefs.load(context)
            val seq = ModeOrder.issue(context)
            val intent = Intent(context, RotationService::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode.key)
                .putExtra(EXTRA_BALL, enabled)
                .putExtra(EXTRA_SEQ, seq)

            if (!enabled && mode.isAuto && !NotificationBarPrefs.isEnabled(context)) {
                return stopOrFinishInService(context, intent)
            }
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
