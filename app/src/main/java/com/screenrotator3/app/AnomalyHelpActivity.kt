package com.screenrotator3.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.ActivityAnomalyHelpBinding
import com.screenrotator3.app.databinding.ViewAnomalyCardHeaderBinding

/**
 * 「可能遇到的问题」页：集中解释所有「看起来像应用故障、其实不是本应用 Bug」的系统性异常。
 *
 * 目前收录四条：锁屏闲置后悬浮球点不动（系统省电策略冻结后台进程，HyperOS / MIUI 的 Greeze 实测）；
 * 关掉通知栏控制条后通知仍常驻（Android 前台服务必须挂通知）；
 * 「跟随全局」与「跟随系统」的区别（按应用规则里两个名字相近、效果不同的选项）；
 * 规则生效优先级（手动选择 > 按应用规则 > 自动触发 > 全局方向，
 * 含双触发同时成立时「充电时」优先、全局暂停期间各层不生效）。
 * 每条问题是一张可展开收起的卡片，默认收起，点标题区域展开/收起（标题区不设点击波纹背景）。
 * 标题区统一复用 view_anomaly_card_header.xml，文案与点击绑定由本类的 helpCards 列表驱动；
 * 以后遇到新的同类异常，在 activity_anomaly_help.xml 里按
 * 「<include> 标题区 → 展开区（现象 + 原因 + 解决方法）」追加一张卡片，
 * 在 strings 补文案，并在 helpCards 列表里追加一条即可，页面标题、引导语和底部按钮不需要改。
 *
 * 只在用户从「关于」弹窗的「可能遇到的问题」入口主动点进来时打开，不做检测、弹窗或自动跳转。
 */
class AnomalyHelpActivity : Activity() {

    private lateinit var binding: ActivityAnomalyHelpBinding
    private var helpCards: List<HelpCard> = emptyList()

    /** 一张可展开卡片：公共标题区 + 展开区正文 + 对应文案与状态保存 key。 */
    private data class HelpCard(
        val header: ViewAnomalyCardHeaderBinding,
        val body: View,
        val tagRes: Int,
        val titleRes: Int,
        val stateKey: String
    )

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

        // 路径文案里的应用名按当前渠道的 app_name 填入，避免各渠道/语言应用名不同时写死出错
        val appName = getString(R.string.app_name)
        binding.tvXiaomiPath.text = getString(R.string.anomaly_help_xiaomi_path, appName)
        binding.tvXiaomiAlt.text = getString(R.string.anomaly_help_xiaomi_alt, appName)
        binding.tvOtherPath.text = getString(R.string.anomaly_help_other_path, appName)

        helpCards = listOf(
            HelpCard(
                binding.cardFreezeHeader,
                binding.cardFreezeBody,
                R.string.anomaly_help_freeze_tag,
                R.string.anomaly_help_freeze_title,
                STATE_FREEZE_EXPANDED
            ),
            HelpCard(
                binding.cardNotificationHeader,
                binding.cardNotificationBody,
                R.string.anomaly_help_notification_tag,
                R.string.anomaly_help_notification_title,
                STATE_NOTIFICATION_EXPANDED
            ),
            HelpCard(
                binding.cardRuleModesHeader,
                binding.cardRuleModesBody,
                R.string.anomaly_help_rule_modes_tag,
                R.string.anomaly_help_rule_modes_title,
                STATE_RULE_MODES_EXPANDED
            ),
            HelpCard(
                binding.cardRulePriorityHeader,
                binding.cardRulePriorityBody,
                R.string.anomaly_help_rule_priority_tag,
                R.string.anomaly_help_rule_priority_title,
                STATE_RULE_PRIORITY_EXPANDED
            )
        )
        helpCards.forEach { card ->
            bindCard(card, savedInstanceState?.getBoolean(card.stateKey, false) ?: false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        helpCards.forEach { card ->
            outState.putBoolean(card.stateKey, card.body.visibility == View.VISIBLE)
        }
    }

    /** 绑定一张问题卡片：填入标题区文案，标题区域可点，展开/收起时同步更新箭头与无障碍状态。 */
    private fun bindCard(card: HelpCard, initiallyExpanded: Boolean) {
        card.header.tvTag.setText(card.tagRes)
        card.header.tvTitle.setText(card.titleRes)
        applyCardState(card, initiallyExpanded, animate = false)
        card.header.root.setOnClickListener {
            applyCardState(card, card.body.visibility != View.VISIBLE, animate = true)
        }
    }

    private fun applyCardState(card: HelpCard, expanded: Boolean, animate: Boolean) {
        card.body.visibility = if (expanded) View.VISIBLE else View.GONE
        val rotation = if (expanded) 90f else 0f
        if (animate) {
            card.header.ivChevron.animate().rotation(rotation).setDuration(180L).start()
        } else {
            card.header.ivChevron.rotation = rotation
        }
        val header = card.header.root
        header.contentDescription = getString(
            if (expanded) R.string.anomaly_help_collapse_desc else R.string.anomaly_help_expand_desc,
            getString(card.titleRes)
        )
        header.stateDescription = getString(
            if (expanded) R.string.anomaly_help_state_expanded
            else R.string.anomaly_help_state_collapsed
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
