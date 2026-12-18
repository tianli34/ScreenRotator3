package com.screenrotator3.app

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs

/**
 * 设置面板的根布局：整块面板都可以跟随手势上下移动，下拉到阈值或快速下甩即收起。
 *
 * 手势识别放在父级的拦截流程里，而不是只挂一层 OnTouchListener：
 * 面板里几乎都是可点控件（开关、整行、分段按钮），它们会先吃掉 ACTION_DOWN，
 * 父级的 OnTouchListener 收不到后续事件。这里在 [onInterceptTouchEvent] 里统一观察：
 * 轻点不抢（点击照常落到子控件）；只有明显的纵向拖动、且内部滚动区在这个方向已经
 * 没有可滚动的余量时才接管（滚动区到头后继续拖会无缝转为拖动面板），
 * 接管后子控件收到 CANCEL，不会误触发开关或按钮。
 */
class SheetPanelLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    /** 面板拖动回调，位移单位为 px。 */
    interface DragListener {
        fun onDragStart()

        /** [offset] 相对起拖位置：向下为正，向上为负（已经过向上限幅）。 */
        fun onDrag(offset: Float)

        /** 松手：[velocityY] 向下为正，单位 px/s。 */
        fun onDragEnd(offset: Float, velocityY: Float)
        fun onDragCancel(offset: Float)
    }

    var dragListener: DragListener? = null

    private var scrollView: ScrollView? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val maxUpOffset = context.dp(MAX_UP_DP).toFloat()

    // 速度用屏幕坐标采样后自己算最近一小段的平均速度：
    // 面板跟手后，事件坐标会被 translationY 反向抵消，VelocityTracker 取到的位移接近 0。
    private val samples = ArrayDeque<Sample>()

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var rawDeltaX = 0f
    private var rawDeltaY = 0f
    private var lastOffset = 0f
    private var dragging = false

    override fun onFinishInflate() {
        super.onFinishInflate()
        scrollView = findViewById(R.id.scroll)
    }

    /**
     * 滚动区一旦开始滚动就会请求父级不要抢事件；但我们要在它滚回顶部后继续接管下拉，
     * 所以不让子控件锁住父级拦截，始终由 [onInterceptTouchEvent] 按滚动位置自行判断。
     */
    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (dragListener == null) return super.onInterceptTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetGesture()
                activePointerId = ev.getPointerId(0)
                downX = ev.getRawX(0)
                downY = ev.getRawY(0)
                recordSample(ev.eventTime, downY)
            }

            MotionEvent.ACTION_POINTER_UP -> switchPointerBeforeDrag(ev)

            MotionEvent.ACTION_MOVE -> {
                if (dragging) return true
                val index = ev.findPointerIndex(activePointerId)
                if (index >= 0 && shouldStartDrag(ev, index)) {
                    startDragging(ev, index)
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resetGesture()
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (dragListener == null) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetGesture()
                activePointerId = ev.getPointerId(0)
                downX = ev.getRawX(0)
                downY = ev.getRawY(0)
                recordSample(ev.eventTime, downY)
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                switchPointerDuringDrag(ev)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val index = ev.findPointerIndex(activePointerId)
                if (index < 0) return true
                if (!dragging) {
                    if (shouldStartDrag(ev, index)) {
                        startDragging(ev, index)
                    } else {
                        recordSample(ev.eventTime, ev.getRawY(index))
                        return true
                    }
                }
                val x = ev.getRawX(index)
                val y = ev.getRawY(index)
                rawDeltaX = x - downX
                rawDeltaY = y - downY
                recordSample(ev.eventTime, y)
                val offset = followOffset(rawDeltaY)
                lastOffset = offset
                dragListener?.onDrag(offset)
                return true
            }

            MotionEvent.ACTION_UP -> {
                val index = ev.findPointerIndex(activePointerId)
                val listener = dragListener
                if (dragging) {
                    val y = if (index >= 0) ev.getRawY(index) else downY + rawDeltaY
                    if (index >= 0) {
                        rawDeltaX = ev.getRawX(index) - downX
                        rawDeltaY = y - downY
                    }
                    val offset = followOffset(rawDeltaY)
                    val velocity = computeVelocityY(ev.eventTime, y)
                    resetGesture()
                    listener?.onDragEnd(offset, velocity)
                } else {
                    if (index >= 0) performClick()
                    resetGesture()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                val listener = dragListener
                if (dragging) {
                    val offset = lastOffset
                    resetGesture()
                    listener?.onDragCancel(offset)
                } else {
                    resetGesture()
                }
                return true
            }

            else -> return true
        }
    }

    /**
     * 纵向拖动超过阈值、横向不占主导，且滚动区在拖动方向上已经滚到头（或内容根本不需要滚动）时接管。
     * 手指向下 = 内容向上滚（direction = -1）；手指向上 = 内容向下滚（direction = 1）。
     */
    private fun shouldStartDrag(ev: MotionEvent, index: Int): Boolean {
        val dx = ev.getRawX(index) - downX
        val dy = ev.getRawY(index) - downY
        if (dy > -touchSlop && dy < touchSlop) return false
        if (abs(dy) <= abs(dx)) return false
        val direction = if (dy > 0f) -1 else 1
        val scrollHasRoom = scrollView?.canScrollVertically(direction) == true
        return !scrollHasRoom
    }

    private fun startDragging(ev: MotionEvent, index: Int) {
        dragging = true
        activePointerId = ev.getPointerId(index)
        // 位移从接管这一刻重新起算：滚动区滚到顶后继续下拉，不会把前面滚动的那段跳成面板位移
        downX = ev.getRawX(index)
        downY = ev.getRawY(index)
        rawDeltaX = 0f
        rawDeltaY = 0f
        lastOffset = 0f
        samples.clear()
        recordSample(ev.eventTime, downY)
        dragListener?.onDragStart()
    }

    /** 向下 1:1 跟手；向上同样跟手，但最多抬到顶部预留的空白（再往上会被窗口裁掉）。 */
    private fun followOffset(rawDeltaY: Float): Float =
        if (rawDeltaY >= 0f) rawDeltaY else rawDeltaY.coerceAtLeast(-maxUpOffset)

    private fun resetGesture() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        dragging = false
        rawDeltaX = 0f
        rawDeltaY = 0f
        lastOffset = 0f
        samples.clear()
    }

    private fun recordSample(time: Long, y: Float) {
        samples.addLast(Sample(time, y))
        while (samples.size > 1 && time - samples.first().time > VELOCITY_WINDOW_MS) {
            samples.removeFirst()
        }
    }

    private fun computeVelocityY(upTime: Long, upY: Float): Float {
        while (samples.size > 1 && upTime - samples.first().time > VELOCITY_WINDOW_MS) {
            samples.removeFirst()
        }
        val first = samples.firstOrNull() ?: return 0f
        val dt = upTime - first.time
        if (dt <= 0L) return 0f
        return (upY - first.y) / dt * 1000f
    }

    private fun switchPointerBeforeDrag(ev: MotionEvent) {
        val upIndex = ev.actionIndex
        if (ev.getPointerId(upIndex) != activePointerId) return
        val newIndex = firstIndexOtherThan(ev, upIndex)
        if (newIndex < 0) {
            resetGesture()
            return
        }
        activePointerId = ev.getPointerId(newIndex)
        downX = ev.getRawX(newIndex)
        downY = ev.getRawY(newIndex)
        rawDeltaX = 0f
        rawDeltaY = 0f
        samples.clear()
        recordSample(ev.eventTime, downY)
    }

    private fun switchPointerDuringDrag(ev: MotionEvent) {
        val upIndex = ev.actionIndex
        if (ev.getPointerId(upIndex) != activePointerId) return
        val newIndex = firstIndexOtherThan(ev, upIndex)
        if (newIndex < 0) return
        // 换手指时不改变已经产生的位移，避免面板跳一下
        val newRawX = ev.getRawX(newIndex)
        val newRawY = ev.getRawY(newIndex)
        downX = newRawX - rawDeltaX
        downY = newRawY - rawDeltaY
        activePointerId = ev.getPointerId(newIndex)
        samples.clear()
        recordSample(ev.eventTime, newRawY)
    }

    private fun firstIndexOtherThan(ev: MotionEvent, skipped: Int): Int {
        for (i in 0 until ev.pointerCount) {
            if (i != skipped) return i
        }
        return -1
    }

    private data class Sample(val time: Long, val y: Float)

    companion object {
        /** 面板向上拖时最多能抬多高（dp）；对话框内容顶部预留同样高度的透明空白，避免被窗口裁切。 */
        const val MAX_UP_DP = 64f

        /** 计算松手速度时只看最后这段时间内的采样（ms）。 */
        private const val VELOCITY_WINDOW_MS = 100L
    }
}
