package com.screenrotator3.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.TouchDelegate
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import kotlin.math.roundToInt

/**
 * 「快捷入口」列表行：左侧图标块 + 标题/说明 + 右侧（开关 / 文字按钮 / 箭头）。
 * 三选一由 [useSwitch] / [useAction] / [useChevron] 决定。
 */
@SuppressLint("ClickableViewAccessibility")
class EntryRowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private lateinit var iconTile: FrameLayout
    private lateinit var iconView: ImageView
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var actionView: TextView
    private lateinit var chevronView: ImageView
    private lateinit var switchView: PillSwitch

    /** 上一次设置过的命中区：布局会频繁回调，矩形没变就不必重建 TouchDelegate。 */
    private var lastTouchRect: Rect? = null

    /** 当前标题：开关的无障碍描述跟着它走，切语言后不能还是旧文案。 */
    private var titleText: CharSequence = ""

    /** 开关是否已按真实状态初始化过：首次绑定直接就位，只有之后的动态变化才播动画。 */
    private var switchBound = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
        minimumHeight = context.dp(66)
        background = context.getDrawable(R.drawable.bg_row)

        LayoutInflater.from(context).inflate(R.layout.view_entry_row, this, true)

        iconTile = findViewById(R.id.iconTile)
        iconView = findViewById(R.id.icon)
        titleView = findViewById(R.id.title)
        subtitleView = findViewById(R.id.subtitle)
        actionView = findViewById(R.id.action)
        chevronView = findViewById(R.id.chevron)
        switchView = findViewById(R.id.switchWidget)
    }

    fun configure(@DrawableRes icon: Int, title: String, subtitle: String) {
        iconView.setImageResource(icon)
        titleView.text = title
        titleText = title
        subtitleView.text = subtitle
        applyDescriptionVisibility()
        // 标题会随语言变化，描述在这里就同步，别只在 useSwitch 里读一次快照
        switchView.contentDescription = title
    }

    /** 只换副标题：开关的状态说明会随权限、锁定状态变化。 */
    fun setSubtitle(subtitle: String) {
        subtitleView.text = subtitle
        applyDescriptionVisibility()
    }

    /**
     * 按「显示说明文字」全局开关显隐副标题：
     * 隐藏时整行略压低，避免只剩标题却占着带副标题的行高。
     */
    fun applyDescriptionVisibility() {
        val show = DescriptionPrefs.isVisible(context)
        subtitleView.visibility = if (show) View.VISIBLE else View.GONE
        minimumHeight = context.dp(if (show) MIN_HEIGHT_DP else COMPACT_HEIGHT_DP)
    }

    /** 右侧显示开关；开关本身负责触感与动画，整行点击不额外响应。 */
    fun useSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
        actionView.visibility = View.GONE
        chevronView.visibility = View.GONE
        switchView.visibility = View.VISIBLE
        if (switchBound) {
            switchView.checked = checked
        } else {
            switchBound = true
            // 面板重建后新开关默认是「关」，直接同步到真实状态，避免从左侧滑到右侧
            switchView.setCheckedImmediate(checked)
        }
        switchView.contentDescription = titleText
        switchView.onCheckedChange = onChange
        isClickable = false
    }

    fun useAction(text: String, onClick: () -> Unit) {
        switchView.visibility = View.GONE
        chevronView.visibility = View.GONE
        actionView.visibility = View.VISIBLE
        actionView.text = text
        actionView.setOnClickListener { onClick() }
    }

    fun useChevron(onClick: (() -> Unit)? = null) {
        switchView.visibility = View.GONE
        actionView.visibility = View.GONE
        chevronView.visibility = View.VISIBLE
        if (onClick != null) setOnClickListener { onClick() }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> animate()
                .scaleX(0.985f).scaleY(0.985f).setDuration(90).start()

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animate()
                .scaleX(1f).scaleY(1f).setDuration(200).start()
        }
        return super.onTouchEvent(event)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        updateSwitchTouchTarget()
    }

    /**
     * 把开关的命中区扩到 56×48dp，不改布局、也不让整行可点。
     *
     * 视觉上胶囊只有 46×26dp（按设计就该这么小），但手指没有这么准：真机实测离开关中心
     * 2px 就完全没反应，而 26dp 的高度比 Material 的 48dp 下限差得远。
     * 这里用 [TouchDelegate] 只做「透明放大」：绘制尺寸一点不变，多出来的命中区落在
     * 行内空白里（右 padding 与上下 20dp 的余量），不会盖住标题，也不会抢相邻行。
     */
    private fun updateSwitchTouchTarget() {
        if (switchView.visibility != View.VISIBLE) {
            lastTouchRect = null
            touchDelegate = null
            return
        }
        val hit = Rect()
        switchView.getHitRect(hit)
        if (hit.width() <= 0 || hit.height() <= 0) return

        val minW = context.dp(MIN_TOUCH_WIDTH_DP)
        val minH = context.dp(MIN_TOUCH_HEIGHT_DP)
        val enlarged = Rect(hit).apply {
            inset(
                -((minW - hit.width()) / 2f).roundToInt().coerceAtLeast(0),
                -((minH - hit.height()) / 2f).roundToInt().coerceAtLeast(0)
            )
        }
        // 命中区必须留在本行内，否则会把邻行的点击也吸过来
        enlarged.left = enlarged.left.coerceAtLeast(0)
        enlarged.top = enlarged.top.coerceAtLeast(0)
        enlarged.right = enlarged.right.coerceAtMost(width)
        enlarged.bottom = enlarged.bottom.coerceAtMost(height)

        if (enlarged == lastTouchRect) return
        lastTouchRect = enlarged
        touchDelegate = TouchDelegate(enlarged, switchView)
    }

    private companion object {
        /** 带副标题时的最小行高（dp）。 */
        const val MIN_HEIGHT_DP = 66

        /** 隐藏副标题后的紧凑行高（dp），仍高于开关 48dp 的命中下限。 */
        const val COMPACT_HEIGHT_DP = 54

        /** 命中区宽度（只比胶囊宽一圈，不至于碰到左侧标题） */
        const val MIN_TOUCH_WIDTH_DP = 56

        /** 命中区高度，取 Material 最小 48dp */
        const val MIN_TOUCH_HEIGHT_DP = 48
    }
}
