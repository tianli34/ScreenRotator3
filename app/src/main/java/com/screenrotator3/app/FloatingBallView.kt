package com.screenrotator3.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * 悬浮球绘制层：收起时是一个半透明小圆点，点开后原地展开成「罗盘式」五向控制盘。
 *
 * 方位与主界面方案 B 一致：
 * 上=竖屏，下=反向竖屏，左=横屏，右=反向横屏，中心=自动。
 * 圆心即「自动」，因为它是离开锁定的出口，顺手就能点到。
 *
 * 绘制窗口是一个固定不动的宿主矩形（面板大小），展开/收起动画只改这里的
 * 内容矩形（[setContent] 的偏移与边长）和 [fraction]，窗口本身不在动画中重新布局，
 * 因此不受 WindowManager 异步应用窗口位置/尺寸的影响，不会出现
 * 「窗口还没追上、内容先画到旧窗口左上角」的回落。触摸命中由 [FloatingBallTouchView] 负责。
 */
class FloatingBallView(context: Context) : View(context) {

    var mode: RotationMode = RotationMode.AUTO
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** 当前按下的按钮（画按下环）；触摸层通过回调同步进来。 */
    var pressedMode: RotationMode? = null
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

    /** 内容矩形相对本窗口左上角的偏移。 */
    private var contentX = 0f
    private var contentY = 0f

    /** 逻辑绘制边长；0 时（尚未初始化）不绘制。 */
    private var contentSize = 0

    /** 展开进度：0 = 收起成球，1 = 完全展开。由控制器与内容矩形共用同一条曲线推进。 */
    var fraction: Float = 0f
        private set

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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = contentSize
        if (size <= 0) return
        val save = canvas.save()
        canvas.translate(contentX, contentY)
        drawContent(canvas, size.toFloat(), fraction)
        canvas.restoreToCount(save)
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
                pressedMode?.let { if (it == target.mode) drawRing(canvas, x, y, f) }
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

        if (pressedMode == RotationMode.AUTO) drawRing(canvas, cx, cy, f)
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
