package com.screenrotator3.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.screenrotator3.app.databinding.DialogSettingsSheetBinding

/**
 * 主界面唯一的「菜单」：贴底弹出的设置面板。
 *
 * 主界面只保留五个方向按钮，其余功能（权限、通知栏控制条、悬浮球、快捷设置磁贴、
 * 主题、语言）全部收进这里。面板是 [Dialog] 而不是全屏 Activity：
 * 它只服务主界面、不需要跨进程拉起，窗口本身就只有面板那么大，
 * 面板之外的点击由 WindowManager 判定为「窗口外」直接关闭，不必自己铺一层遮罩 View。
 *
 * 所有实际操作（开关、申请权限、跳系统设置、切主题）都交回 [Host] —— 那些逻辑本来就属于
 * MainActivity，面板只负责把它们摆出来并如实反映当前状态。
 */
class SettingsSheet(
    private val activity: Activity,
    private val host: Host
) {

    /** 面板需要的全部能力。全部由 MainActivity 实现，面板自身不持有任何业务状态。 */
    interface Host {
        fun hasOverlayPermission(): Boolean
        fun notificationBarOn(): Boolean
        fun notificationsAllowed(): Boolean
        fun canAskNotificationPermission(): Boolean
        fun setNotificationBarEnabled(enabled: Boolean)
        fun setBallEnabled(enabled: Boolean)
        fun requestAddTile()
        fun openNotificationSettings()
        fun openOverlaySettings()

        /** 面板打开/关闭。用来把悬浮球临时收起——球窗口会吃掉面板上的点击。 */
        fun onSheetVisibilityChanged(visible: Boolean)
        fun themeMode(): ThemeMode
        fun applyTheme(mode: ThemeMode)
        fun language(): AppLanguage
        fun applyLanguage(language: AppLanguage)
        fun openPrivacyPolicy()
    }

    private var dialog: Dialog? = null
    private var binding: DialogSettingsSheetBinding? = null
    private var dragAnimator: ValueAnimator? = null
    private var dragTracker: VelocityTracker? = null

    val isShowing: Boolean get() = dialog?.isShowing == true

    fun show() {
        if (isShowing) return

        val b = DialogSettingsSheetBinding.inflate(activity.layoutInflater)
        val d = Dialog(activity, R.style.Theme_ScreenRotator_Sheet).apply {
            setContentView(b.panel)
            setCanceledOnTouchOutside(true)
        }
        binding = b
        dialog = d

        d.setOnDismissListener {
            dragAnimator?.cancel()
            dragAnimator = null
            dragTracker?.recycle()
            dragTracker = null
            dialog = null
            binding = null
            host.onSheetVisibilityChanged(false)
        }

        bindRows(b)
        applyInsets(b.panel)
        d.show()

        d.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.42f)
            window.setGravity(Gravity.BOTTOM)
            window.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            // 自己吃系统栏：面板才能一直铺到屏幕下沿，圆角上沿才是「贴底」而不是「浮在中间」。
            // 被系统栏占掉的那几段高度由 applyInsets 里的 padding 补回来。
            // 用兼容入口统一处理透明系统栏、对比度纱罩、挖孔模式与旧版本回退。
            WindowCompat.enableEdgeToEdge(window)
            val night = (activity.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = !night
            controller.isAppearanceLightNavigationBars = !night
        }

        bindDragToDismiss(d, b)
        refresh()
        host.onSheetVisibilityChanged(true)
    }

    fun dismiss() {
        dragAnimator?.cancel()
        dragAnimator = null
        dialog?.dismiss()
    }

    /** 由主界面在状态变化后调用：开关与副标题必须跟着真实能力走，不能出现「开着却没生效」。 */
    fun refresh() {
        val b = binding ?: return
        b.cardPermission.visibility =
            if (host.hasOverlayPermission()) View.GONE else View.VISIBLE

        val barOn = host.notificationBarOn()
        b.rowNotification.useSwitch(barOn) { host.setNotificationBarEnabled(it) }
        b.rowNotification.setSubtitle(
            activity.getString(
                when {
                    barOn -> R.string.row_notification_sub
                    // 通知发不出去、系统也不肯再弹窗：只能由用户自己去设置里改
                    !host.notificationsAllowed() && !host.canAskNotificationPermission() ->
                        R.string.row_notification_sub_blocked

                    !host.notificationsAllowed() -> R.string.row_notification_sub_need_permission
                    else -> R.string.row_notification_sub_off
                }
            )
        )

        // 与通知栏控制条同一套算法：偏好开着但权限被收回，开关就显示「关」，
        // 不让界面上出现一个「开着却看不到球」的开关。
        b.rowBall.useSwitch(FloatingBallPrefs.isEnabled(activity) && host.hasOverlayPermission()) {
            host.setBallEnabled(it)
        }
        renderTheme(host.themeMode())
        renderLanguage(host.language())
    }

    private fun bindRows(b: DialogSettingsSheetBinding) {
        b.rowNotification.configure(
            R.drawable.ic_bell,
            activity.getString(R.string.row_notification_title),
            activity.getString(R.string.row_notification_sub_off)
        )
        b.rowBall.configure(
            R.drawable.ic_ball,
            activity.getString(R.string.row_ball_title),
            activity.getString(R.string.row_ball_sub)
        )
        b.rowTile.configure(
            R.drawable.ic_tile_grid,
            activity.getString(R.string.row_tile_title),
            activity.getString(R.string.row_tile_sub)
        )
        b.rowTile.useAction(activity.getString(R.string.row_tile_action)) { host.requestAddTile() }

        b.rowPrivacy.configure(
            R.drawable.ic_more,
            activity.getString(R.string.privacy_row_title),
            activity.getString(R.string.privacy_row_sub)
        )
        b.rowPrivacy.useAction(activity.getString(R.string.privacy_reopen)) {
            dismiss()
            host.openPrivacyPolicy()
        }

        b.tvVersion.text = activity.getString(R.string.version_label, appVersionName())

        b.btnGrant.setOnClickListener {
            host.openOverlaySettings()
            dismiss()
        }

        themeSegments(b).forEach { (view, mode) ->
            view.setOnClickListener {
                if (host.themeMode() == mode) return@setOnClickListener
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                host.applyTheme(mode)
            }
        }

        // 与主题完全同构：点已选中的那一段不做任何事，避免多余的 recreate 闪一下
        languageSegments(b).forEach { (view, language) ->
            view.setOnClickListener {
                if (host.language() == language) return@setOnClickListener
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                host.applyLanguage(language)
            }
        }
    }

    /** 从已安装包信息读取 versionName，与 build.gradle.kts 保持同一处来源。 */
    private fun appVersionName(): String = runCatching {
        val pm = activity.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(activity.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(activity.packageName, 0)
        }
        info.versionName.orEmpty()
    }.getOrDefault("")

    private fun themeSegments(
        b: DialogSettingsSheetBinding
    ): List<Pair<TextView, ThemeMode>> = listOf(
        b.segSystem to ThemeMode.SYSTEM,
        b.segLight to ThemeMode.LIGHT,
        b.segDark to ThemeMode.DARK
    )

    private fun languageSegments(
        b: DialogSettingsSheetBinding
    ): List<Pair<TextView, AppLanguage>> = listOf(
        b.segLangSystem to AppLanguage.SYSTEM,
        b.segLangEn to AppLanguage.ENGLISH,
        b.segLangZh to AppLanguage.CHINESE
    )

    /**
     * 选中段整块填充主题色，与方向卡片的选中态用同一套语言（不是描边、不是加粗）。
     * 外观与语言两排选择器共用这一份绘制。
     */
    private fun renderSegment(view: TextView, active: Boolean) {
        view.isSelected = active
        view.background = if (active) {
            ContextCompat.getDrawable(activity, R.drawable.bg_segment_active)
        } else {
            null
        }
        view.setTextColor(
            ContextCompat.getColor(
                activity,
                if (active) R.color.on_accent else R.color.text_secondary
            )
        )
    }

    private fun renderTheme(current: ThemeMode) {
        val b = binding ?: return
        themeSegments(b).forEach { (view, mode) -> renderSegment(view, mode == current) }
    }

    private fun renderLanguage(current: AppLanguage) {
        val b = binding ?: return
        languageSegments(b).forEach { (view, language) ->
            renderSegment(view, language == current)
        }
    }

    // ---------------------------------------------------------------- 下拉关闭

    /**
     * 顶部下拉 = 收回面板。横杠既然画成「能拖」的样子，就必须真的能拖。
     * 起手区是横杠加下面那 12dp 留白（[R.id.dragZone]），不再是标题文字。
     *
     * 面板是贴底 Dialog，窗口高度就是面板高度、下边界压在屏幕底部：
     * 挪窗口会被 WindowManager 夹回去（往下没反应、往上倒是能动），所以挪的是面板本身，
     * 位移同时带着遮罩一起变淡，松手时按距离或速度决定「滑出去」还是「弹回来」。
     */
    private fun bindDragToDismiss(d: Dialog, b: DialogSettingsSheetBinding) {
        val window = d.window ?: return
        val slop = ViewConfiguration.get(activity).scaledTouchSlop
        val dismissDistance = activity.dp(DISMISS_DP).toFloat()
        val dismissVelocity = activity.dp(DISMISS_VELOCITY_DP).toFloat()
        val tracker = VelocityTracker.obtain()
        dragTracker = tracker

        var downRawY = 0f
        var offset = 0f
        var dragging = false

        b.panel.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // 只有从顶部（横杠 + 留白）起手才算下拉，下面的滚动区域留给 ScrollView
                    if (ev.y > b.dragZone.bottom + activity.dp(10)) {
                        false
                    } else {
                        downRawY = ev.rawY
                        offset = 0f
                        dragging = false
                        tracker.clear()
                        tracker.addMovement(ev)
                        true
                    }
                }

                MotionEvent.ACTION_MOVE -> {
                    tracker.addMovement(ev)
                    val delta = ev.rawY - downRawY
                    if (!dragging) {
                        if (delta <= slop) return@setOnTouchListener true
                        // 手指真的开始下拉：停掉可能还在跑的复位动画，从当前位移接着走
                        dragAnimator?.cancel()
                        dragAnimator = null
                        dragging = true
                    }
                    offset = delta.coerceAtLeast(0f)
                    applyOffset(window, b.panel, offset)
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!dragging) return@setOnTouchListener true
                    tracker.addMovement(ev)
                    tracker.computeCurrentVelocity(1000)
                    val flung = tracker.yVelocity > dismissVelocity
                    val height = b.panel.height.toFloat()
                    if (offset > dismissDistance || flung) {
                        animateOffset(window, b.panel, offset, height, 170L) {
                            if (d.isShowing) d.dismiss()
                        }
                    } else {
                        animateOffset(window, b.panel, offset, 0f, 200L)
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) animateOffset(window, b.panel, offset, 0f, 200L)
                    true
                }

                else -> false
            }
        }
    }

    /**
     * 位移与遮罩同步：面板往下走多少，背景就亮回多少。
     *
     * 移动的是面板 View 的 translationY，不是窗口的 [WindowManager.LayoutParams.y]。
     * 窗口是 GRAVITY_BOTTOM 且高度只有面板那么高，下边界就压在屏幕底部：
     * 往下挪窗口会被 WindowManager 夹回原位（实测纹丝不动），往上倒是能挪——
     * 那正是「往下拖反而往上升」的由来。改挪面板，窗口不动，
     * 面板超出窗口下沿的部分被裁掉，裁掉的正好是屏幕外的部分，观感就是滑下去。
     */
    private fun applyOffset(window: Window, panel: View, offset: Float) {
        panel.translationY = offset
        val progress = if (panel.height > 0) (offset / panel.height).coerceIn(0f, 1f) else 0f
        val attrs = window.attributes
        attrs.dimAmount = DIM_AMOUNT * (1f - progress)
        window.attributes = attrs
    }

    private fun animateOffset(
        window: Window,
        panel: View,
        from: Float,
        to: Float,
        duration: Long,
        end: (() -> Unit)? = null
    ) {
        dragAnimator?.cancel()
        val animator = ValueAnimator.ofFloat(from, to).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator()
            addUpdateListener { applyOffset(window, panel, it.animatedValue as Float) }
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (dragAnimator === animator) dragAnimator = null
                if (!canceled) end?.invoke()
            }
        })
        dragAnimator = animator
        animator.start()
    }

    /**
     * 面板贴底，窗口又不吃系统栏：左右要给横屏的挖孔/导航栏让位，底部要给手势条让位。
     * 这些内边距加在 XML 里那层基础 padding 之上。
     */
    private fun applyInsets(panel: View) {
        val start = activity.dp(16)
        val top = activity.dp(10)
        val end = activity.dp(16)
        val bottom = activity.dp(14)
        ViewCompat.setOnApplyWindowInsetsListener(panel) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                start + bars.left,
                top,
                end + bars.right,
                bottom + bars.bottom
            )
            insets
        }
    }

    private companion object {
        /** 与主题里的 backgroundDimAmount 保持一致。 */
        const val DIM_AMOUNT = 0.42f

        /** 下拉超过这个距离就收回（dp）。 */
        const val DISMISS_DP = 72f

        /** 或者甩得够快也收回（dp/s），不必拖满距离。 */
        const val DISMISS_VELOCITY_DP = 900f
    }
}
