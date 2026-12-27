package com.screenrotator3.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.ImageView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.ActivityAnomalyHelpBinding

/**
 * 「可能遇到的问题」页：集中解释所有「看起来像应用故障、其实不是本应用 Bug」的系统性异常。
 *
 * 目前有三条异常/概念说明：锁屏闲置后悬浮球点不动（系统省电策略冻结后台进程，
 * HyperOS / MIUI 的 Greeze 实测）；关掉通知栏控制条后通知仍常驻（Android 前台服务必须挂通知）；
 * 「跟随全局」与「跟随系统」的区别（按应用规则里两个名字相近、效果不同的选项）。
 * 另有一条「生效优先级」说明：手动选择 > 按应用规则 > 自动触发 > 全局方向，
 * 以及双触发同时成立时「充电时」优先、全局暂停期间各层不生效。
 * 每条问题是一张可展开收起的卡片，默认收起，点标题区域展开/收起。
 * 以后遇到新的同类异常，在 [activity_anomaly_help] 的内容容器里按
 * 「标题区（标签 + 标题 + 箭头）→ 展开区（现象 + 原因 + 解决方法）」追加一张卡片，
 * 并在 strings 补文案、在 [bindCard] 里绑定点击即可。
 *
 * 只在用户从「关于」弹窗的「可能遇到的问题」入口主动点进来时打开，不做检测、弹窗或自动跳转。
 */
class AnomalyHelpActivity : Activity() {

    private lateinit var binding: ActivityAnomalyHelpBinding

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 与 MainActivity 同款：关闭三键导航栏对比度纱罩，系统栏透明交给主题与 insets
        window.isNavigationBarContrastEnforced = false

        binding = ActivityAnomalyHelpBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        binding.btnBack.setOnClickListener { closePage() }
        binding.btnDone.setOnClickListener { closePage() }

        bindCard(
            binding.cardFreezeHeader,
            binding.cardFreezeBody,
            binding.cardFreezeChevron,
            R.string.anomaly_help_freeze_title,
            savedInstanceState?.getBoolean(STATE_FREEZE_EXPANDED, false) ?: false
        )
        bindCard(
            binding.cardNotificationHeader,
            binding.cardNotificationBody,
            binding.cardNotificationChevron,
            R.string.anomaly_help_notification_title,
            savedInstanceState?.getBoolean(STATE_NOTIFICATION_EXPANDED, false) ?: false
        )
        bindCard(
            binding.cardRuleModesHeader,
            binding.cardRuleModesBody,
            binding.cardRuleModesChevron,
            R.string.anomaly_help_rule_modes_title,
            savedInstanceState?.getBoolean(STATE_RULE_MODES_EXPANDED, false) ?: false
        )
        bindCard(
            binding.cardRulePriorityHeader,
            binding.cardRulePriorityBody,
            binding.cardRulePriorityChevron,
            R.string.anomaly_help_rule_priority_title,
            savedInstanceState?.getBoolean(STATE_RULE_PRIORITY_EXPANDED, false) ?: false
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(
            STATE_FREEZE_EXPANDED,
            binding.cardFreezeBody.visibility == View.VISIBLE
        )
        outState.putBoolean(
            STATE_NOTIFICATION_EXPANDED,
            binding.cardNotificationBody.visibility == View.VISIBLE
        )
        outState.putBoolean(
            STATE_RULE_MODES_EXPANDED,
            binding.cardRuleModesBody.visibility == View.VISIBLE
        )
        outState.putBoolean(
            STATE_RULE_PRIORITY_EXPANDED,
            binding.cardRulePriorityBody.visibility == View.VISIBLE
        )
    }

    /** 绑定一张问题卡片：标题区域可点，展开/收起时同步更新箭头与无障碍描述。 */
    private fun bindCard(
        header: View,
        body: View,
        chevron: ImageView,
        titleRes: Int,
        initiallyExpanded: Boolean
    ) {
        applyCardState(header, body, chevron, titleRes, initiallyExpanded, animate = false)
        header.setOnClickListener {
            applyCardState(
                header,
                body,
                chevron,
                titleRes,
                body.visibility != View.VISIBLE,
                animate = true
            )
        }
    }

    private fun applyCardState(
        header: View,
        body: View,
        chevron: ImageView,
        titleRes: Int,
        expanded: Boolean,
        animate: Boolean
    ) {
        body.visibility = if (expanded) View.VISIBLE else View.GONE
        val rotation = if (expanded) 90f else 0f
        if (animate) {
            chevron.animate().rotation(rotation).setDuration(180L).start()
        } else {
            chevron.rotation = rotation
        }
        header.contentDescription = getString(
            if (expanded) R.string.anomaly_help_collapse_desc else R.string.anomaly_help_expand_desc,
            getString(titleRes)
        )
    }

    /**
     * 关闭说明页：这是独立 Activity，「知道了」与返回箭头、返回键都直接结束本页并回到主界面。
     * 主题没有自定义 Activity 动画，默认关闭过渡会拖在这页上让「知道了」显得点完要等一会儿；
     * 这里显式清掉关闭过渡，与弹窗 dismiss 一样即时收起。
     */
    private fun closePage() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        closePage()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateSystemBarAppearance()
    }

    override fun onPostResume() {
        super.onPostResume()
        if (window.decorView.isAttachedToWindow) updateSystemBarAppearance()
    }

    private fun applyInsets() {
        binding.root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    /** 状态栏 / 导航栏图标明暗跟随应用内主题，与主界面和其它弹窗保持同一套。 */
    private fun updateSystemBarAppearance() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
    }

    private companion object {
        const val STATE_FREEZE_EXPANDED = "freeze_expanded"
        const val STATE_NOTIFICATION_EXPANDED = "notification_expanded"
        const val STATE_RULE_MODES_EXPANDED = "rule_modes_expanded"
        const val STATE_RULE_PRIORITY_EXPANDED = "rule_priority_expanded"
    }
}
