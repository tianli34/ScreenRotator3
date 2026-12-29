package com.screenrotator3.app

import android.Manifest
import android.animation.ObjectAnimator
import android.app.Activity
import android.app.NotificationManager
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.ActivityMainBinding
import com.screenrotator3.app.widget.RotationWidgetReceiver
import com.screenrotator3.app.widget.RotationWidgetUpdater

/**
 * 主界面：五个方向按钮 + 一个菜单。
 *
 * 方向按钮是这一屏唯一的操作，其余所有功能（权限、通知栏控制条、悬浮球、磁贴、
 * 主题、说明）都收在设置面板里（见 [SettingsSheet]）：竖屏点右上角菜单，或从底部区域上滑呼出；
 * 横屏没有菜单按钮，上滑是进入设置面板的唯一入口。
 *
 * 横屏（`layout-land`）刻意只有五张卡片：标题、状态胶囊、菜单都不出现，
 * 所以下面所有对 header 子视图的引用都按可空处理——横屏时它们为 null。
 */
class MainActivity : Activity(), SettingsSheet.Host {

    private lateinit var binding: ActivityMainBinding
    private val cards = LinkedHashMap<RotationMode, ModeCardView>()
    private var sheet: SettingsSheet? = null
    private var swipeUpGuide: SwipeUpGuideOverlay? = null

    /**
     * 本次冷启动是否还有待展示的上滑引导：只在非重建的启动（`savedInstanceState == null`）置位，
     * 展示前若被切后台或遇到其他弹窗先暂缓；一旦真正展示或用户已主动打开过设置面板就清零。
     */
    private var pendingSwipeUpGuide = false

    private val showSwipeUpGuideRunnable = Runnable { tryShowSwipeUpGuide() }

    private var privacyDialog: PrivacyDialog? = null
    private var aboutDialog: AboutDialog? = null
    private var tileHelpDialog: TileHelpDialog? = null
    private var widgetHelpDialog: WidgetHelpDialog? = null
    private var lastState: ChipState? = null
    private var dotPulse: ObjectAnimator? = null

    /** 横屏缺权限提示浮窗；竖屏时用方向卡片下方的内联权限提示卡，不创建它。 */
    private var permissionNotice: PermissionNoticeDialog? = null

    /** 上一次看到的模式，用来识别「方向刚被改了」，见 [trackTransition]。 */
    private var lastSeenMode: RotationMode? = null

    /** 从应用图标快捷方式选择方向、但尚未授予悬浮窗权限时，等授权返回后补执行。 */
    private var pendingLaunchMode: RotationMode? = null

    /** 待补做的方向选择对应的请求序号：等待授权期间若有更新选择，旧补做会因过期被丢弃。 */
    private var pendingLaunchSeq = 0L

    /** 宽限窗口的截止时刻（uptimeMillis）；窗口内还没落地就显示「正在切换」。 */
    private var transitionUntil = 0L

    private val transitionTimeout = Runnable { refresh(animate = true) }

    /**
     * 顶部状态芯片表达的事实：跟随系统 / 正在切换 / 真的锁住了 / 选了但没生效 / 已暂停。
     *
     * [APPLYING] 与 [PENDING] 的区别只在一件事上是「还没到」还是「不会到」：
     * 提交方向后约 200ms 内屏幕必然还在转，此时说「未生效」是在给用户下错的结论。
     * [PAUSED] 是独立状态，不覆盖用户之前选的方向，只是全局冻结。
     */
    private enum class ChipState { AUTO, APPLYING, LOCKED, PENDING, PAUSED }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = refresh(animate = true)
    }

    /**
     * 启动过渡结束后复查「资源方向」是否跟上「窗口实际方向」。
     *
     * 触发场景（HyperOS 3.0.5 偶发一次）：撤销通知权限杀进程后立即 am start，系统在启动过渡里
     * 对 Activity 应用 fixed rotation（applyFixedRotationTransform ROTATION_90），
     * Activity 以横屏配置 inflate 出 layout-land；过渡结束显示已回到 ROTATION_0（竖屏），
     * 系统却没把 Activity 重新拉起，资源仍停在 land，于是竖屏上只剩五张横屏卡片。
     * 这里只在「资源方向与窗口实际方向不一致」时 recreate 一次，把 inflater 和资源一起换新；
     * 用冷却时间防止系统持续给错配置时来回重建。
     */
    private val orientationAudit = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            if (isResourceOrientationStale()) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastOrientationRepairAt >= ORIENTATION_REPAIR_COOLDOWN_MS) {
                    lastOrientationRepairAt = now
                    val bounds = windowManager.currentWindowMetrics.bounds
                    Log.w(
                        TAG,
                        "资源方向滞后：config.orientation=${resources.configuration.orientation}, " +
                            "window=${bounds.width()}x${bounds.height()}，重建 Activity"
                    )
                    recreate()
                    return
                }
            }
            orientationAuditIndex++
            if (orientationAuditIndex < ORIENTATION_AUDIT_INTERVALS_MS.size) {
                binding.root.postDelayed(
                    this,
                    ORIENTATION_AUDIT_INTERVALS_MS[orientationAuditIndex]
                )
            }
        }
    }

    private var orientationAuditIndex = 0

    /** 只关心默认屏旋转变化：fixed rotation 取消、真实显示回到竖屏时会回调，立刻触发复查。 */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) scheduleOrientationAudit()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 添加磁贴结果提示的当前实例；到点主动收起，避免残留到系统默认的 SHORT 时长。 */
    private var tileToast: Toast? = null

    private val cancelTileToast = Runnable {
        tileToast?.cancel()
        tileToast = null
    }

    /**
     * 授权提示复用的单例。系统会按应用排队 Toast，每次点击都 new 一条会导致连点后在停止点击时
     * 仍排队弹出多条；复用同一个实例只会原地刷新这一条，不会积压排队。
     */
    private var permissionToast: Toast? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 15+（targetSdk 35+）由系统强制无边框，内容通过 applyInsets() 让位；
        // Android 12–14 的系统栏透明由主题里的透明栏色 + windowBackground 承担（见 themes.xml）。
        // 不要再调 WindowCompat.enableEdgeToEdge：androidx.core 1.17.0 的实现内部会直接调用
        // Window.setStatusBarColor / setNavigationBarColor / setDecorFitsSystemWindows，
        // 这些 API 在 Android 15 已弃用，Google Play 会判为「使用已弃用的 API 或参数实现无边框设计」。
        // 这里只关闭三键导航栏的对比度纱罩（setNavigationBarContrastEnforced 未被弃用）。
        window.isNavigationBarContrastEnforced = false

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        bindCards()
        bindHeader()

        // 首启隐私门禁按渠道启用（华为、应用宝等国内商店硬性要求；Google Play 不要求首启弹窗）。
        // 启用门禁的渠道里，同意之前不申请任何权限、不拉起服务；这套启动逻辑统一放进 onConsentReady。
        if (isPrivacyGatePending()) {
            showPrivacyGate(savedInstanceState)
        } else {
            onConsentReady(savedInstanceState)
        }
    }

    /**
     * 当前渠道是否还需要走首启隐私征询：由 flavor 资源 `privacy_gate_enabled` 决定。
     * play = false（仅保留「关于 → 隐私政策」应用内入口）；huawei / yingyongbao = true。
     */
    private fun isPrivacyGatePending(): Boolean =
        resources.getBoolean(R.bool.privacy_gate_enabled) && !PrivacyConsent.isAccepted(this)

    /**
     * 展示首次隐私征询弹窗。未同意期间它必须始终存在，不能被返回键、点外部或
     * 任何系统路径绕过去直接看到主页（应用宝审核驳回项）。
     */
    private fun showPrivacyGate(savedInstanceState: Bundle?) {
        privacyDialog = PrivacyDialog(this).also {
            it.show(review = false, onAgree = { onConsentReady(savedInstanceState) })
        }
    }

    /**
     * 未同意隐私政策前按返回键：按「不同意并退出」处理，绝不交给默认实现去 finish 后露出主页
     * （或让底层 Activity 继续运行）。同意之后恢复正常返回行为。
     *
     * Android 15+ 默认启用预测性返回会绕过 onBackPressed，因此清单里显式声明
     * `android:enableOnBackInvokedCallback="false"`；此外弹窗自身也拦截返回键作为第二道保险。
     */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isPrivacyGatePending()) {
            PrivacyDialog.exitApp(this)
            return
        }
        if (swipeUpGuide != null) {
            dismissSwipeUpGuide()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    /** 隐私政策被接受（或此前已接受）之后，才执行的启动逻辑。 */
    private fun onConsentReady(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            playEntrance()
            // Play 渠道：记录打开次数（第 5 次起再前台累计使用满 5 分钟才自动尝试一次应用内评价；
            // 其它渠道为空实现）。只在非重建的启动计数，避免旋转 / recreate 抬高次数。
            InAppReviewPrompt.onMainScreenShown(this)
        }

        intent?.let { handleModeLaunch(it, post = true) }
        // 同意隐私政策后可能不会再走一轮 onResume，这里主动刷一次，让缺权限提示立刻出现
        refresh(animate = false)
        // 底部上滑引导：前两次「新进入」主界面触发（普通旋转/重建不算新一次进入，但冷启动后引导还没出来
        // 就被系统过渡重建的场景会把 pending 标记随 savedInstanceState 接续过来，不把这次进入漏掉）
        val carryPending = savedInstanceState?.getBoolean(KEY_PENDING_SWIPE_GUIDE) == true
        if ((savedInstanceState == null || carryPending) && SwipeUpGuidePrefs.shouldShow(this)) {
            pendingSwipeUpGuide = true
            scheduleSwipeUpGuide()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_PENDING_SWIPE_GUIDE, pendingSwipeUpGuide)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!isPrivacyGatePending()) handleModeLaunch(intent)
    }

    /** 处理快捷设置磁贴的兜底选择，以及应用图标长按菜单的五个方向入口。 */
    private fun handleModeLaunch(launchIntent: Intent, post: Boolean = false) {
        val key = when {
            launchIntent.action == ShortcutActionActivity.ACTION_SHORTCUT_MODE ->
                launchIntent.getStringExtra(ShortcutActionActivity.EXTRA_SHORTCUT_MODE)
            else -> launchIntent.getStringExtra(RotationTileService.EXTRA_PENDING_MODE)
        } ?: return
        val mode = RotationMode.fromKey(key)
        // 转交方带了点击当下的序号就沿用（快捷方式经隐私/授权等待后仍按当时顺序）；
        // 没带（磁贴兜底等旧路径）在这里补号
        val seq = launchIntent.getLongExtra(RotationService.EXTRA_SEQ, 0L)
            .takeIf { it > 0 } ?: ModeOrder.issue(this)
        if (!mode.isAuto && !hasOverlayPermission()) {
            // 不启动锁定服务（否则服务会因缺权限退出并把模式重置为自动）；主界面会显示缺权限提示，
            // 授权返回后由 onResume 补做用户刚才的选择。
            pendingLaunchMode = mode
            pendingLaunchSeq = seq
            return
        }
        if (post) {
            binding.root.post { applyModeSelection(mode, seq) }
        } else {
            applyModeSelection(mode, seq)
        }
    }

    private fun applyModeSelection(mode: RotationMode, seq: Long) {
        pendingLaunchMode = null
        pendingLaunchSeq = 0L
        // 等授权/隐私同意期间已有更新的方向选择生效：这条过期补做直接丢弃，绝不覆盖新方向
        if (ModeOrder.isStale(seq)) return
        RotationService.setMode(this, mode, seq)
        syncRequestedOrientation()
        beginTransition()
        refresh(animate = true)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 必须等 decorView 挂上 ViewRootImpl 后再取控制器：
        // API 31–34 的 WindowCompat 在 attach 前拿到的 WindowInsetsController 为 null，直接设会 NPE。
        updateSystemBarAppearance()
    }

    override fun onPostResume() {
        super.onPostResume()
        // 窗口已 attach 时补设一次系统栏图标明暗（冷启动的 onPostResume 早于 attach，
        // 此时控制器尚不可用，交给 onAttachedToWindow）。
        if (window.decorView.isAttachedToWindow) updateSystemBarAppearance()
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            stateReceiver,
            IntentFilter(RotationService.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, mainHandler)
        // 未同意隐私政策前不恢复上次方向、不拉起服务（华为/应用宝审核要求）
        if (!isPrivacyGatePending()) ensureApplied()
        refresh(animate = false)
    }

    override fun onResume() {
        super.onResume()
        // 冷启动时 onResume 往往早于启动过渡结束；先立即查一次，再按间隔复查
        // （DisplayListener / 窗口获焦也会重新触发），覆盖过渡结束那一刻资源没刷新的情况。
        scheduleOrientationAudit()
        // 未同意前不刷新主页状态；若弹窗因任何意外不在了（而不只是被销毁重建），立刻补回来，
        // 保证同意之前主页永远不会成为可操作的前台内容（仅启用首启门禁的渠道；Play 渠道直接放行）。
        if (isPrivacyGatePending()) {
            if (privacyDialog?.binding == null && !isFinishing && !isDestroyed) {
                showPrivacyGate(null)
            }
            return
        }
        if (hasOverlayPermission()) {
            pendingLaunchMode?.let { applyModeSelection(it, pendingLaunchSeq) }
        }
        syncRequestedOrientation()
        refresh(animate = false)
        // 用户从系统设置授予悬浮窗权限后返回应用时，刷新桌面小部件，
        // 让它从「点按授权」切换为正常布局（小部件权限状态在每次会话开始时读取）。
        RotationWidgetUpdater.requestUpdate(this)
        // 冷启动后立刻被切后台导致引导还没展示时，回到前台且仍属于本次进入则补排一次
        if (pendingSwipeUpGuide) scheduleSwipeUpGuide()
        // Play 渠道：前台使用计时（满 5 分钟后且界面空闲时请求应用内评价；其它渠道为空实现）
        InAppReviewPrompt.onScreenVisible(this) {
            sheet == null && privacyDialog == null && aboutDialog == null &&
                tileHelpDialog == null && widgetHelpDialog == null &&
                permissionNotice == null && hasWindowFocus()
        }
    }

    override fun onPause() {
        InAppReviewPrompt.onScreenHidden(this)
        binding.root.removeCallbacks(orientationAudit)
        mainHandler.removeCallbacks(showSwipeUpGuideRunnable)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 过渡动画结束、窗口拿到焦点后再排一轮复查（慢动画或长过渡也能覆盖到）
        if (hasFocus) scheduleOrientationAudit()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(showSwipeUpGuideRunnable)
        swipeUpGuide?.dismissImmediately()
        swipeUpGuide = null
        mainHandler.removeCallbacks(cancelTileToast)
        tileToast?.cancel()
        tileToast = null
        permissionToast?.cancel()
        permissionToast = null
        // 宽限窗口的定时刷新挂在根视图上，界面一走就必须摘掉，否则会拿死掉的 binding 再刷一次
        runCatching { binding.root.removeCallbacks(transitionTimeout) }
        runCatching { binding.root.removeCallbacks(orientationAudit) }
        // Dialog 挂在 Activity 上，不主动收会漏窗
        sheet?.dismiss()
        sheet = null
        privacyDialog?.dismiss()
        privacyDialog = null
        aboutDialog?.dismiss()
        aboutDialog = null
        permissionNotice?.dismiss()
        permissionNotice = null
        tileHelpDialog?.dismiss()
        tileHelpDialog = null
        widgetHelpDialog?.dismiss()
        widgetHelpDialog = null
        super.onDestroy()
    }

    /**
     * 让界面自己请求的方向与锁定状态保持一致。
     *
     * 界面 Activity 的方向声明本身就是系统方向仲裁里的一个请求方：只要它和 1×1 悬浮窗
     * 请求的方向不一致，两者就会互顶。真机实测（Redmi / HyperOS）表现是「屏幕转一下又弹
     * 回来」——悬浮窗的请求先被采纳，随后界面按自己的方向把显示拉回去；界面每次旋转都会
     * 重建、再参与一次仲裁，于是来回震荡，状态栏最终停在「未生效」。
     *
     * 所以界面不能旁观：锁了什么方向，界面就请求什么方向；没有锁定时（AUTO）交还系统。
     * 这样两个请求方同向，系统不需要在它们之间做取舍，方向才稳定。
     */
    private fun syncRequestedOrientation() {
        val paused = RotationPrefs.loadPaused(this)
        val mode = RotationPrefs.load(this)
        // 暂停时必须先请求 UNSPECIFIED：否则界面自己会继续把屏幕钉在旧方向，与「交还系统」冲突
        val target = if (paused) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            mode.screenOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (requestedOrientation != target) requestedOrientation = target
    }

    // ---------------------------------------------------------------- 启动方向自校验

    private fun scheduleOrientationAudit() {
        if (isFinishing || isDestroyed) return
        orientationAuditIndex = 0
        binding.root.removeCallbacks(orientationAudit)
        binding.root.postDelayed(orientationAudit, ORIENTATION_AUDIT_INTERVALS_MS[0])
    }

    /**
     * 资源当前是否仍按错误的横竖方向解析。
     *
     * 以窗口实际宽高为依据（分屏 / 小窗下布局方向跟随窗口，而不是整块屏幕的旋转），
     * 窗口恰好为正方形时才退回默认屏的显示旋转。
     */
    private fun isResourceOrientationStale(): Boolean {
        val resource = resources.configuration.orientation
        if (resource == Configuration.ORIENTATION_UNDEFINED) return false
        val expected = if (windowOrientationIsLandscape()) {
            Configuration.ORIENTATION_LANDSCAPE
        } else {
            Configuration.ORIENTATION_PORTRAIT
        }
        return resource != expected
    }

    private fun windowOrientationIsLandscape(): Boolean {
        val bounds = windowManager.currentWindowMetrics.bounds
        if (bounds.width() != bounds.height()) return bounds.width() > bounds.height()
        val rotation = getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        return rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
    }

    override fun onStop() {
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        binding.root.removeCallbacks(orientationAudit)
        runCatching { unregisterReceiver(stateReceiver) }
        super.onStop()
    }

    // ---------------------------------------------------------------- 顶部

    private fun applyInsets() {
        binding.root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    /** 随应用主题（而非系统主题）同步状态栏 / 导航栏图标明暗，用兼容控制器避免依赖已弃用的主题参数。 */
    private fun updateSystemBarAppearance() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
    }

    private fun bindHeader() {
        // 横屏只有卡片，标题行整个不存在：这里以及 refresh / pick 里一并对 null 免疫
        binding.btnMenu?.setOnClickListener { openSheet() }
        // 底部区域上滑呼出设置面板（竖屏与右上角菜单并存，横屏是唯一入口）
        binding.root.onSwipeUpFromBottom = { openSheet() }
        // 状态胶囊在暂停时变成「点按恢复」入口；非暂停时在 refresh 里关闭 clickable，不拦截触摸
        binding.chipMode?.setOnClickListener { view ->
            if (!RotationPrefs.loadPaused(this)) return@setOnClickListener
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            resumeFromPause()
        }
        // 只有「去授权」按钮会跳系统授权页；状态胶囊与方向卡片都只提示、不跳转。
        // 方向卡片下方的权限提示卡（仅竖屏布局有）：「去授权」直接跳系统授权页
        binding.btnGrant?.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            openOverlaySettings()
        }
    }

    /** 点状态胶囊从暂停恢复：按当前前台规则/暂停前基线重新生效。 */
    private fun resumeFromPause() {
        RotationService.setPaused(this, false, ModeOrder.issue(this))
        syncRequestedOrientation()
        beginTransition()
        refresh(animate = true)
    }

    private fun openSheet() {
        // 面板已打开说明用户已找到设置入口：本次引导直接收尾（上滑触发时也在此收起引导）
        pendingSwipeUpGuide = false
        mainHandler.removeCallbacks(showSwipeUpGuideRunnable)
        dismissSwipeUpGuide()
        (binding.btnMenu ?: binding.root).performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (sheet == null) sheet = SettingsSheet(this, this)
        sheet?.show()
    }

    // ---------------------------------------------------------------- 底部上滑引导

    private fun scheduleSwipeUpGuide() {
        mainHandler.removeCallbacks(showSwipeUpGuideRunnable)
        mainHandler.postDelayed(showSwipeUpGuideRunnable, GUIDE_SHOW_DELAY_MS)
    }

    private fun tryShowSwipeUpGuide() {
        if (!pendingSwipeUpGuide || isFinishing || isDestroyed || isPrivacyGatePending()) return
        if (!SwipeUpGuidePrefs.shouldShow(this)) {
            pendingSwipeUpGuide = false
            return
        }
        // 设置面板、隐私弹窗或横屏强制权限浮窗正开着，或窗口尚未拿到焦点：稍后重试，不抢镜
        if (sheet?.isShowing == true || privacyDialog?.binding != null ||
            permissionNotice?.isShowing == true || !hasWindowFocus()
        ) {
            mainHandler.postDelayed(showSwipeUpGuideRunnable, GUIDE_BUSY_RETRY_MS)
            return
        }
        val host = binding.root.parent as? ViewGroup ?: return
        pendingSwipeUpGuide = false
        // 真正挂到屏幕上才计一次展示，保证「前两次进入主界面」看到的是完整引导
        attachSwipeUpGuide(host, markShown = true)
    }

    /**
     * 把引导浮层挂到主界面窗口上。[markShown] 为 true 时计一次「前两次进入主界面」的展示次数；
     * 从「关于」弹窗里的「上滑呼出设置面板」主动重看时传 false，不消耗首次展示配额。
     */
    private fun attachSwipeUpGuide(host: ViewGroup, markShown: Boolean) {
        if (swipeUpGuide != null) return
        if (markShown) SwipeUpGuidePrefs.markShown(this)
        lateinit var overlay: SwipeUpGuideOverlay
        overlay = SwipeUpGuideOverlay(this, binding.root) {
            if (swipeUpGuide === overlay) swipeUpGuide = null
        }
        swipeUpGuide = overlay
        host.addView(
            overlay,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        overlay.show()
    }

    /**
     * 「关于」弹窗里的「上滑呼出设置面板」：随时重播一遍底部上滑引导动画，不改变首次展示计数。
     * 由弹窗的 onDismiss 回调触发（弹窗窗口此时已移除），可直接挂引导层；
     * 重播前先立即清掉可能还在淡出的旧引导，保证每次都重新播放且不会叠出两层。
     */
    private fun replaySwipeUpGuide() {
        if (isFinishing || isDestroyed || isPrivacyGatePending()) return
        pendingSwipeUpGuide = false
        mainHandler.removeCallbacks(showSwipeUpGuideRunnable)
        dismissSwipeUpGuideImmediately()
        val host = binding.root.parent as? ViewGroup ?: return
        attachSwipeUpGuide(host, markShown = false)
    }

    /** 淡出收起引导；引用等浮层真正摘挂后由 onDismissed 清空，避免淡出期间状态与实际显示不一致。 */
    private fun dismissSwipeUpGuide() {
        swipeUpGuide?.dismiss()
    }

    private fun dismissSwipeUpGuideImmediately() {
        swipeUpGuide?.dismissImmediately()
        swipeUpGuide = null
    }

    // ---------------------------------------------------------------- 方向卡片

    private fun bindCards() {
        bindCard(binding.cardAuto, RotationMode.AUTO)
        bindCard(binding.cardPortrait, RotationMode.PORTRAIT)
        bindCard(binding.cardReversePortrait, RotationMode.REVERSE_PORTRAIT)
        bindCard(binding.cardLandscape, RotationMode.LANDSCAPE)
        bindCard(binding.cardReverseLandscape, RotationMode.REVERSE_LANDSCAPE)
    }

    private fun bindCard(card: ModeCardView, mode: RotationMode) {
        card.bind(mode)
        card.setOnClickListener { pick(mode, card) }
        cards[mode] = card
    }

    private fun pick(mode: RotationMode, card: ModeCardView) {
        card.performHapticFeedback(HapticFeedbackConstants.CONFIRM)

        if (!mode.isAuto && !hasOverlayPermission()) {
            // 只提示，不自动跳转；跳系统授权页只由「去授权」按钮触发
            showPermissionToast(R.string.toast_permission_required)
            return
        }

        // 通知权限只在用户主动打开「通知栏控制条」时申请（见 onNotificationBarToggled），
        // 选方向时不弹窗：方向锁定本身不需要通知，突如其来的授权框只会打断操作。
        // 先让图标做一个 200ms 的小旋转，再真正把方向交给系统
        card.kick()
        RotationService.setMode(this, mode, ModeOrder.issue(this), fromMainScreen = true)
        // 界面自己的方向请求同步跟上，避免界面与悬浮窗两个请求方互相顶回去
        syncRequestedOrientation()
        // 重按同一张卡片也要重开宽限：看到「未生效」后再点一次是最常见的重试动作，
        // 那一次的模式并没有变，靠 [trackTransition] 的「模式变了」判定是抓不到的
        beginTransition()
        refresh(animate = true)
        binding.chipMode?.animate()?.scaleX(1.06f)?.scaleY(1.06f)?.setDuration(110)
            ?.withEndAction {
                binding.chipMode?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(140)?.start()
            }
            ?.start()
    }

    // ---------------------------------------------------------------- 菜单里的事

    override fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(this)

    /** 开关的字面状态：偏好开着、通知发得出去、控制条真的能生效，三者都成立才算「开」。 */
    override fun notificationBarOn(): Boolean =
        NotificationBarPrefs.isEnabled(this) && notificationsAllowed() && hasOverlayPermission()

    override fun setBallEnabled(enabled: Boolean) {
        if (enabled && !hasOverlayPermission()) {
            // 只提示并让开关回弹，不自动跳系统设置
            showPermissionToast(R.string.toast_ball_needs_permission)
            refresh(animate = true)
            return
        }
        // 开启时把球重置到面板内「通知栏控制条」行的上方（面板正开着，行顶坐标由面板提供）
        RotationService.setBallEnabled(
            this,
            enabled,
            if (enabled) sheet?.notificationRowTopPx() ?: 0 else 0
        )
        refresh(animate = true)
    }

    override fun requestAddTile() = addQuickSettingTile()

    override fun requestAddWidget() = addHomeWidget()

    override fun openAppRules() {
        startActivity(Intent(this, AppRulesActivity::class.java))
    }

    override fun openAutoTriggers() {
        startActivity(Intent(this, AutoTriggersActivity::class.java))
    }

    /** 「关于」弹窗里的「可能遇到的问题」入口：打开集中说明非本应用 Bug 异常的页面。 */
    private fun openAnomalyHelp() {
        startActivity(Intent(this, AnomalyHelpActivity::class.java))
    }

    /**
     * 面板弹出时把面板内「通知栏控制条」行的屏幕 y 坐标告诉服务（关闭时传 0）。
     *
     * 服务只在弹出这一刻判定一次：球已压到这一行及以下 → 面板后到，把球藏起来；球整颗在行上方
     * 则不管它。面板开着时球才被拖进/开启进重叠区 → 球后到，不重复判定，直接显示在面板之上。
     */
    override fun onSheetGeometryChanged(visible: Boolean, rowTopPx: Int) {
        RotationService.setSheetGeometry(if (visible) rowTopPx else 0)
    }

    override fun themeMode(): ThemeMode = ThemePrefs.load(this)

    override fun applyTheme(mode: ThemeMode) {
        ThemePrefs.save(this, mode)
        refreshAppearance()
    }

    override fun languageMode(): LanguageMode = LanguagePrefs.load(this)

    /**
     * 切换界面语言模式：跟随系统 / 默认（English）。
     * 与切主题一样就地刷新，不重建 Activity；同时让常驻服务重建通知栏、通道与磁贴文案，
     * 避免「界面已回退英文、通知栏还是旧语言」的割裂。
     */
    override fun applyLanguage(mode: LanguageMode) {
        if (LanguagePrefs.load(this) == mode) return
        LanguagePrefs.save(this, mode)
        refreshAppearance()
        RotationService.onLanguageModeChanged(this)
    }

    /** 菜单里的「关于」项：版本号与隐私政策都收在这一项里，点开弹窗。 */
    override fun openAbout() {
        aboutDialog?.dismiss()
        aboutDialog = AboutDialog(this).also {
            it.show(
                onOpenPrivacyPolicy = { openPrivacyPolicy() },
                onOpenIssues = { openAnomalyHelp() },
                onReplayGuide = { replaySwipeUpGuide() }
            )
        }
    }

    /** 「关于」弹窗里的「隐私政策」入口：以再次查看模式打开全文（不重走首次征询流程）。 */
    private fun openPrivacyPolicy() {
        privacyDialog?.dismiss()
        privacyDialog = PrivacyDialog(this).also {
            it.show(review = true, onAgree = {})
        }
    }

    /**
     * 应用内切换主题 / 语言的就地刷新：不调用 recreate()。
     *
     * recreate 会把 Activity 连窗口、设置面板一起销毁再建，用户看到的就是面板「收一下再弹出来」。
     * 这里改成三步：① 按新偏好更新 Activity 的 Configuration（夜间位与 Locale）并重设主题；
     * ② 按新资源重新 inflate 主界面内容；③ 让仍然打开的设置面板在同一窗口里换掉内容。
     * 整个过程同一个窗口、同一个 Dialog，不播任何入场/退场动画。
     */
    private fun refreshAppearance() {
        val app = applicationContext
        val system = app.resources.configuration
        val config = DisplayContext.applyThemeMode(app, resources.configuration, system.uiMode)
        // 语言必须每次从系统语言列表重算：当前 resources.configuration 可能正带着
        // 上一次就地应用的回退语言，切回「跟随系统」时要靠 system.locales 还原
        DisplayContext.applyLanguageMode(this, config, system.locales)
        @Suppress("DEPRECATION")
        resources.updateConfiguration(config, resources.displayMetrics)

        // 主题属性在创建时解析：重设主题，后面重新 inflate 的视图才会取到新主题下的颜色与样式
        setTheme(R.style.Theme_ScreenRotator)
        rebuildContent()

        updateSystemBarAppearance()
        sheet?.rebuild()
    }

    /** 按当前资源配置重新构建主界面；保留滚动位置与还没到期的切换宽限计时。 */
    private fun rebuildContent() {
        mainHandler.removeCallbacks(showSwipeUpGuideRunnable)
        dismissSwipeUpGuideImmediately()
        val oldRoot = binding.root
        val oldScrollY = oldRoot.scrollY
        val transitionRemaining = (transitionUntil - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        oldRoot.removeCallbacks(transitionTimeout)
        oldRoot.onSwipeUpFromBottom = null
        dotPulse?.cancel()
        dotPulse = null

        // 窗口背景来自主题属性，先换成新主题的底色，避免切换瞬间露出旧底色
        window.setBackgroundDrawable(ColorDrawable(getColor(R.color.bg)))

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        cards.clear()
        bindCards()
        bindHeader()
        // 新视图上的状态圆点需要从头绘制一次，不能沿用旧 view 的「上次状态」
        lastState = null
        refresh(animate = false)

        if (transitionRemaining > 0) {
            binding.root.postDelayed(transitionTimeout, transitionRemaining)
        }
        if (oldScrollY > 0) {
            binding.root.post { binding.root.scrollTo(0, oldScrollY) }
        }
    }

    // ---------------------------------------------------------------- 通知栏控制条

    /**
     * 通知栏控制条的总开关。
     *
     * 打开时要同时满足两件事：悬浮窗权限（控制条上那五个按钮最终还是靠悬浮窗提交方向）
     * 和通知权限（没有它整条通知都不会出现）。所以这里按顺序过三道门：
     *
     * 1. 缺悬浮窗权限 → 直接去系统设置，开关回弹；
     * 2. Android 13+ 还没通知权限 → 系统还会弹授权框时调 `requestPermissions`，由系统在本页面
     *    之上弹原生「是否允许「屏幕旋转」发送通知？」。允许 → 立刻拉起前台服务，控制条当场
     *    出现；拒绝 → 开关回弹，不弹提示；
     * 3. 权限在但通知总开关被关掉（或已被系统判定不再询问）→ 不弹提示，直接跳应用通知设置。
     */
    override fun setNotificationBarEnabled(enabled: Boolean) = onNotificationBarToggled(enabled)

    private fun onNotificationBarToggled(enable: Boolean) {
        if (!enable) {
            NotificationBarPrefs.setEnabled(this, false)
            RotationService.setNotificationBarEnabled(this, false)
            refresh(animate = true)
            return
        }

        if (!hasOverlayPermission()) {
            // 只提示并让开关回弹，不自动跳系统设置
            showPermissionToast(R.string.toast_permission_required)
            refresh(animate = true)
            return
        }

        if (notificationsAllowed()) {
            enableNotificationBar()
            return
        }

        val canAsk = canAskNotificationPermission()

        if (!canAsk) {
            NotificationBarPrefs.setEnabled(this, false)
            refresh(animate = true)
            openNotificationSettings()
            return
        }

        // 先记下意图：授权成功后由 onRequestPermissionsResult 直接接上，不用用户再点一次。
        // 授权框还开着的时候开关保持「开」，拒绝的回弹交给回调处理。
        NotificationBarPrefs.setEnabled(this, true)
        NotificationBarPrefs.markRequested(this)
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
    }

    /** 真正把控制条挂到通知栏：落盘偏好 + 拉起前台服务，通知立即展示。 */
    private fun enableNotificationBar() {
        NotificationBarPrefs.setEnabled(this, true)
        RotationService.setNotificationBarEnabled(this, true)
        refresh(animate = true)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_NOTIFICATIONS) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            enableNotificationBar()
        } else {
            NotificationBarPrefs.setEnabled(this, false)
            refresh(animate = true)
        }
    }

    /**
     * 系统是否还愿意为通知权限弹那个原生窗口。
     *
     * Android 13+ 的运行时弹窗最多出现两次，之后 `requestPermissions` 会静默返回失败（不给任何回调），
     * 所以「问过」且「不再需要说明理由」就等于系统不会再弹了。
     */
    override fun canAskNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val willNotShowAgain = NotificationBarPrefs.hasRequested(this) &&
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        return !willNotShowAgain
    }

    /**
     * 通知此刻是否真的能发出去：Android 13+ 要运行时权限，之后还要看应用总开关。
     * 两者缺一，通知栏里都不会有控制条。
     */
    override fun notificationsAllowed(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    override fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        runCatching { startActivity(intent) }
            .onFailure {
                Toast.makeText(this, R.string.toast_notification_blocked, Toast.LENGTH_LONG).show()
            }
    }

    /**
     * 权限提示复用同一个 Toast 实例：反复点击只会原地刷新这一条文案，
     * 不会按点击次数往系统队列里堆积多条授权提示。
     */
    private fun showPermissionToast(message: Int) {
        val toast = permissionToast ?: Toast.makeText(this, message, Toast.LENGTH_LONG).also {
            permissionToast = it
        }
        toast.setText(message)
        toast.show()
    }

    private fun addQuickSettingTile() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, R.string.toast_tile_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        requestTile()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun requestTile() {
        val manager = getSystemService(StatusBarManager::class.java)
        val requestStartedAt = SystemClock.elapsedRealtime()
        runCatching {
            manager.requestAddTileService(
                ComponentName(this, RotationTileService::class.java),
                getString(R.string.tile_label),
                Icon.createWithResource(this, R.drawable.ic_tile_service),
                mainExecutor
            ) { result ->
                // 回调返回 ADDED / ALREADY_ADDED 时磁贴已在控制中心，直接给结果反馈即可。
                when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                        showTileToast(R.string.toast_tile_added)
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                        showTileToast(R.string.toast_tile_already_added)
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> {
                        // 用户主动拒绝 / 取消时保持安静；拒绝次数用尽后系统直接自动拒绝，
                        // 回调在毫秒级返回（来不及操作确认框），此时弹出引导给出补救办法。
                        if (SystemClock.elapsedRealtime() - requestStartedAt <
                            AUTO_DENY_CALLBACK_MS
                        ) {
                            showTileHelpDialog()
                        }
                    }
                }
            }
        }.onFailure {
            Toast.makeText(this, R.string.toast_tile_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    /** 系统不再弹出添加确认框（拒绝次数用尽）：弹窗列出确实有效的补救办法。 */
    private fun showTileHelpDialog() {
        tileHelpDialog?.dismiss()
        tileHelpDialog = TileHelpDialog(this).also { it.show() }
    }

    /**
     * 应用内添加入口：优先请求桌面把「屏幕旋转」小部件钉到桌面（系统会弹确认框）；
     * 当前桌面不支持 requestPinAppWidget 或调用失败时，弹出桌面手动添加的图文引导。
     *
     * 不要求先有悬浮窗权限：即使没授权，小部件添加后会整体显示「点按授权」，
     * 用户点一下就能去授权，回来后小部件自动切换到正常布局。
     */
    private fun addHomeWidget() {
        // 系统会切到桌面弹出钉选确认框：先收起设置面板，回到应用时是干净的主界面
        sheet?.dismiss()
        val manager = AppWidgetManager.getInstance(this)
        if (manager.isRequestPinAppWidgetSupported) {
            val provider = ComponentName(this, RotationWidgetReceiver::class.java)
            val requested = runCatching {
                manager.requestPinAppWidget(provider, null, null)
            }.getOrDefault(false)
            if (requested) return
        }
        showWidgetHelpDialog()
    }

    /** 当前桌面无法一键添加小部件：弹窗给出桌面手动添加的路径与尺寸说明。 */
    private fun showWidgetHelpDialog() {
        widgetHelpDialog?.dismiss()
        widgetHelpDialog = WidgetHelpDialog(this).also { it.show() }
    }

    /**
     * 添加磁贴的结果提示。
     *
     * [Toast.LENGTH_SHORT] 的系统基线时长约 2 秒，Android 没有公开的自定义时长参数，
     * 这里在 [TILE_TOAST_DURATION_MS]（1 秒，即一半）时主动收起。
     */
    private fun showTileToast(message: Int) {
        mainHandler.removeCallbacks(cancelTileToast)
        tileToast?.cancel()
        val toast = Toast.makeText(this, message, Toast.LENGTH_SHORT)
        tileToast = toast
        toast.show()
        mainHandler.postDelayed(cancelTileToast, TILE_TOAST_DURATION_MS)
    }

    // ---------------------------------------------------------------- 状态刷新

    /**
     * 打开界面时把上次锁定的方向重新建立起来。
     *
     * 偏好（[RotationPrefs]）会跨进程死亡、覆盖安装、重启一直保留，但真正锁住方向的悬浮窗
     * 只活在服务进程里。所以进程重启后屏幕回到竖屏、偏好却还写着「横屏」。
     * 用户主动打开本应用，就当作他想恢复上次的锁定：这里补建一次。
     *
     * 已经持有同一方向（服务还在跑）时不做任何事，避免重复拉起。
     */
    private fun ensureApplied() {
        // 暂停后哪怕进程被杀、重开应用，也只显示「已暂停」，绝不自动按旧方向补锁；等用户点恢复
        if (RotationPrefs.loadPaused(this)) return
        // 应用图标快捷方式即将应用它指定的方向，启动时不要先恢复上次模式造成闪切。
        if (intent?.action == ShortcutActionActivity.ACTION_SHORTCUT_MODE) return
        // 没有权限时不硬拉服务，菜单里的权限行会引导用户
        if (!hasOverlayPermission()) return
        // 开启了自动触发条件：交给服务按真实硬件状态/持久化的条件上下文统一解析目标，
        // 避免把进程死亡前落盘的条件方向误当成用户全局方向永久留下
        if (AutoTriggerPrefs.isAnyEnabled(this) && !RotationService.isRunning()) {
            RotationService.notifyAutoTriggersChanged(this)
            return
        }
        val mode = RotationPrefs.load(this)
        if (!mode.isAuto) {
            // 恢复上次方向走专用命令：不能当成用户重新手选方向，否则会把规则应用当前
            // 生效的方向（如桌面规则的横屏）写进全局基线并清掉规则接管状态
            if (!RotationRuntime.isHolding(mode)) RotationService.restoreApplied(this)
            return
        }
        // 只开了控制条或按应用自动旋转、方向仍是「自动」：服务可能已被划掉，补拉一次恢复监听/控制条。
        val appRulesReady = AppRulePrefs.isEnabled(this) && UsageAccessPermissionPage.hasPermission(this)
        if ((notificationBarOn() || appRulesReady) && !RotationService.isRunning()) {
            if (notificationBarOn()) {
                RotationService.setNotificationBarEnabled(this, true)
            } else {
                RotationService.setAppRulesEnabled(this, true)
            }
        }
    }

    private fun refresh(animate: Boolean) {
        val granted = hasOverlayPermission()
        val paused = RotationPrefs.loadPaused(this)
        val mode = RotationPrefs.load(this)
        // 方向也可能从悬浮球 / 通知条 / 磁贴改过来，那时界面不会被重建、onResume 不会再走一遍。
        // 界面若不跟着改请求，自己那条旧请求会把显示钉在原方向：真机实测「罗盘点自动」后
        // 模式已是跟随系统、屏却仍是横屏，要等下次 resume 才归位。这里补一次同步。
        syncRequestedOrientation()
        if (paused) {
            // 暂停期间不开启新的切换宽限；清空 lastSeenMode，恢复后即使回到同一个方向也能走一次「正在切换」
            binding.root.removeCallbacks(transitionTimeout)
            transitionUntil = 0L
            lastSeenMode = null
        } else {
            trackTransition(mode)
        }
        val state = if (paused) ChipState.PAUSED else chipState(mode, granted)
        // 只有真的锁住了，才把卡片点亮；暂停或未生效时宁可留白，也不做“已生效”的假象
        val highlight = !paused && (mode.isAuto || state == ChipState.LOCKED)
        for ((cardMode, card) in cards) {
            card.setActive(cardMode == mode && highlight, animate)
        }

        // 状态胶囊在横屏布局里只在暂停时出现（平时横屏只保留五张卡片），保证横屏也能一键恢复
        val landscape = binding.cardPermission == null
        binding.chipMode?.visibility = if (paused || !landscape) View.VISIBLE else View.GONE

        // 缺权限时状态胶囊只说明原因，不再可点：跳转授权页只由「去授权」按钮触发
        val needsPermission = state == ChipState.PENDING && !granted
        binding.tvChip?.text = when {
            paused -> getString(R.string.status_paused)

            needsPermission ->
                getString(R.string.status_pending_no_permission, getString(mode.labelRes))

            state == ChipState.AUTO -> getString(R.string.status_auto)
            state == ChipState.LOCKED -> getString(R.string.status_locked, getString(mode.labelRes))
            state == ChipState.APPLYING ->
                getString(R.string.status_applying, getString(mode.labelRes))

            else -> getString(R.string.status_pending, getString(mode.labelRes))
        }
        binding.tvChip?.setTextColor(
            getColor(
                when (state) {
                    ChipState.AUTO -> R.color.text_secondary
                    ChipState.APPLYING -> R.color.text_secondary
                    ChipState.LOCKED -> R.color.accent
                    ChipState.PENDING -> R.color.warn
                    ChipState.PAUSED -> R.color.warn
                }
            )
        )
        if (lastState != state) {
            lastState = state
            updateChipDot(state)
        }
        // 暂停胶囊是可点的恢复入口（竖屏 / 横屏都生效）；其它状态恢复为纯展示，不拦截触摸
        binding.chipMode?.let { chip ->
            chip.isClickable = paused
            chip.isFocusable = paused
            chip.contentDescription =
                if (paused) getString(R.string.status_paused_resume_desc) else null
            chip.setBackgroundResource(
                if (paused) R.drawable.bg_pill_soft_accent else R.drawable.bg_pill_chip
            )
        }

        // 菜单里「有事要处理」时，按钮上点一个小圆点，否则功能被收起来就等于被藏起来了
        val appRulesAttention = AppRulePrefs.isEnabled(this) && !UsageAccessPermissionPage.hasPermission(this)
        val attention = !granted ||
            (NotificationBarPrefs.isEnabled(this) && !notificationBarOn()) ||
            appRulesAttention
        binding.menuBadge?.visibility = if (attention) View.VISIBLE else View.GONE
        binding.btnMenu?.contentDescription = getString(
            if (attention) R.string.menu_open_attention else R.string.menu_open
        )

        // 主界面权限提示：竖屏在方向卡片下方内联展示；横屏（布局里没有 cardPermission）用居中浮窗
        binding.cardPermission?.visibility = if (granted) View.GONE else View.VISIBLE
        syncPermissionNotice(missing = !granted)

        sheet?.refresh()
    }

    /**
     * 同步横屏的缺权限提示浮窗。
     *
     * `binding.cardPermission` 只存在于竖屏布局，为 null 即横屏布局；
     * 横屏没有标题/胶囊/菜单，缺权限时改用居中浮窗提示，授权后或回到竖屏时收起。
     * 浮窗在授权前不消失：点外部 / 返回键都关不掉，只能点「去授权」。
     * 隐私门禁未同意前不能弹在隐私弹窗之上。
     */
    private fun syncPermissionNotice(missing: Boolean) {
        val landscape = binding.cardPermission == null
        if (!missing || !landscape || isPrivacyGatePending()) {
            permissionNotice?.dismiss()
            return
        }
        val notice = permissionNotice ?: PermissionNoticeDialog(this).also { permissionNotice = it }
        if (notice.isShowing) return
        notice.show(onGrant = { openOverlaySettings() })
    }

    /**
     * 判定当前真实状态：偏好的模式 + 悬浮窗是否持有 + 屏幕实际朝向是否一致。
     *
     * 三者都成立才算「已锁定」；任一不成立就说明界面不能替系统答“已生效”。
     *
     * 但“还不成立”和“不会成立”要分开说：刚提交方向的那一两百毫秒里，服务还没来得及挂上
     * 悬浮窗、系统也还没转完屏，三条一条都不成立。这段宽限窗口（[trackTransition]）里
     * 报 [ChipState.APPLYING]，窗口过期仍不一致才落到 [ChipState.PENDING]。
     *
     * 缺权限是例外：那条路不会自己好起来，必须立刻把用户引到授权页
     * （见 [refresh] 里的 `needsPermission`），所以不让它进宽限窗口。
     */
    private fun chipState(mode: RotationMode, granted: Boolean): ChipState = when {
        mode.isAuto -> ChipState.AUTO
        RotationRuntime.isHolding(mode) && axisMatches(mode) -> ChipState.LOCKED
        granted && SystemClock.uptimeMillis() < transitionUntil -> ChipState.APPLYING
        else -> ChipState.PENDING
    }

    /**
     * 方向刚被改成新值：开一个宽限窗口。
     *
     * 从“提交方向”到“屏幕真的转过去”隔着两层异步：服务要先把 1×1 悬浮窗挂上，
     * [RotationRuntime] 才认持有；系统还要走完旋转与 Activity 重建。这期间 [refresh] 被
     * 同步调用（[pick] 里紧接着 [RotationService.setMode]），读到的事实必然全是旧的。
     *
     * 所以模式一变就记下起点，窗口内交给 [ChipState.APPLYING]；窗口到期再刷一次，
     * 真没锁上才说“未生效”。窗口按模式变化触发而不是按点击触发，磁贴、通知栏控制条、
     * 悬浮球改的方向因此走同一条路。
     */
    private fun trackTransition(mode: RotationMode) {
        if (mode == lastSeenMode) return
        lastSeenMode = mode
        if (mode.isAuto) {
            binding.root.removeCallbacks(transitionTimeout)
            transitionUntil = 0L
            return
        }
        beginTransition()
    }

    /** 从此刻起算 [TRANSITION_GRACE_MS] 的宽限；重复调用只顺延，不会叠出多个定时刷新。 */
    private fun beginTransition() {
        binding.root.removeCallbacks(transitionTimeout)
        transitionUntil = SystemClock.uptimeMillis() + TRANSITION_GRACE_MS
        // 多留 40ms：消息队列与 uptimeMillis 的时钟粒度不同，宁可晚一帧也不要提前落回否定
        binding.root.postDelayed(transitionTimeout, TRANSITION_GRACE_MS + 40)
    }

    /** 屏幕当前实际是横还是竖（不考虑正反向，反向无法从 Configuration 区分）。 */
    private fun axisMatches(mode: RotationMode): Boolean {
        val landscape =
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return landscape == mode.isLandscape
    }

    private fun updateChipDot(state: ChipState) {
        dotPulse?.cancel()
        // 横屏没有状态胶囊，这里直接收尾
        val dot = binding.chipDot ?: return
        val color = getColor(
            when (state) {
                ChipState.LOCKED -> R.color.accent
                ChipState.PENDING -> R.color.warn
                ChipState.PAUSED -> R.color.warn
                ChipState.APPLYING -> R.color.text_tertiary
                ChipState.AUTO -> R.color.text_tertiary
            }
        )
        dot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        dot.alpha = 1f
        if (state == ChipState.LOCKED) {
            dotPulse = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.35f).apply {
                duration = 900
                repeatMode = ObjectAnimator.REVERSE
                repeatCount = ObjectAnimator.INFINITE
                start()
            }
        }
    }

    // ---------------------------------------------------------------- 杂项

    private fun playEntrance() {
        // 横屏没有标题行（binding.header == null），这里按实际存在的视图播放入场
        val views = listOfNotNull(
            binding.header,
            binding.cardAuto,
            binding.cardPortrait,
            binding.cardReversePortrait,
            binding.cardLandscape,
            binding.cardReverseLandscape
        )
        val offset = 18f * resources.displayMetrics.density
        views.forEachIndexed { index, view ->
            view.alpha = 0f
            view.translationY = offset
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(50L + index * 45L)
                .setDuration(320)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
    }

    override fun openOverlaySettings() {
        // 落点由 ROM 决定：HyperOS 会忽略原生 intent 里的 package 数据、落到「所有应用」总列表，
        // 所以按 ROM 逐档找精确落点（见 OverlayPermissionPage）
        OverlayPermissionPage.open(this)
    }

    private companion object {
        const val TAG = "MainActivity"

        const val REQUEST_NOTIFICATIONS = 200
        const val KEY_PENDING_SWIPE_GUIDE = "pending_swipe_up_guide"

        /** 首屏入场动画（约 0.6s）结束后再出现引导，避免两套动效叠在一起。 */
        const val GUIDE_SHOW_DELAY_MS = 900L

        /** 引导到点时界面被面板/弹窗占用时的重试间隔。 */
        const val GUIDE_BUSY_RETRY_MS = 1500L

        /** 添加磁贴结果提示的停留时长：Toast.LENGTH_SHORT（约 2 秒）的一半。 */
        const val TILE_TOAST_DURATION_MS = 1000L

        /**
         * 判定「系统自动拒绝添加磁贴」的回调耗时阈值。
         *
         * 拒绝次数用尽后 requestAddTileService 直接回调 TILE_NOT_ADDED，通常几毫秒内返回；
         * 而人工操作确认框至少需要几百毫秒（弹窗入场动画本身就超过 300ms），据此区分
         * 「用户主动拒绝」与「系统自动拒绝」。
         */
        const val AUTO_DENY_CALLBACK_MS = 300L

        /**
         * 启动后复查资源方向的间隔（相对上一次，累计约 0.2s / 0.7s / 1.5s / 3.0s）。
         * fixed rotation 的启动过渡通常在 1 秒内结束，多档复查用来覆盖过渡结束的瞬间。
         */
        val ORIENTATION_AUDIT_INTERVALS_MS = longArrayOf(200L, 500L, 800L, 1500L)

        /** 两次「方向不符 → recreate」之间的最小间隔，防止系统持续给错配置时无限重建。 */
        const val ORIENTATION_REPAIR_COOLDOWN_MS = 1500L

        /** 上次因方向资源滞后而重建的时刻（elapsedRealtime），跨 recreate 后的新实例共享。 */
        @Volatile
        var lastOrientationRepairAt = 0L

        /**
         * 提交方向后的宽限时长：要盖住「服务起步 → 挂上 1×1 悬浮窗 → 系统旋转 → 界面重建」，
         * 超出这个窗口仍未锁定才判为未生效。真机实测整条链路在 200~500ms 内完成。
         */
        const val TRANSITION_GRACE_MS = 1200L
    }
}
