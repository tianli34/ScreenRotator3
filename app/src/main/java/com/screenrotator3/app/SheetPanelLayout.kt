package com.screenrotator3.app

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs

/**
 * 设置面板的根布局：整块面板都可以向下跟手拖动，下拉到阈值或快速下甩即收起。
 *
 * 面板贴底且内容已经完整展开，所以只允许向下拖动，向上拖动不会把面板抬离屏幕底部；
 * 向上的手势完整留给内部滚动区滚动内容。
 *
 * 手势识别放在父级的拦截流程里，而不是只挂一层 OnTouchListener：
 * 面板里几乎都是可点控件（开关、整行、分段按钮），它们会先吃掉 ACTION_DOWN，
 * 父级的 OnTouchListener 收不到后续事件。这里在 [onInterceptTouchEvent] 里统一观察：
 * 轻点不抢（点击照常落到子控件）；只有明显的向下拖动、且内部滚动区已经滚到顶部时
 * 才接管（滚动区滚到顶后继续下拉会无缝转为拖动面板），接管后子控件收到 CANCEL，
 * 不会误触发开关或按钮。
 */
class SheetPanelLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    /** 面板拖动回调，位移单位为 px。 */
    interface DragListener {
        fun onDragStart()

        /** 相对起拖位置的向下位移，非负。 */
        fun onDrag(offset: Float)

        /** 松手：[velocityY] 向下为正，单位 px/s。 */
        fun onDragEnd(offset: Float, velocityY: Float)
        fun onDragCancel(offset: Float)
    }

    var dragListener: DragListener? = null

    private var scrollView: ScrollView? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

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
     * 只有明显的向下拖动、横向不占主导，且滚动区已经滚到顶部（或内容不需要滚动）时才接管。
     * 向上拖动不拦截：内容能滚就滚，不能滚就停住，面板不会被抬离屏幕底部。
     */
    private fun shouldStartDrag(ev: MotionEvent, index: Int): Boolean {
        val dx = ev.getRawX(index) - downX
        val dy = ev.getRawY(index) - downY
        if (dy <= touchSlop || dy <= abs(dx)) return false
        return scrollView?.canScrollVertically(-1) != true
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

    /** 只向下跟手；手回抬到起点以上时停在原位，不允许面板上升到「空中」。 */
    private fun followOffset(rawDeltaY: Float): Float = rawDeltaY.coerceAtLeast(0f)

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
        /** 计算松手速度时只看最后这段时间内的采样（ms）。 */
        private const val VELOCITY_WINDOW_MS = 100L
    }
}
