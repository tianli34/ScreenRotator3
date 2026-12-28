package com.screenrotator3.app

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ScrollView
import kotlin.math.abs

/**
 * 主界面的根滚动容器：在普通 ScrollView 之上，额外识别「从底部区域向上滑」的手势，
 * 用来呼出设置面板（见 [SettingsSheet]）。
 *
 * 为什么做在根容器里而不是盖一层透明热区：底部区域里可能正好是方向卡片或权限提示条，
 * 盖一层 View 会把点击和滚动一起吃掉。这里放在父级的拦截流程里观察：
 * 轻点照常落到卡片上；横向滑动、以及从其它区域起手的滑动照常交给 ScrollView；
 * 只有「手指落在底部区域内 + 明显向上 + 纵向占主导」才接管并触发回调，
 * 接管后子控件收到 CANCEL，不会在抬手时误触发卡片点击。
 *
 * 横屏布局没有菜单按钮，底部上滑是横屏下进入设置面板的唯一入口；
 * 竖屏则与右上角菜单按钮并存，拇指单手从底部上滑更顺手。
 */
class SwipeUpScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ScrollView(context, attrs, defStyleAttr) {

    /** 从底部区域上滑到阈值时回调；为 null 时本类行为与普通 ScrollView 完全一致。 */
    var onSwipeUpFromBottom: (() -> Unit)? = null

    private val density = resources.displayMetrics.density

    /** 底部热区的最小高度（dp）：矮屏（尤其横屏）上按比例算出来的区域不够时用它兜底。 */
    private val minBottomZonePx = MIN_BOTTOM_ZONE_DP * density

    /** 手指上移超过这个距离才判定为上滑，避免轻点或手抖被误判。 */
    private val triggerDistancePx = TRIGGER_DISTANCE_DP * density

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f

    /** 按下点落在底部区域内，正在观察这次手势是否构成上滑。 */
    private var tracking = false

    /** 已触发回调：吞掉本次手势剩下的事件（等抬手复位）。 */
    private var triggered = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (onSwipeUpFromBottom == null) return super.onInterceptTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> onGestureDown(ev)

            MotionEvent.ACTION_POINTER_UP -> {
                if (ev.getPointerId(ev.actionIndex) == activePointerId) tracking = false
            }

            MotionEvent.ACTION_MOVE -> {
                if (shouldTrigger(ev)) {
                    trigger()
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resetGesture()
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (onSwipeUpFromBottom == null) return super.onTouchEvent(ev)

        // 万一抬手事件没送到（窗口被面板顶掉焦点等），下一次按下也要能重新开始
        if (triggered && ev.actionMasked == MotionEvent.ACTION_DOWN) triggered = false
        if (triggered) {
            if (ev.actionMasked == MotionEvent.ACTION_UP ||
                ev.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                resetGesture()
            }
            return true
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> onGestureDown(ev)

            MotionEvent.ACTION_POINTER_UP -> {
                if (ev.getPointerId(ev.actionIndex) == activePointerId) tracking = false
            }

            MotionEvent.ACTION_MOVE -> {
                if (shouldTrigger(ev)) {
                    trigger()
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resetGesture()
        }
        return super.onTouchEvent(ev)
    }

    private fun onGestureDown(ev: MotionEvent) {
        activePointerId = ev.getPointerId(0)
        downX = ev.getRawX(0)
        downY = ev.getRawY(0)
        triggered = false
        tracking = isInBottomZone(ev.getY(0))
    }

    /**
     * 底部上滑热区顶边的本地 y 坐标：从屏幕下沿往上是视图高度的 [BOTTOM_ZONE_FRACTION]，
     * 矮屏（尤其横屏）按比例算出来不够高时用 [MIN_BOTTOM_ZONE_DP] 兜底。
     * 供热区判定与新手引导高亮框共用，保证二者始终对齐。
     */
    fun bottomZoneTopY(): Float {
        val zonePx = maxOf(height * BOTTOM_ZONE_FRACTION, minBottomZonePx)
        return (height - zonePx).coerceAtLeast(0f)
    }

    /**
     * 按下点是否在底部区域。按屏幕高度比例而不是固定 dp：竖屏底部留白高、横屏整屏都是卡片，
     * 两种方向下都要给拇指留出足够宽松的起手范围。
     */
    private fun isInBottomZone(localY: Float): Boolean = localY >= bottomZoneTopY()

    /**
     * 上滑判定：纵向位移超过阈值且明显大于横向位移。
     * 阈值取「触发距离」与 touchSlop 的较大者，密度低的设备上不会一碰就触发。
     */
    private fun shouldTrigger(ev: MotionEvent): Boolean {
        if (!tracking) return false
        val index = ev.findPointerIndex(activePointerId)
        if (index < 0) return false
        val dx = ev.getRawX(index) - downX
        val dy = ev.getRawY(index) - downY
        val threshold = maxOf(triggerDistancePx, touchSlop.toFloat())
        return dy <= -threshold && -dy > abs(dx)
    }

    private fun trigger() {
        tracking = false
        triggered = true
        onSwipeUpFromBottom?.invoke()
    }

    private fun resetGesture() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        tracking = false
        triggered = false
    }

    private companion object {
        /** 底部热区占视图高度的比例：底部约四成屏幕都算「底部区域」，拇指不用刻意往下够。 */
        const val BOTTOM_ZONE_FRACTION = 0.4f

        /** 底部热区最小高度（dp）：矮屏（尤其横屏）上按比例算出来太小时兜底。 */
        const val MIN_BOTTOM_ZONE_DP = 160f

        /** 上滑触发距离（dp）：超过它才算一次有意的上滑。 */
        const val TRIGGER_DISTANCE_DP = 24f
    }
}
