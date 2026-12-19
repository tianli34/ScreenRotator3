package com.screenrotator3.app

import android.Manifest
import android.animation.ObjectAnimator
import android.app.Activity
import android.app.NotificationManager
import android.app.StatusBarManager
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
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.ActivityMainBinding

/**
 * 主界面：五个方向按钮 + 一个菜单。
 *
 * 方向按钮是这一屏唯一的操作，其余所有功能（权限、通知栏控制条、悬浮球、磁贴、
 * 主题、说明）都收在右上角菜单里（见 [SettingsSheet]）。
 *
 * 横屏（`layout-land`）刻意只有五张卡片：标题、状态胶囊、菜单都不出现，
 * 所以下面所有对 header 子视图的引用都按可空处理——横屏时它们为 null。
 */
class MainActivity : Activity(), SettingsSheet.Host {

    private lateinit var binding: ActivityMainBinding
    private val cards = LinkedHashMap<RotationMode, ModeCardView>()
    private var sheet: SettingsSheet? = null
    private var privacyDialog: PrivacyDialog? = null
    private var aboutDialog: AboutDialog? = null
    private var lastState: ChipState? = null
    private var dotPulse: ObjectAnimator? = null

    /** 上一次看到的模式，用来识别「方向刚被改了」，见 [trackTransition]。 */
    private var lastSeenMode: RotationMode? = null

    /** 从应用图标快捷方式选择方向、但尚未授予悬浮窗权限时，等授权返回后补执行。 */
    private var pendingLaunchMode: RotationMode? = null

    /** 宽限窗口的截止时刻（uptimeMillis）；窗口内还没落地就显示「正在切换」。 */
    private var transitionUntil = 0L

    private val transitionTimeout = Runnable { refresh(animate = true) }

    /**
     * 顶部状态芯片表达的四种事实：跟随系统 / 正在切换 / 真的锁住了 / 选了但没生效。
     *
     * [APPLYING] 与 [PENDING] 的区别只在一件事上是「还没到」还是「不会到」：
     * 提交方向后约 200ms 内屏幕必然还在转，此时说「未生效」是在给用户下错的结论。
     */
    private enum class ChipState { AUTO, APPLYING, LOCKED, PENDING }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = refresh(animate = true)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 统一的向后兼容入口：Android 15+ 由系统强制无边框，旧版本在这里打开；
        // 同时把系统栏设为透明、关闭对比度纱罩，并写入 ALWAYS 的挖孔模式。
        // 不要再直接调 setDecorFitsSystemWindows / setStatusBarColor / setNavigationBarColor —— 它们在 API 35 已弃用。
        WindowCompat.enableEdgeToEdge(window)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        bindCards()
        bindHeader()

        // 首启隐私门禁按渠道启用（应用宝等国内商店硬性要求；Google Play 不要求首启弹窗）。
        // 启用门禁的渠道里，同意之前不申请任何权限、不拉起服务；这套启动逻辑统一放进 onConsentReady。
        if (isPrivacyGatePending()) {
            showPrivacyGate(savedInstanceState)
        } else {
            onConsentReady(savedInstanceState)
        }
    }

    /**
     * 当前渠道是否还需要走首启隐私征询：由 flavor 资源 `privacy_gate_enabled` 决定。
     * play = false（仅保留「关于 → 隐私政策」应用内入口）；yingyongbao = true。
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
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    /** 隐私政策被接受（或此前已接受）之后，才执行的启动逻辑。 */
    private fun onConsentReady(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            playEntrance()
            // 缺悬浮窗权限时，过去靠顶部横幅提示；现在它就是菜单里的第一行，
            // 所以首次打开直接把菜单摆出来，否则五张卡片点了都不会有反应。
            if (!hasOverlayPermission()) binding.root.post { openSheet() }
        }

        intent?.let { handleModeLaunch(it, post = true) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!isPrivacyGatePending()) handleModeLaunch(intent)
    }

    /** 处理快捷设置磁贴的兜底选择，以及应用图标长按菜单的五个方向入口。 */
    private fun handleModeLaunch(launchIntent: Intent, post: Boolean = false) {
        val key = when {
            launchIntent.action == ACTION_LAUNCHER_MODE ->
                launchIntent.getStringExtra(EXTRA_LAUNCHER_MODE)
            else -> launchIntent.getStringExtra(RotationTileService.EXTRA_PENDING_MODE)
        } ?: return
        val mode = RotationMode.fromKey(key)
        if (!mode.isAuto && !hasOverlayPermission()) {
            // 不启动锁定服务（否则服务会因缺权限退出并把模式重置为自动）；授权后再完成用户刚才的选择。
            pendingLaunchMode = mode
            if (!isPrivacyGatePending()) binding.root.post { openSheet() }
            return
        }
        if (post) {
            binding.root.post { applyModeSelection(mode) }
        } else {
            applyModeSelection(mode)
        }
    }

    private fun applyModeSelection(mode: RotationMode) {
        pendingLaunchMode = null
        RotationService.setMode(this, mode)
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
        ensureApplied()
        refresh(animate = false)
    }

    override fun onResume() {
        super.onResume()
        // 未同意前不刷新主页状态；若弹窗因任何意外不在了（而不只是被销毁重建），立刻补回来，
        // 保证同意之前主页永远不会成为可操作的前台内容（仅启用首启门禁的渠道；Play 渠道直接放行）。
        if (isPrivacyGatePending()) {
            if (privacyDialog?.binding == null && !isFinishing && !isDestroyed) {
                showPrivacyGate(null)
            }
            return
        }
        if (hasOverlayPermission()) pendingLaunchMode?.let(::applyModeSelection)
        syncRequestedOrientation()
        refresh(animate = false)
    }

    override fun onDestroy() {
        // 宽限窗口的定时刷新挂在根视图上，界面一走就必须摘掉，否则会拿死掉的 binding 再刷一次
        runCatching { binding.root.removeCallbacks(transitionTimeout) }
        // Dialog 挂在 Activity 上，不主动收会漏窗
        sheet?.dismiss()
        sheet = null
        privacyDialog?.dismiss()
        privacyDialog = null
        aboutDialog?.dismiss()
        aboutDialog = null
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
        val mode = RotationPrefs.load(this)
        val target = mode.screenOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (requestedOrientation != target) requestedOrientation = target
    }

    override fun onStop() {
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
        // 缺权限时芯片本身就是第二入口：面板只在冷启动自动弹一次（savedInstanceState == null），
        // 进程还活着时再进来不会重弹，用户得能从「未生效」这行字上找回那一步。
        binding.chipMode?.setOnClickListener {
            if (!hasOverlayPermission()) {
                it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                openSheet()
            }
        }
    }

    private fun openSheet() {
        (binding.btnMenu ?: binding.root).performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (sheet == null) sheet = SettingsSheet(this, this)
        sheet?.show()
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
            Toast.makeText(this, R.string.toast_permission_required, Toast.LENGTH_LONG).show()
            openOverlaySettings()
            return
        }

        // 通知权限只在用户主动打开「通知栏控制条」时申请（见 onNotificationBarToggled），
        // 选方向时不弹窗：方向锁定本身不需要通知，突如其来的授权框只会打断操作。
        // 先让图标做一个 200ms 的小旋转，再真正把方向交给系统
        card.kick()
        RotationService.setMode(this, mode)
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
            Toast.makeText(this, R.string.toast_ball_needs_permission, Toast.LENGTH_LONG).show()
            openOverlaySettings()
            refresh(animate = true)
            return
        }
        RotationService.setBallEnabled(this, enabled)
        refresh(animate = true)
    }

    override fun requestAddTile() = addQuickSettingTile()

    /**
     * 面板打开时把悬浮球收起，关掉再放回。
     *
     * 球是独立悬浮窗、永远浮在面板之上：它停在右边缘 45% 高度时，正好压住面板里
     * 「通知栏控制条」那一行的开关，点下去弹出来的是罗盘，开关根本点不到。
     */
    override fun onSheetVisibilityChanged(visible: Boolean) {
        RotationService.setBallSuppressed(visible)
    }

    override fun themeMode(): ThemeMode = ThemePrefs.load(this)

    override fun applyTheme(mode: ThemeMode) {
        ThemePrefs.save(this, mode)
        applyDisplayPreferences()
    }

    /** 菜单里的「关于」项：版本号与隐私政策都收在这一项里，点开弹窗。 */
    override fun openAbout() {
        aboutDialog?.dismiss()
        aboutDialog = AboutDialog(this).also {
            it.show(onOpenPrivacyPolicy = { openPrivacyPolicy() })
        }
    }

    /** 「关于」弹窗里的「隐私政策」入口：以再次查看模式打开全文（不重走首次征询流程）。 */
    private fun openPrivacyPolicy() {
        privacyDialog?.dismiss()
        privacyDialog = PrivacyDialog(this).also {
            it.show(review = true, onAgree = {})
        }
    }

    override fun language(): AppLanguage = LanguagePrefs.load(this)

    /**
     * 应用内切语言。
     *
     * 通知、磁贴、通知通道不会跟着界面配置走，所以显式刷一次文案（服务没在跑时不会把它拉起来）；
     * 界面本身与切主题共用 [applyDisplayPreferences]，就地刷新资源和视图，不重建 Activity。
     */
    override fun applyLanguage(language: AppLanguage) {
        if (LanguagePrefs.load(this) == language) return
        LanguagePrefs.save(this, language)

        RotationService.onDisplayChanged(this)
        RotationTileService.requestRefresh(this)

        applyDisplayPreferences()
    }

    /**
     * 应用内切换主题 / 语言的就地刷新：不调用 recreate()。
     *
     * recreate 会把 Activity 连窗口、设置面板一起销毁再建，用户看到的就是面板「收一下再弹出来」。
     * 这里改成三步：① 按新偏好更新 Activity 的 Configuration（语言与夜间位）并重设主题；
     * ② 按新资源重新 inflate 主界面内容；③ 让仍然打开的设置面板在同一窗口里换掉内容。
     * 整个过程同一个窗口、同一个 Dialog，不播任何入场/退场动画。
     */
    private fun applyDisplayPreferences() {
        val app = applicationContext
        val config = DisplayContext.applyPreferences(
            app,
            resources.configuration,
            app.resources.configuration.uiMode
        )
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
        val oldRoot = binding.root
        val oldScrollY = oldRoot.scrollY
        val transitionRemaining = (transitionUntil - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        oldRoot.removeCallbacks(transitionTimeout)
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
     * 2. Android 13+ 还没通知权限 → 调 `requestPermissions`，由系统在本页面之上弹原生
     *    「是否允许「屏幕旋转」发送通知？」。允许 → 立刻拉起前台服务，控制条当场出现；
     *    拒绝 → 开关回弹，不留下「开着却没有」的假象；
     * 3. 权限在但通知总开关被关掉（或已被系统判定不再询问）→ 只能去应用通知设置里改。
     */
    override fun setNotificationBarEnabled(enabled: Boolean) = onNotificationBarToggled(enabled)

    private fun onNotificationBarToggled(enable: Boolean) {
        if (!enable) {
            NotificationBarPrefs.setEnabled(this, false)
            RotationService.setNotificationBarEnabled(this, false)
            Toast.makeText(this, R.string.toast_bar_off, Toast.LENGTH_SHORT).show()
            refresh(animate = true)
            return
        }

        if (!hasOverlayPermission()) {
            Toast.makeText(this, R.string.toast_permission_required, Toast.LENGTH_LONG).show()
            openOverlaySettings()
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
            Toast.makeText(this, R.string.toast_notification_blocked, Toast.LENGTH_LONG).show()
            openNotificationSettings()
            refresh(animate = true)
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
        Toast.makeText(this, R.string.toast_bar_on, Toast.LENGTH_SHORT).show()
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
            Toast.makeText(this, R.string.toast_notification_denied, Toast.LENGTH_LONG).show()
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
            .onFailure { openOverlaySettings() }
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
        runCatching {
            manager.requestAddTileService(
                ComponentName(this, RotationTileService::class.java),
                getString(R.string.tile_label),
                Icon.createWithResource(this, R.drawable.ic_tile_service),
                mainExecutor
            ) { result ->
                val added = result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                    result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                val message = if (added) {
                    R.string.toast_tile_added
                } else {
                    R.string.toast_tile_unavailable
                }
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }
        }.onFailure {
            Toast.makeText(this, R.string.toast_tile_unavailable, Toast.LENGTH_LONG).show()
        }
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
        // 应用图标快捷方式即将应用它指定的方向，启动时不要先恢复上次模式造成闪切。
        if (intent?.action == ACTION_LAUNCHER_MODE) return
        // 没有权限时不硬拉服务，菜单里的权限行会引导用户
        if (!hasOverlayPermission()) return
        val mode = RotationPrefs.load(this)
        if (!mode.isAuto) {
            if (!RotationRuntime.isHolding(mode)) RotationService.setMode(this, mode)
            return
        }
        // 只开了控制条、方向仍是「自动」：服务可能已被划掉，补拉一次让控制条回到通知栏。
        // 这是用户显式打开过的功能，所以按「打开即恢复」处理；默认关闭时这里不会触发。
        if (notificationBarOn() && !RotationService.isRunning()) {
            RotationService.setNotificationBarEnabled(this, true)
        }
    }

    private fun refresh(animate: Boolean) {
        val granted = hasOverlayPermission()
        val mode = RotationPrefs.load(this)
        // 方向也可能从悬浮球 / 通知条 / 磁贴改过来，那时界面不会被重建、onResume 不会再走一遍。
        // 界面若不跟着改请求，自己那条旧请求会把显示钉在原方向：真机实测「罗盘点自动」后
        // 模式已是跟随系统、屏却仍是横屏，要等下次 resume 才归位。这里补一次同步。
        syncRequestedOrientation()
        trackTransition(mode)
        val state = chipState(mode, granted)
        // 只有真的锁住了，才把卡片点亮；否则宁可留白，也不做“已生效”的假象
        val highlight = mode.isAuto || state == ChipState.LOCKED
        for ((cardMode, card) in cards) {
            card.setActive(cardMode == mode && highlight, animate)
        }

        // 缺权限时「未生效」不是终点：芯片直接变成入口，点它展开面板（面板第一行就是去授权）
        // 横屏没有这一行，以下全部走可空调用。
        val needsPermission = state == ChipState.PENDING && !granted
        binding.tvChip?.text = when {
            needsPermission ->
                getString(R.string.status_pending_no_permission, getString(mode.labelRes))

            state == ChipState.AUTO -> getString(R.string.status_auto)
            state == ChipState.LOCKED -> getString(R.string.status_locked, getString(mode.labelRes))
            state == ChipState.APPLYING ->
                getString(R.string.status_applying, getString(mode.labelRes))

            else -> getString(R.string.status_pending, getString(mode.labelRes))
        }
        binding.chipMode?.isClickable = needsPermission
        binding.chipMode?.contentDescription =
            if (needsPermission) getString(R.string.chip_permission_action) else null
        binding.tvChip?.setTextColor(
            getColor(
                when (state) {
                    ChipState.AUTO -> R.color.text_secondary
                    ChipState.APPLYING -> R.color.text_secondary
                    ChipState.LOCKED -> R.color.accent
                    ChipState.PENDING -> R.color.warn
                }
            )
        )
        if (lastState != state) {
            lastState = state
            updateChipDot(state)
        }

        // 菜单里「有事要处理」时，按钮上点一个小圆点，否则功能被收起来就等于被藏起来了
        val attention = !granted || (NotificationBarPrefs.isEnabled(this) && !notificationBarOn())
        binding.menuBadge?.visibility = if (attention) View.VISIBLE else View.GONE
        binding.btnMenu?.contentDescription = getString(
            if (attention) R.string.menu_open_attention else R.string.menu_open
        )

        sheet?.refresh()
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
        const val REQUEST_NOTIFICATIONS = 200
        const val ACTION_LAUNCHER_MODE = "com.screenrotator3.app.action.SET_MODE"
        const val EXTRA_LAUNCHER_MODE = "extra_launcher_mode"

        /**
         * 提交方向后的宽限时长：要盖住「服务起步 → 挂上 1×1 悬浮窗 → 系统旋转 → 界面重建」，
         * 超出这个窗口仍未锁定才判为未生效。真机实测整条链路在 200~500ms 内完成。
         */
        const val TRANSITION_GRACE_MS = 1200L
    }
}
