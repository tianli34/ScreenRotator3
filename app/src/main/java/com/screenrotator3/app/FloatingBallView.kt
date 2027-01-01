package com.screenrotator3.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * 悬浮球视图：同时负责绘制与触摸。
 *
 * 同一种 View 承担两个稳定态窗口：
 * - 收起态：54dp 小球窗口，内容居中绘制、整窗接收点按与拖动；
 * - 展开态：200dp 面板窗口，展开/收起动画期间窗口几何固定不动，只改 [setContent]
 *   的内容矩形与 [fraction]，所以不受 WindowManager 异步应用窗口位置/尺寸的影响。
 *
 * 两个窗口都不使用 FLAG_NOT_TOUCHABLE：Android 12+ 对带该标志的悬浮窗会强制把
 * 窗口 alpha 压到 0.8（触摸穿透的遮挡上限），整颗球会被系统淡化；改成窗口本身可触摸、
 * 稳定态尺寸贴合可见内容来避免挡住下层，动画期间由 [inputEnabled] 吞掉输入。
 */
class FloatingBallView(context: Context) : View(context) {

    interface Callbacks {
        fun onTap()
        fun onDragBy(dx: Float, dy: Float)
        fun onDragEnd()
        fun onSelect(mode: RotationMode)

        /** 收起态长按小球（未拖动、按满系统长按时长）：用于直接关闭悬浮球。 */
        fun onLongPress()
    }

    var callbacks: Callbacks? = null

    var mode: RotationMode = RotationMode.AUTO
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** 全局暂停时收起态中心显示暂停标记，且不点亮任何方向。 */
    var paused: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** 面板逻辑是否展开（决定触摸按小球还是按面板命中）。 */
    var expanded: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            pressed = null
            removeCallbacks(longPressRunnable)
            longPressFired = false
            invalidate()
        }

    /** 动画 / 窗口切换期间关闭输入：事件被吞掉，不触发点按、拖动或选择。 */
    var inputEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                pressed = null
                dragging = false
                removeCallbacks(longPressRunnable)
                longPressFired = false
            }
        }

    /** 本视图完成一次绘制后回调（一次性），用于等新窗口真的出图后再隐藏旧窗口。 */
    var onDrawn: (() -> Unit)? = null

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

    /** 内容矩形相对本窗口左上角的偏移（面板动画期间球心在宿主窗口内移动）。 */
    private var contentX = 0f
    private var contentY = 0f

    /** 逻辑绘制边长；0 时（尚未初始化）不绘制。 */
    private var contentSize = 0

    /** 展开进度：0 = 收起成球，1 = 完全展开。由控制器与内容矩形共用同一条曲线推进。 */
    var fraction: Float = 0f
        private set

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var dragging = false
    private var pressed: RotationMode? = null
    private var longPressFired = false

    /** 收起态按住不动达到系统长按时长：触发长按回调，随后这次手势不再当成点按。 */
    private val longPressRunnable = Runnable {
        if (!inputEnabled || expanded || dragging) return@Runnable
        longPressFired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        callbacks?.onLongPress()
    }

    /** 更新内容矩形（相对窗口左上角的偏移与边长）和展开进度。 */
    fun setContent(x: Int, y: Int, size: Int, fraction: Float) {
        val fx = x.toFloat()
        val fy = y.toFloat()
        val nextFraction = fraction.coerceIn(0f, 1f)
        if (contentX == fx && contentY == fy && contentSize == size && this.fraction == nextFraction) return
        contentX = fx
        contentY = fy
        contentSize = size
        this.fraction = nextFraction
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        pressed = null
        dragging = false
        longPressFired = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = contentSize
        if (size > 0) {
            val save = canvas.save()
            canvas.translate(contentX, contentY)
            drawContent(canvas, size.toFloat(), fraction)
            canvas.restoreToCount(save)
        }
        onDrawn?.let { it() }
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

        // 中心球：收起时显示当前方向（暂停时显示暂停标记），展开后变形为「自动」按钮
        val centerMode = if (f > 0.15f) RotationMode.AUTO else mode
        val radius = ballRadius + (buttonRadius - ballRadius) * f
        val active = !paused && centerMode == this.mode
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

        if (paused && f <= 0.15f) {
            drawPausedGlyph(canvas, cx, cy, centerGlyphSizePx * 0.85f)
        } else {
            painter.draw(
                canvas, centerMode, cx, cy,
                centerGlyphSizePx * (0.85f + 0.15f * f),
                Color.WHITE,
                if (active && f > 0.3f) Color.WHITE else accent
            )
        }

        if (pressed == RotationMode.AUTO) drawRing(canvas, cx, cy, f)
    }

    /** 暂停标记：与暂停/恢复矢量图标一致的「两条竖杠」。 */
    private fun drawPausedGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        bgPaint.color = Color.WHITE
        val barWidth = size * 0.22f
        val barHeight = size * 0.78f
        val gap = size * 0.20f
        val radius = barWidth / 2f
        val left = cx - gap / 2f - barWidth
        val right = cx + gap / 2f
        val top = cy - barHeight / 2f
        canvas.drawRoundRect(left, top, left + barWidth, top + barHeight, radius, radius, bgPaint)
        canvas.drawRoundRect(right, top, right + barWidth, top + barHeight, radius, radius, bgPaint)
    }

    private fun drawButton(canvas: Canvas, mode: RotationMode, x: Float, y: Float, f: Float) {
        val active = !paused && mode == this.mode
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
        if (!inputEnabled) return true
        if (!expanded) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                    longPressFired = false
                    removeCallbacks(longPressRunnable)
                    postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                }

                MotionEvent.ACTION_MOVE -> {
                    if (longPressFired) return true
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && hypot(dx, dy) > touchSlop) {
                        // 手指开始拖动：取消长按判定，否则拖到一半会被当成「长按关闭」
                        dragging = true
                        removeCallbacks(longPressRunnable)
                    }
                    if (dragging) {
                        callbacks?.onDragBy(event.rawX - lastRawX, event.rawY - lastRawY)
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                    }
                }

                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPressRunnable)
                    if (longPressFired) {
                        longPressFired = false
                    } else if (dragging) {
                        callbacks?.onDragEnd()
                    } else {
                        callbacks?.onTap()
                    }
                }

                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPressRunnable)
                    longPressFired = false
                    if (dragging) callbacks?.onDragEnd()
                }
            }
        } else {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> setPressed(hitTest(event.x, event.y))

                MotionEvent.ACTION_MOVE -> setPressed(hitTest(event.x, event.y))

                MotionEvent.ACTION_UP -> {
                    val target = hitTest(event.x, event.y)
                    if (target != null && target == pressed) {
                        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        callbacks?.onSelect(target)
                    }
                    setPressed(null)
                }

                MotionEvent.ACTION_CANCEL -> setPressed(null)
            }
        }
        return true
    }

    private fun setPressed(target: RotationMode?) {
        if (pressed == target) return
        pressed = target
        invalidate()
    }

    /** 命中判定与绘制几何一致：按钮半径和「离圆心多远」都随 [fraction] 缩放。 */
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
