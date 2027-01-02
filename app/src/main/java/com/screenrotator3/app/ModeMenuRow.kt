package com.screenrotator3.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 磁贴悬浮窗里的一行方向选项。
 *
 * 与主界面 [ModeCardView] 表达同一件事：图标的朝向、摄像头锚点、选中配色一致，
 * 只是从「卡片」收窄成「列表行」——弹出窗要在半屏内放下五个选项，卡片网格太高。
 *
 * 选中态不是换一张静态图，而是三处同时变：整行底色染成主题色淡层、图标块填充主题色、
 * 文字转成主题色，默认右侧再补一个勾（可按调用方要求隐藏）。这样即使色觉不敏感，
 * 也能靠勾选标记确认当前方向。
 */
class ModeMenuRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val iconTile: FrameLayout
    private val glyph: RotationGlyphView
    private val followIcon: ImageView
    private val titleView: TextView
    private val subtitleView: TextView
    private val infoButton: ImageView
    private val checkView: ImageView
    private val tileDrawable = GradientDrawable()
    private var infoExpanded = false

    private val cAccent = context.getColor(R.color.accent)
    private val cOnAccent = context.getColor(R.color.on_accent)
    private val cTextPrimary = context.getColor(R.color.text_primary)
    private val cTextSecondary = context.getColor(R.color.text_secondary)
    private val cAccentSoft = context.getColor(R.color.accent_soft)

    var mode: RotationMode = RotationMode.AUTO
        private set

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(8), context.dp(8), context.dp(10), context.dp(8))
        minimumHeight = context.dp(58)
        isClickable = true
        isFocusable = true

        LayoutInflater.from(context).inflate(R.layout.view_mode_menu_row, this, true)

        iconTile = findViewById(R.id.iconTile)
        glyph = findViewById(R.id.glyph)
        followIcon = findViewById(R.id.ivFollowPrevious)
        titleView = findViewById(R.id.title)
        subtitleView = findViewById(R.id.subtitle)
        infoButton = findViewById(R.id.btnInfo)
        checkView = findViewById(R.id.check)

        // 点 ⓘ 只在名称下方原位展开/收起说明，不改变规则选中态
        infoButton.setOnClickListener { view ->
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            toggleInfo()
        }

        tileDrawable.shape = GradientDrawable.RECTANGLE
        tileDrawable.cornerRadius = context.dp(13).toFloat()
        iconTile.background = tileDrawable
    }

    /**
     * 横屏时的紧凑形态：压低行高、缩小图标块。
     *
     * 横屏可用高度只有 ~393dp，五行要全部露出就不能给每行太多纵向空间；
     * 行里本来只有图标和名称，收的只是留白，信息一点没丢。
     */
    fun useCompact(compact: Boolean) {
        minimumHeight = context.dp(if (compact) 48 else 58)
        val vertical = context.dp(if (compact) 5 else 8)
        setPadding(context.dp(8), vertical, context.dp(10), vertical)

        val tileSize = context.dp(if (compact) 34 else 38)
        val tileParams = iconTile.layoutParams
        tileParams.width = tileSize
        tileParams.height = tileSize
        iconTile.layoutParams = tileParams
    }

    /** 绑定方向与选中态；[active] 表示这一行就是当前规则选中的目标，[showCheck] 控制是否显示选中勾。 */
    fun bind(mode: RotationMode, active: Boolean, showCheck: Boolean = true) {
        this.mode = mode
        glyph.visibility = View.VISIBLE
        followIcon.visibility = View.GONE
        infoButton.visibility = View.GONE
        infoExpanded = false
        subtitleView.visibility = View.GONE
        glyph.mode = mode

        val label = context.getString(mode.labelRes)
        applySelection(active, label, showCheck)
        glyph.outlineColor = if (active) cOnAccent else cTextSecondary
        glyph.anchorColor = if (active) cOnAccent else cAccent
    }

    /** 绑定桌面专属的「跟随上个应用」行：图标为左手机、右侧箭头指向手机（原入机箭头图标左右镜像），标题旁显示 ⓘ 说明按钮。 */
    fun bindFollowPrevious(active: Boolean, showCheck: Boolean = true) {
        glyph.visibility = View.GONE
        followIcon.visibility = View.VISIBLE
        // 说明文字被全局开关隐藏时，只服务说明展开的 ⓘ 按钮也一并收起
        infoButton.visibility = if (DescriptionPrefs.isVisible(context)) View.VISIBLE else View.GONE
        infoExpanded = false
        subtitleView.text = context.getString(R.string.app_rules_mode_follow_previous_desc)
        subtitleView.visibility = View.GONE

        val label = context.getString(R.string.app_rules_mode_follow_previous)
        applySelection(active, label, showCheck)
        followIcon.imageTintList = ColorStateList.valueOf(if (active) cOnAccent else cTextSecondary)
    }

    /** 点 ⓘ：在标题下方原副标题位置直接展开说明；再点一次收起。 */
    private fun toggleInfo() {
        if (!DescriptionPrefs.isVisible(context)) return
        infoExpanded = !infoExpanded
        subtitleView.visibility = if (infoExpanded) View.VISIBLE else View.GONE
        updateInfoTint()
    }

    private fun updateInfoTint() {
        infoButton.imageTintList = ColorStateList.valueOf(
            if (isSelected || infoExpanded) cAccent else cTextSecondary
        )
    }

    private fun applySelection(active: Boolean, label: String, showCheck: Boolean) {
        this.isSelected = active
        titleView.text = label
        contentDescription = if (active) {
            context.getString(R.string.tile_menu_row_selected, label)
        } else {
            label
        }
        background = rowBackground(active)
        tileDrawable.setColor(if (active) cAccent else cAccentSoft)
        titleView.setTextColor(if (active) cAccent else cTextPrimary)
        checkView.visibility = if (active && showCheck) View.VISIBLE else View.GONE
        updateInfoTint()
    }

    /**
     * 行底色：未选中是纯水波纹（面板本身已有 surface 底），选中是一层主题色淡底 + 细描边。
     * 两种情况都套 RippleDrawable，保证选中行同样有按下的触感反馈。
     */
    private fun rowBackground(active: Boolean): RippleDrawable {
        val content = if (active) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = context.dp(16).toFloat()
                setColor(cAccentSoft)
                setStroke(
                    context.dp(1),
                    Color.argb(
                        0x59,
                        Color.red(cAccent),
                        Color.green(cAccent),
                        Color.blue(cAccent)
                    )
                )
            }
        } else {
            null
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(16).toFloat()
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(cAccentSoft), content, mask)
    }
}
