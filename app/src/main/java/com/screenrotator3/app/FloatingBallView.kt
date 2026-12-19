package com.screenrotator3.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import kotlin.math.hypot
import kotlin.math.min

/**
 * 悬浮球本体：收起时是一个半透明小圆点，点开后原地展开成「罗盘式」五向控制盘。
 *
 * 方位与主界面方案 B 一致：
 * 上=竖屏，下=反向竖屏，左=横屏，右=反向横屏，中心=自动。
 * 圆心即「自动」，因为它是离开锁定的出口，顺手就能点到。
 *
 * 展开/收起由 [FloatingBallController] 的同一条动画驱动逻辑窗口矩形与 [fraction]；
 * 过渡期间窗口固定在包住起终点的宿主矩形内，只移动/绘制逻辑内容，避免逐帧重设窗口布局。
 */
class FloatingBallView(context: Context) : View(context) {

    interface Callbacks {
        fun onTap()
        fun onDragBy(dx: Float, dy: Float)
        fun onDragEnd()
        fun onSelect(mode: RotationMode)
    }

    var callbacks: Callbacks? = null
    var mode: RotationMode = RotationMode.AUTO
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val painter = GlyphPainter()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val accent = context.getColor(R.color.accent)
    private val ballRadius = context.dp(27).toFloat()
    private val buttonRadius = context.dp(24).toFloat()
    private val offset = context.dp(54).toFloat()
    private val panelInsetPx = context.dp(2).toFloat()
    private val strokeWidthPx = context.dp(1).toFloat()
    private val centerGlyphSizePx = context.dp(22).toFloat()
    private val directionGlyphSizePx = context.dp(21).toFloat()
    private val ringInsetPx = context.dp(4).toFloat()
    private val ringStrokeWidthPx = context.dp(2).toFloat()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    /** View 内的逻辑绘制矩形；size=0 时（首次布局前）使用 View 自身边界。 */
    private var visualOffsetX = 0
    private var visualOffsetY = 0
    private var visualSize = 0
    private var insetsObserver: ViewTreeObserver? = null

    /** 展开/收起过渡期间忽略手势，避免触摸到尚未到位的虚拟面板。 */
    private var panelTransitioning = false
    private var touchSequenceActive = false
    private var ignoreTouchSequence = false

    /** 让触摸区域跟随逻辑绘制窗口，而不是提前扩成整个静态宿主窗口。 */
    private val insetsListener = ViewTreeObserver.OnComputeInternalInsetsListener { insets ->
        val size = if (visualSize > 0) visualSize else min(width, height)
        insets.setTouchableInsets(ViewTreeObserver.InternalInsetsInfo.TOUCHABLE_INSETS_REGION)
        insets.touchableRegion.set(
            visualOffsetX,
            visualOffsetY,
            visualOffsetX + size,
            visualOffsetY + size
        )
    }

    /**
     * 展开进度：0 = 收起成球，1 = 完全展开。
     *
     * 由 [FloatingBallController] 逐帧写进来，和逻辑绘制矩形的缩放共用一条曲线；
     * 视图自己不再持有动画，避免两份进度各自跑偏。
     */
    var fraction: Float = 0f
        set(value) {
            val next = value.coerceIn(0f, 1f)
            if (field == next) return
            field = next
            invalidate()
        }

    /**
     * 更新窗口内的逻辑绘制矩形。面板过渡时，WindowManager 窗口保持静止，
     * 只在这个稳定窗口里平移绘制内容；这样无需每帧重设悬浮窗的 bounds。
     */
    fun setVisualFrame(offsetX: Int, offsetY: Int, size: Int, fraction: Float) {
        val nextFraction = fraction.coerceIn(0f, 1f)
        val frameChanged = visualOffsetX != offsetX || visualOffsetY != offsetY || visualSize != size
        if (!frameChanged && this.fraction == nextFraction) return

        visualOffsetX = offsetX
        visualOffsetY = offsetY
        visualSize = size
        if (this.fraction != nextFraction) this.fraction = nextFraction
        else invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val observer = viewTreeObserver
        if (observer.isAlive) observer.addOnComputeInternalInsetsListener(insetsListener)
        insetsObserver = observer
    }

    override fun onDetachedFromWindow() {
        insetsObserver?.let { observer ->
            if (observer.isAlive) observer.removeOnComputeInternalInsetsListener(insetsListener)
        }
        insetsObserver = null
        super.onDetachedFromWindow()
    }

    /**
     * 面板窗口在切换尺寸的短动画期间会覆盖最终区域；忽略这段时间的新手势。
     * 已经开始的手势也要等到 UP/CANCEL 才解除屏蔽，避免动画结束后收到半段事件。
     */
    fun setPanelTransitioning(value: Boolean) {
        if (panelTransitioning == value) return
        panelTransitioning = value
        if (value) {
            ignoreTouchSequence = touchSequenceActive
            pressed = null
            dragging = false
        }
    }

    /** 面板逻辑是否展开。与 [fraction] 分开；过渡期间的手势由 [panelTransitioning] 屏蔽。 */
    var expanded: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            pressed = null
            invalidate()
        }

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var dragging = false
    private var pressed: RotationMode? = null

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = if (visualSize > 0) visualSize else min(width, height)
        if (size <= 0) return

        val saveCount = canvas.save()
        canvas.translate(visualOffsetX.toFloat(), visualOffsetY.toFloat())
        drawContent(canvas, size.toFloat(), fraction)
        canvas.restoreToCount(saveCount)
    }

    private fun drawContent(canvas: Canvas, size: Float, f: Float) {
        val cx = size / 2f
        val cy = cx

        if (f > 0.02f) {
            val panelRadius = size / 2f - panelInsetPx
            bgPaint.color = Color.argb((0xE6 * f).toInt(), 0x17, 0x19, 0x20)
            canvas.drawCircle(cx, cy, panelRadius, bgPaint)
            strokePaint.color = Color.argb((0x24 * f).toInt(), 0xFF, 0xFF, 0xFF)
            strokePaint.strokeWidth = strokeWidthPx
            canvas.drawCircle(cx, cy, panelRadius, strokePaint)

            for (target in DIRECTIONAL) {
                val x = cx + target.dx * offset * f
                val y = cy + target.dy * offset * f
                drawButton(canvas, target.mode, x, y, f)
                pressed?.let { if (it == target.mode) drawRing(canvas, x, y, f) }
            }
        }

        // 中心球：收起时显示当前方向，展开后变形为「自动」按钮
        val centerMode = if (f > 0.15f) RotationMode.AUTO else mode
        val radius = ballRadius + (buttonRadius - ballRadius) * f
        val active = centerMode == this.mode
        if (active && f > 0.3f) {
            bgPaint.color = Color.argb((0xFF * f).toInt(), Color.red(accent), Color.green(accent), Color.blue(accent))
        } else {
            bgPaint.color = Color.argb(0xE6, 0x1A, 0x1D, 0x25)
        }
        canvas.drawCircle(cx, cy, radius, bgPaint)
        strokePaint.color = if (active) Color.argb((0x66 * f + 0x33).toInt(), 0xFF, 0xFF, 0xFF)
        else Color.argb(0x40, 0xFF, 0xFF, 0xFF)
        strokePaint.strokeWidth = strokeWidthPx
        canvas.drawCircle(cx, cy, radius, strokePaint)

        painter.draw(
            canvas, centerMode, cx, cy,
            centerGlyphSizePx * (0.85f + 0.15f * f),
            Color.WHITE,
            if (active && f > 0.3f) Color.WHITE else accent
        )

        if (pressed == RotationMode.AUTO) drawRing(canvas, cx, cy, f)
    }

    private fun drawButton(canvas: Canvas, mode: RotationMode, x: Float, y: Float, f: Float) {
        val active = mode == this.mode
        val radius = buttonRadius * (0.55f + 0.45f * f)
        bgPaint.color = if (active) {
            Color.argb((0xF2 * f).toInt(), Color.red(accent), Color.green(accent), Color.blue(accent))
        } else {
            Color.argb((0x22 * f).toInt(), 0xFF, 0xFF, 0xFF)
        }
        canvas.drawCircle(x, y, radius, bgPaint)
        painter.draw(
            canvas, mode, x, y,
            directionGlyphSizePx * (0.7f + 0.3f * f),
            Color.argb((0xE6 * f).toInt(), 0xFF, 0xFF, 0xFF),
            Color.argb((0xFF * f).toInt(), 0xFF, 0xFF, 0xFF)
        )
    }

    private fun drawRing(canvas: Canvas, x: Float, y: Float, f: Float) {
        strokePaint.color = Color.argb((0x99 * f).toInt(), 0xFF, 0xFF, 0xFF)
        strokePaint.strokeWidth = ringStrokeWidthPx
        canvas.drawCircle(x, y, (buttonRadius + ringInsetPx) * (0.55f + 0.45f * f), strokePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touchSequenceActive = true
            if (panelTransitioning) ignoreTouchSequence = true
        }
        if (panelTransitioning || ignoreTouchSequence) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                touchSequenceActive = false
                ignoreTouchSequence = false
            }
            return true
        }

        if (!expanded) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && hypot(dx, dy) > touchSlop) dragging = true
                    if (dragging) {
                        callbacks?.onDragBy(event.rawX - lastRawX, event.rawY - lastRawY)
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                    }
                }

                MotionEvent.ACTION_UP -> {
                    touchSequenceActive = false
                    if (dragging) callbacks?.onDragEnd() else callbacks?.onTap()
                }

                MotionEvent.ACTION_CANCEL -> {
                    touchSequenceActive = false
                    if (dragging) callbacks?.onDragEnd()
                }
            }
        } else {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressed = hitTest(event.x, event.y)
                    invalidate()
                }

                MotionEvent.ACTION_MOVE -> {
                    val current = hitTest(event.x, event.y)
                    if (current != pressed) {
                        pressed = current
                        invalidate()
                    }
                }

                MotionEvent.ACTION_UP -> {
                    touchSequenceActive = false
                    val target = hitTest(event.x, event.y)
                    if (target != null && target == pressed) callbacks?.onSelect(target)
                    pressed = null
                    invalidate()
                }

                MotionEvent.ACTION_CANCEL -> {
                    touchSequenceActive = false
                    pressed = null
                    invalidate()
                }
            }
        }
        return true
    }

    /**
     * 命中判定与稳定态的绘制几何一致：按钮半径和「离圆心多远」都随 [fraction] 缩放。
     * 展开/收起过渡期间由 [panelTransitioning] 屏蔽触摸，因此这里始终以真实 View 边界为基准。
     */
    private fun hitTest(x: Float, y: Float): RotationMode? {
        val cx = width / 2f
        val cy = height / 2f
        val f = fraction
        val reach = buttonRadius * (0.55f + 0.45f * f) * 1.2f
        if (hypot(x - cx, y - cy) <= reach) return RotationMode.AUTO
        val distance = offset * f
        var best: RotationMode? = null
        var bestDistance = Float.MAX_VALUE
        for (target in DIRECTIONAL) {
            val d = hypot(x - (cx + target.dx * distance), y - (cy + target.dy * distance))
            if (d <= reach && d < bestDistance) {
                best = target.mode
                bestDistance = d
            }
        }
        return best
    }

    private data class Target(val mode: RotationMode, val dx: Float, val dy: Float)

    private companion object {
        val DIRECTIONAL = listOf(
            Target(RotationMode.PORTRAIT, 0f, -1f),
            Target(RotationMode.REVERSE_PORTRAIT, 0f, 1f),
            Target(RotationMode.LANDSCAPE, -1f, 0f),
            Target(RotationMode.REVERSE_LANDSCAPE, 1f, 0f)
        )
    }
}
