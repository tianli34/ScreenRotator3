package com.screenrotator3.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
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
 * 主题、语言、关于与版本号）全部收进这里。面板是 [Dialog] 而不是全屏 Activity：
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

        /** 打开「关于」弹窗（应用名、版本号、隐私政策入口）。 */
        fun openAbout()
    }

    private var dialog: Dialog? = null
    private var binding: DialogSettingsSheetBinding? = null
    private var dragAnimator: ValueAnimator? = null
    private var dragBaseOffset = 0f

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
            binding?.panel?.dragListener = null
            dialog = null
            binding = null
            host.onSheetVisibilityChanged(false)
        }

        bindRows(b)
        applyInsets(b.panel)
        d.show()

        d.window?.let { window -> applyWindowAppearance(window) }

        bindDragToDismiss(d, b)
        refresh()
        host.onSheetVisibilityChanged(true)
    }

    /**
     * 主题或语言切换后就地换掉面板内容。
     *
     * 不 dismiss / 不重新 show：同一个 Dialog 窗口一直留在屏幕上，不播退场与入场动画，
     * 只是按新的资源把内容重新 inflate 一遍并绑定好。滚动位置也会还原，
     * 观感上就是面板原地换了配色 / 文案。
     */
    fun rebuild() {
        val d = dialog ?: return
        if (!d.isShowing) return
        dragAnimator?.cancel()
        dragAnimator = null

        val old = binding
        val scrollY = old?.scroll?.scrollY ?: 0
        old?.panel?.dragListener = null

        val b = DialogSettingsSheetBinding.inflate(activity.layoutInflater)
        d.setContentView(b.panel)
        binding = b

        bindRows(b)
        applyInsets(b.panel)
        d.window?.let { window -> applyWindowAppearance(window) }
        bindDragToDismiss(d, b)
        refresh()

        if (scrollY > 0) {
            b.scroll.post { if (binding === b) b.scroll.scrollTo(0, scrollY) }
        }
    }

    /**
     * 面板窗口的外观：透明背景、暗遮罩、贴底、吃系统栏，并按当前主题同步系统栏图标明暗。
     * show 与 [rebuild] 共用，切主题后图标明暗才能跟着翻转。
     */
    private fun applyWindowAppearance(window: Window) {
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(DIM_AMOUNT)
        window.setGravity(Gravity.BOTTOM)
        window.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT
        )
        // 自己吃系统栏：面板才能一直铺到屏幕下沿，圆角上沿才是「贴底」而不是「浮在中间」。
        // 被系统栏占掉的那几段高度由 applyInsets 里的 padding 补回来。
        // 不调 WindowCompat.enableEdgeToEdge：其内部会调用 API 35 已弃用的系统栏取色方法；
        // Android 15+ 由系统强制无边框，Android 12–14 走主题的透明栏色（见 themes.xml）。
        val night = (activity.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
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

        // 纯文本按钮「关于」：灰色带下划线，打开弹窗后才给版本号与隐私政策入口
        b.btnAbout.paintFlags = b.btnAbout.paintFlags or Paint.UNDERLINE_TEXT_FLAG
        b.btnAbout.setOnClickListener {
            dismiss()
            host.openAbout()
        }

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

        // 与主题完全同构：点已选中的那一段不做任何事，避免多余的重建闪一下
        languageSegments(b).forEach { (view, language) ->
            view.setOnClickListener {
                if (host.language() == language) return@setOnClickListener
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                host.applyLanguage(language)
            }
        }
    }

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

    // ---------------------------------------------------------------- 手势关闭

    /**
     * 整块面板任意位置都可以向下跟随手势拖动；下拉超过距离阈值（或向下甩得够快）即收起。
     * 面板贴底、内容已经完整展开，因此向上拖动不会被拦截，也不会把面板抬离屏幕底部；
     * 手势判定由 [SheetPanelLayout] 完成，这里只负责把位移画出来、松手后决定滑出还是弹回。
     *
     * 面板是贴底 Dialog，窗口高度就是面板高度、下边界压在屏幕底部：
     * 挪窗口会被 WindowManager 夹回去（往下没反应、往上倒是能动），所以挪的是面板本身，
     * 位移同时带着遮罩一起变淡，松手时按距离或速度决定「滑出去」还是「弹回来」。
     */
    private fun bindDragToDismiss(d: Dialog, b: DialogSettingsSheetBinding) {
        val window = d.window ?: return
        val dismissDistance = activity.dp(DISMISS_DP).toFloat()
        val dismissVelocity = activity.dp(DISMISS_VELOCITY_DP).toFloat()

        b.panel.dragListener = object : SheetPanelLayout.DragListener {
            override fun onDragStart() {
                // 停掉可能还在跑的复位/收起动画，从面板当前所在位置接着跟手
                dragAnimator?.cancel()
                dragAnimator = null
                dragBaseOffset = b.panel.translationY
            }

            override fun onDrag(offset: Float) {
                applyOffset(window, b.panel, dragBaseOffset + offset)
            }

            override fun onDragEnd(offset: Float, velocityY: Float) {
                val total = dragBaseOffset + offset
                val height = b.panel.height.toFloat()
                val flungDown = total > 0f && velocityY > dismissVelocity
                if (total > dismissDistance || flungDown) {
                    animateOffset(window, b.panel, total, height, 170L) {
                        if (d.isShowing) d.dismiss()
                    }
                } else {
                    animateOffset(window, b.panel, total, 0f, 200L)
                }
            }

            override fun onDragCancel(offset: Float) {
                animateOffset(window, b.panel, dragBaseOffset + offset, 0f, 200L)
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
