package com.screenrotator3.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import com.screenrotator3.app.databinding.ViewSwipeUpGuideBubbleBinding
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 「从底部上滑呼出设置面板」的新手引导浮层。
 *
 * 直接盖在主界面内容之上（与 [SwipeUpScrollView] 同一坐标系），把**真实可上滑区域**
 * （[SwipeUpScrollView.bottomZoneTopY] 到视图底部）挖空高亮，并在里面循环播放：
 * 触摸圆点向上滑动 + 方向箭头 + 迷你设置面板随之抬起的演示动画；上方气泡解释用途。
 *
 * 交互设计：
 * - 引导层自身不拦截触摸，底部高亮区域**保持可直接上滑**：用户照演示一滑就能打开真正的设置面板，
 *   面板打开时由 [MainActivity] 收起本引导，教学与实践一次完成；
 * - 气泡与「知道了」按钮消费点击（关闭引导，且不会误触底下的方向卡片）；
 * - 系统动画关闭（animator_duration_scale = 0）时不跑无限循环动画，退化为静态示意帧。
 */
class SwipeUpGuideOverlay(
    context: Context,
    private val anchor: SwipeUpScrollView,
    private val onDismissed: () -> Unit
) : FrameLayout(context) {

    private val bubbleBinding: ViewSwipeUpGuideBubbleBinding

    private val density = resources.displayMetrics.density

    private val colorSurface = ContextCompat.getColor(context, R.color.surface)
    private val colorStroke = ContextCompat.getColor(context, R.color.stroke)
    private val colorAccent = ContextCompat.getColor(context, R.color.accent)
    private val colorAccentSoft = ContextCompat.getColor(context, R.color.accent_soft)
    private val colorSurfaceVariant = ContextCompat.getColor(context, R.color.surface_variant)
    private val colorHandle = ContextCompat.getColor(context, R.color.text_tertiary)

    /** 暗遮罩：与设置面板背景暗度同一量级，让底部高亮区成为视觉焦点。 */
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isNightMode()) 0x99000000.toInt() else 0x6B101218
    }

    private val scrimPath = Path().apply { fillType = Path.FillType.EVEN_ODD }
    private val cutoutRect = RectF()
    private val zoneRect = RectF()
    private val sheetRect = RectF()
    private val tempRect = RectF()
    private val bubbleRect = RectF()
    private val bubblePath = Path()
    private val chevronPath = Path()

    private val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colorSurface }
    private val accentSoftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colorAccentSoft }
    private val skeletonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colorSurfaceVariant }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }

    private var phase = STATIC_PHASE
    private var loopAnimator: ValueAnimator? = null
    private var dismissing = false

    private var bubbleWidth = 0
    private var bubbleHeight = 0

    private val permissionCard: android.view.View? = anchor.findViewById(R.id.cardPermission)
    private val tempLoc = IntArray(2)
    private val anchorLoc = IntArray(2)

    private val beakHalfWidth = dp(8f)
    private val beakHeight = dp(9f)
    private val bubbleCornerRadius = dp(22f)
    private val bubbleBeakGap = dp(10f)

    init {
        setWillNotDraw(false)
        // 自身不 clickable / 不 focusable：除气泡外的触摸都会穿透给底下的 SwipeUpScrollView
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false

        bubbleBinding = ViewSwipeUpGuideBubbleBinding.inflate(LayoutInflater.from(context))
        bubbleBinding.root.isClickable = true
        bubbleBinding.root.contentDescription = context.getString(R.string.swipe_guide_bubble_desc)
        bubbleBinding.root.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            dismiss()
        }
        bubbleBinding.btnGuideDismiss.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            dismiss()
        }
        addView(
            bubbleBinding.root,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    /** 气泡右上角不需要额外动效，直接整层淡入。 */
    fun show() {
        alpha = 0f
        animate().alpha(1f).setDuration(FADE_IN_MS).start()
    }

    /** 淡出并摘挂；重复调用安全。 */
    fun dismiss() {
        if (dismissing) return
        dismissing = true
        stopLoop()
        animate().cancel()
        animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction {
            detachSelf()
        }.start()
    }

    /** 界面销毁或重建内容时立即摘除，不依赖动画回调。 */
    fun dismissImmediately() {
        dismissing = true
        animate().cancel()
        stopLoop()
        detachSelf()
    }

    private fun detachSelf() {
        (parent as? ViewGroup)?.removeView(this)
        onDismissed()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startLoop()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    private fun startLoop() {
        stopLoop()
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        if (scale <= 0f) {
            phase = STATIC_PHASE
            invalidate()
            return
        }
        phase = 0f
        loopAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = LOOP_DURATION_MS
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopLoop() {
        loopAnimator?.cancel()
        loopAnimator = null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val margin16 = dp(16f).roundToInt()
        val margin40 = dp(40f).roundToInt()
        val desired = min(w - margin40, dp(360f).roundToInt())
            .coerceIn(min(w - margin16, dp(200f).roundToInt()), maxOf(w - margin16, 0))
            .coerceAtLeast(0)
        bubbleWidth = desired
        bubbleBinding.root.measure(
            MeasureSpec.makeMeasureSpec(bubbleWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        bubbleHeight = bubbleBinding.root.measuredHeight
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val zoneTop = currentZoneTop()
        val left = (width - bubbleWidth) / 2
        var bubbleBottom = (zoneTop - beakHeight - bubbleBeakGap).roundToInt()

        // 缺悬浮窗权限时主界面底部有权限提示横幅：气泡自动抬到横幅上方，不遮住横幅文字与按钮
        val card = permissionCard
        if (card != null && card.visibility == View.VISIBLE) {
            card.getLocationInWindow(tempLoc)
            anchor.getLocationInWindow(anchorLoc)
            val cardTopY = (tempLoc[1] - anchorLoc[1]).toFloat()
            val aboveCardBottom = (cardTopY - beakHeight - bubbleBeakGap - dp(2f)).roundToInt()
            if (aboveCardBottom - bubbleHeight > dp(8f)) {
                bubbleBottom = aboveCardBottom
            }
        }

        val top = (bubbleBottom - bubbleHeight).coerceAtLeast(dp(8f).roundToInt())
        bubbleBinding.root.layout(left, top, left + bubbleWidth, top + bubbleHeight)
        bubbleRect.set(left.toFloat(), top.toFloat(), (left + bubbleWidth).toFloat(), (top + bubbleHeight).toFloat())
    }

    private fun currentZoneTop(): Float = anchor.bottomZoneTopY().coerceIn(0f, height.toFloat())


    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0 || anchor.height <= 0) return
        val zoneTop = currentZoneTop()
        if (zoneTop <= dp(40f)) return
        val contentBottom = (anchor.height - anchor.paddingBottom).toFloat()

        drawScrimAndZone(canvas, zoneTop)
        val sheetTop = drawMiniSheet(canvas, zoneTop)
        drawZoneTopLine(canvas, zoneTop)
        drawFingerGesture(canvas, zoneTop, contentBottom, sheetTop)
        drawBubbleBackground(canvas)
    }

    private fun drawScrimAndZone(canvas: Canvas, zoneTop: Float) {
        scrimPath.reset()
        scrimPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        val marginOff = dp(24f)
        val cutoutRadius = dp(18f)
        cutoutRect.set(-marginOff, zoneTop, width + marginOff, height + marginOff)
        scrimPath.addRoundRect(cutoutRect, cutoutRadius, cutoutRadius, Path.Direction.CW)
        canvas.drawPath(scrimPath, scrimPaint)

        accentSoftPaint.color = withAlpha(colorAccentSoft, 1f)
        zoneRect.set(0f, zoneTop, width.toFloat(), height + marginOff)
        canvas.drawRoundRect(zoneRect, cutoutRadius, cutoutRadius, accentSoftPaint)
    }

    /** 演示面板最终露出屏幕下沿的高度：保证放下把手 + 一整行设置（含图标色块），同时在高热区里不喧宾夺主。 */
    private fun miniSheetVisibleHeight(zoneTop: Float): Float {
        val zoneH = (height - zoneTop).coerceAtLeast(0f)
        return min(dp(92f), zoneH * 0.38f)
    }

    /** 面板演示：设置面板从底部抬起一小段（横杠 + 首行图标与骨架），停一会儿再滑下去。返回当前顶边 y。 */
    private fun drawMiniSheet(canvas: Canvas, zoneTop: Float): Float {
        val sp = sheetProgress(phase)
        if (sp <= 0.01f) return height.toFloat()

        // 相对屏幕下沿露出固定高度（不依赖内容区 paddingBottom，避免导航栏内边距吃掉可见高度）
        val targetTop = height - miniSheetVisibleHeight(zoneTop)
        val sheetTop = height.toFloat() + (targetTop - height.toFloat()) * sp
        sheetRect.set(0f, sheetTop, width.toFloat(), height + dp(40f))

        canvas.drawRoundRect(sheetRect, dp(26f), dp(26f), surfacePaint)
        linePaint.color = colorStroke
        linePaint.strokeWidth = dp(1f)
        canvas.drawRoundRect(sheetRect, dp(26f), dp(26f), linePaint)

        val cx = width / 2f
        handlePaint.color = withAlpha(colorHandle, 0.45f)
        tempRect.set(cx - dp(18f), sheetTop + dp(8f), cx + dp(18f), sheetTop + dp(12f))
        canvas.drawRoundRect(tempRect, dp(2f), dp(2f), handlePaint)

        val rowTop = sheetTop + dp(22f)
        val rowBottom = min(height - dp(8f), sheetTop + dp(66f))
        if (rowBottom - rowTop > dp(10f)) {
            tempRect.set(dp(16f), rowTop, width - dp(16f), rowBottom)
            canvas.drawRoundRect(tempRect, dp(12f), dp(12f), skeletonPaint)
            // 模拟设置行左侧的图标色块，让「抬起来的是设置面板」一眼可辨
            val iconMargin = dp(10f)
            val iconBottom = min(rowBottom - iconMargin, rowTop + iconMargin + dp(20f))
            if (iconBottom - (rowTop + iconMargin) > dp(4f)) {
                tempRect.set(
                    dp(16f) + iconMargin,
                    rowTop + iconMargin,
                    dp(16f) + iconMargin + dp(20f),
                    iconBottom
                )
                canvas.drawRoundRect(tempRect, dp(6f), dp(6f), accentSoftPaint)
            }
        }
        return sheetTop
    }

    private fun drawZoneTopLine(canvas: Canvas, zoneTop: Float) {
        val pulse = (sin(phase * Math.PI.toFloat() * 4f - Math.PI.toFloat() / 2f) + 1f) / 2f
        linePaint.strokeWidth = dp(2f)
        linePaint.color = withAlpha(colorAccent, 0.65f + 0.35f * pulse)
        canvas.drawLine(0f, zoneTop, width.toFloat(), zoneTop, linePaint)

        linePaint.strokeWidth = dp(7f)
        linePaint.color = withAlpha(colorAccent, 0.10f + 0.08f * pulse)
        canvas.drawLine(0f, zoneTop, width.toFloat(), zoneTop, linePaint)
    }

    /** 上滑手势演示：触摸圆点沿底部热区上移，身后拖出轨迹、前方出现连续上箭头。 */
    private fun drawFingerGesture(canvas: Canvas, zoneTop: Float, contentBottom: Float, sheetTop: Float) {
        val fp = fingerAlpha(phase)
        if (fp <= 0.01f) return
        val progress = fingerProgress(phase)
        val cx = width / 2f
        val zoneH = (height - zoneTop).coerceAtLeast(0f)
        // 手势终点停在迷你面板上方，行程随热区高度伸缩（热区扩大到约四成屏幕后不再只贴着底边挪一小段）
        val endY = (height - miniSheetVisibleHeight(zoneTop) - dp(36f))
            .coerceAtLeast(zoneTop + dp(64f))
        val travel = min(dp(76f), (zoneH * 0.30f).coerceAtLeast(dp(40f)))
        val startY = (endY + travel).coerceAtMost(min(contentBottom - dp(16f), height - dp(24f)))
        val fingerY = startY + (endY - startY) * progress

        // 移动轨迹：整条路径位于演示面板之上，像手指把面板从底部带上来
        if (progress > 0.02f && startY > endY) {
            linePaint.strokeWidth = dp(4f)
            linePaint.color = withAlpha(colorAccent, 0.34f * fp)
            canvas.drawLine(cx, startY, cx, fingerY, linePaint)
        }

        // 圆点前上方的两枚上箭头，错峰明暗流动
        chevronPaint.strokeWidth = dp(2.4f)
        for (i in 0..1) {
            val wave = ((phase * 4f + i * 0.35f) % 1f)
            val alpha = (0.35f + 0.65f * sin(wave * Math.PI.toFloat())).coerceIn(0f, 1f) * fp
            val cy = fingerY - dp(11f + i * 10f)
            chevronPath.reset()
            chevronPath.moveTo(cx - dp(7f), cy + dp(4f))
            chevronPath.lineTo(cx, cy - dp(3f))
            chevronPath.lineTo(cx + dp(7f), cy + dp(4f))
            chevronPaint.color = withAlpha(colorAccent, alpha)
            canvas.drawPath(chevronPath, chevronPaint)
        }

        // 触摸圆点：外层浅主题色光晕 + 内层实心圆环（与系统「显示点按操作」指针同构）
        haloPaint.color = withAlpha(colorAccent, 0.16f * fp)
        canvas.drawCircle(cx, fingerY, dp(21f), haloPaint)
        dotFillPaint.color = withAlpha(colorSurface, fp)
        canvas.drawCircle(cx, fingerY, dp(11f), dotFillPaint)
        dotRingPaint.color = withAlpha(colorAccent, fp)
        canvas.drawCircle(cx, fingerY, dp(11f), dotRingPaint)
    }

    /** 圆角气泡 + 正下方居中尖角：合成一条闭合轮廓一次填充、一次描边，尖角与卡片无接缝。 */
    private fun drawBubbleBackground(canvas: Canvas) {
        if (bubbleRect.isEmpty) return
        val l = bubbleRect.left
        val t = bubbleRect.top
        val r = bubbleRect.right
        val b = bubbleRect.bottom
        val cr = bubbleCornerRadius
        val beakX = (width / 2f).coerceIn(l + cr + beakHalfWidth, r - cr - beakHalfWidth)
        val bw = beakHalfWidth
        val bh = beakHeight

        bubblePath.reset()
        bubblePath.moveTo(l + cr, t)
        bubblePath.lineTo(r - cr, t)
        bubblePath.arcTo(r - 2 * cr, t, r, t + 2 * cr, 270f, 90f, false)
        bubblePath.lineTo(r, b - cr)
        bubblePath.arcTo(r - 2 * cr, b - 2 * cr, r, b, 0f, 90f, false)
        bubblePath.lineTo(beakX + bw, b)
        bubblePath.lineTo(beakX, b + bh)
        bubblePath.lineTo(beakX - bw, b)
        bubblePath.lineTo(l + cr, b)
        bubblePath.arcTo(l, b - 2 * cr, l + 2 * cr, b, 90f, 90f, false)
        bubblePath.lineTo(l, t + cr)
        bubblePath.arcTo(l, t, l + 2 * cr, t + 2 * cr, 180f, 90f, false)
        bubblePath.close()

        canvas.drawPath(bubblePath, surfacePaint)
        linePaint.strokeWidth = dp(1f)
        linePaint.color = colorStroke
        canvas.drawPath(bubblePath, linePaint)
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private fun dp(v: Float): Float = v * density

    private fun withAlpha(color: Int, factor: Float): Int {
        val a = (Color.alpha(color) * factor.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    private fun smooth(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    private fun range(p: Float, from: Float, to: Float): Float = ((p - from) / (to - from)).coerceIn(0f, 1f)

    private fun fingerAlpha(p: Float): Float = when {
        p < 0.08f -> smooth(range(p, 0f, 0.08f))
        p <= 0.60f -> 1f
        p < 0.76f -> 1f - smooth(range(p, 0.60f, 0.76f))
        else -> 0f
    }

    private fun fingerProgress(p: Float): Float = when {
        p < 0.08f -> 0f
        p < 0.48f -> smooth(range(p, 0.08f, 0.48f))
        else -> 1f
    }

    private fun sheetProgress(p: Float): Float = when {
        p < 0.16f -> 0f
        p < 0.56f -> smooth(range(p, 0.16f, 0.56f))
        p < 0.74f -> 1f
        p < 0.96f -> 1f - smooth(range(p, 0.74f, 0.96f))
        else -> 0f
    }

    private companion object {
        const val LOOP_DURATION_MS = 2600L
        const val FADE_IN_MS = 220L
        const val FADE_OUT_MS = 160L

        /** 系统关闭动画时的静态示意相位：手指已上移到高位、迷你面板已抬起。 */
        const val STATIC_PHASE = 0.58f
    }
}
