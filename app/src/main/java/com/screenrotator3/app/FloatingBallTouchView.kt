package com.screenrotator3.app

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * 悬浮球的透明触摸层，与绘制层 [FloatingBallView] 拆成两个窗口。
 *
 * 绘制窗口固定为面板大小的宿主矩形且不接收触摸，动画期间几何完全不变；
 * 本窗口只负责命中与手势，稳定态尺寸贴合可见内容（球 54dp / 面板 200dp），
 * 透明区域不会挡住下层应用。它不绘制任何像素，所以窗口位置/尺寸异步生效也没有视觉影响。
 */
class FloatingBallTouchView(context: Context) : View(context) {

    interface Callbacks {
        fun onTap()
        fun onDragBy(dx: Float, dy: Float)
        fun onDragEnd()
        fun onSelect(mode: RotationMode)
        fun onPressedChanged(mode: RotationMode?)
    }

    var callbacks: Callbacks? = null

    /** 触摸层当前按展开面板命中还是按收起小球命中。 */
    var panelMode: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            setPressedTarget(null)
        }

    /** 动画期间关闭输入：窗口可能还在，但事件被吞掉，避免误触发选择或拖动。 */
    var inputEnabled: Boolean = true

    private val buttonRadius = context.dp(24).toFloat()
    private val offset = context.dp(54).toFloat()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var dragging = false
    private var pressedTarget: RotationMode? = null

    private fun setPressedTarget(target: RotationMode?) {
        if (pressedTarget == target) return
        pressedTarget = target
        callbacks?.onPressedChanged(target)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!inputEnabled) return true
        if (!panelMode) {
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
                    if (dragging) callbacks?.onDragEnd() else callbacks?.onTap()
                }

                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) callbacks?.onDragEnd()
                }
            }
        } else {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> setPressedTarget(hitTest(event.x, event.y))

                MotionEvent.ACTION_MOVE -> setPressedTarget(hitTest(event.x, event.y))

                MotionEvent.ACTION_UP -> {
                    val target = hitTest(event.x, event.y)
                    if (target != null && target == pressedTarget) callbacks?.onSelect(target)
                    setPressedTarget(null)
                }

                MotionEvent.ACTION_CANCEL -> setPressedTarget(null)
            }
        }
        return true
    }

    /** 稳定展开态的命中判定：本窗口与 200dp 面板重合，几何与绘制层的 f = 1 一致。 */
    private fun hitTest(x: Float, y: Float): RotationMode? {
        val cx = width / 2f
        val cy = height / 2f
        val reach = buttonRadius * 1.2f
        if (hypot(x - cx, y - cy) <= reach) return RotationMode.AUTO
        var best: RotationMode? = null
        var bestDistance = Float.MAX_VALUE
        for (target in DIRECTIONAL) {
            val d = hypot(x - (cx + target.dx * offset), y - (cy + target.dy * offset))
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
