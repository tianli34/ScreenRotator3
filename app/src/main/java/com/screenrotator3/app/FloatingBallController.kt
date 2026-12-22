package com.screenrotator3.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.roundToInt

/**
 * 悬浮球窗口管理：负责吸附、拖动、展开/收起时的内容矩形与位置，
 * 图形交给 [FloatingBallView]，触摸命中交给 [FloatingBallTouchView]。
 *
 * 展开/收起用两个窗口：
 * - 绘制宿主窗口固定为面板大小（200dp），不可触摸，整个动画期间位置与尺寸都不变，
 *   只在窗口内平移/缩放内容矩形。`updateViewLayout` 的异步生效只影响窗口自身的
 *   位置和尺寸，内容不会再因为窗口没追上而被画到旧窗口左上角——也就是之前收起时
 *   「从左上方回落」的来源（同一帧里内容边长按新值绘制，但合成器还在用旧窗口矩形）。
 * - 触摸窗口透明、不绘制像素，稳定态尺寸贴合可见内容（球 54dp / 面板 200dp），
 *   透明区域不会挡住下层应用；动画期间关闭输入，结束后再启用。
 *
 * 收起落点直接算成「已经贴好边」的球位，收缩和贴边一次走完，没有第二段。
 * 拖动吸边时才移动宿主窗口，宿主跟着手指走，内容相对宿主的位置同步更新。
 * 球的位置只信两个相对量：贴哪一边（[onLeft]）、纵向相对高度（[yRatio]），
 * 屏幕尺寸变化时按这两个量重算像素位置，球不会留在新屏幕外。
 */
class FloatingBallController(
    private val context: Context,
    /** 点击当下回调（调用方在这里领顺序号），返回「收起动画播完后再执行」的提交动作。 */
    private val onSelect: (RotationMode) -> () -> Unit
) {

    private val windowManager: WindowManager =
        context.getSystemService(WindowManager::class.java)
    private val displayManager: DisplayManager =
        context.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    /** 绘制宿主窗口参数（固定面板大小）。 */
    private var params: WindowManager.LayoutParams? = null

    /** 触摸窗口参数（跟随当前可见内容大小）。 */
    private var touchParams: WindowManager.LayoutParams? = null
    private var ballView: FloatingBallView? = null
    private var touchView: FloatingBallTouchView? = null
    private var frameAnimator: ValueAnimator? = null

    /** 内容（球或面板）当前在屏幕上的逻辑矩形，动画逐帧推进。 */
    private var contentFrame = Frame(0, 0, 0)

    private var expanded = false
    private var dragging = false
    private var currentMode = RotationMode.AUTO

    /** 球贴左边还是右边。转屏后靠它把球放回同一条边。 */
    private var onLeft = false

    /** 球心的纵向相对高度（0..1）；null 表示尚未拖动过，沿用默认位置。 */
    private var yRatio: Float? = null

    /** 上一次已知的屏幕尺寸，用来过滤「尺寸没变」的 display 回调（刷新率变化也会回调）。 */
    private var knownWidth = 0
    private var knownHeight = 0

    /** 收起播完后要执行的动作（选中方向 = 等收起播完再转屏）。动画被取消也会执行。 */
    private var afterCollapse: (() -> Unit)? = null

    val isAttached: Boolean get() = ballView != null

    private val autoCollapse = Runnable { collapse() }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) settleIntoBounds()
        }
    }

    fun setMode(mode: RotationMode) {
        currentMode = mode
        ballView?.mode = mode
    }

    fun attach(): Boolean {
        if (ballView != null) return true
        if (!Settings.canDrawOverlays(context)) {
            Log.w(TAG, "缺少悬浮窗权限，无法创建悬浮球")
            return false
        }
        val ball = restFrame()
        val host = panelFrameFor(ball.cx, ball.cy)
        val p = WindowManager.LayoutParams(
            host.size,
            host.size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = host.x
            y = host.y
        }
        val tp = WindowManager.LayoutParams(
            ball.size,
            ball.size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = ball.x
            y = ball.y
        }

        val view = FloatingBallView(context)
        view.mode = currentMode
        view.setContent(ball.x - host.x, ball.y - host.y, ball.size, 0f)

        val tv = FloatingBallTouchView(context)
        tv.callbacks = object : FloatingBallTouchView.Callbacks {
            override fun onTap() = expand()

            override fun onDragBy(dx: Float, dy: Float) {
                dragging = true
                // 手指压过来就掐掉吸附动画，否则两处都在改坐标，球会被来回拽
                cancelFrameAnimation()
                val ball = contentFrame
                val ballSize = context.dp(BALL_DP)
                val b = windowManager.currentWindowMetrics.bounds
                val nx = (ball.x + dx).roundToInt().coerceIn(0, (b.width() - ballSize).coerceAtLeast(0))
                val ny = (ball.y + dy).roundToInt().coerceIn(0, (b.height() - ballSize).coerceAtLeast(0))
                val moved = Frame(nx, ny, ballSize)
                val movedHost = panelFrameFor(moved.cx, moved.cy)
                contentFrame = moved
                moveHost(movedHost)
                moveTouch(moved)
                ballView?.setContent(moved.x - movedHost.x, moved.y - movedHost.y, ballSize, 0f)
            }

            override fun onDragEnd() {
                dragging = false
                snapToEdge()
            }

            override fun onSelect(mode: RotationMode) {
                // 等收起动画播完再换方向：转屏会把屏幕尺寸换掉，收在半途就转，
                // 动画剩下的每一帧都指向旧屏幕的坐标，看着就是乱飞。
                // 领号发生在点击当下：动画收完前若已有更新选择生效，这次提交会因序号过期被丢弃。
                val commit = this@FloatingBallController.onSelect(mode)
                collapse(commit)
            }

            override fun onPressedChanged(mode: RotationMode?) {
                ballView?.pressedMode = mode
            }
        }

        return try {
            windowManager.addView(view, p)
            windowManager.addView(tv, tp)
            params = p
            touchParams = tp
            ballView = view
            touchView = tv
            contentFrame = ball
            displayManager.registerDisplayListener(displayListener, handler)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "添加悬浮球失败", t)
            params = null
            touchParams = null
            ballView = null
            touchView = null
            runCatching { windowManager.removeView(view) }
            runCatching { windowManager.removeView(tv) }
            false
        }
    }

    fun detach() {
        handler.removeCallbacks(autoCollapse)
        // 窗口都要撤了，别再补一次「收起后转屏」
        afterCollapse = null
        cancelFrameAnimation()
        val view = ballView ?: return
        val tv = touchView
        ballView = null
        touchView = null
        params = null
        touchParams = null
        expanded = false
        dragging = false
        displayManager.unregisterDisplayListener(displayListener)
        if (tv != null) {
            runCatching { windowManager.removeView(tv) }
                .onFailure { Log.w(TAG, "移除悬浮球触摸层失败", it) }
        }
        runCatching { windowManager.removeView(view) }
            .onFailure { Log.w(TAG, "移除悬浮球失败", it) }
    }

    private fun expand() {
        val view = ballView ?: return
        if (expanded) return
        expanded = true

        // 面板以当前球心为中心展开，贴边时由 panelFrameFor 把整块面板推进屏幕内。
        // 宿主窗口本来就是这块面板矩形，整个动画只改窗口内的内容矩形，窗口不动。
        val current = contentFrame
        val target = panelFrameFor(current.cx, current.cy)

        view.pressedMode = null
        touchView?.panelMode = true
        touchView?.inputEnabled = false
        // 触摸层提前摆到面板矩形，动画结束后输入打开时窗口位置早已生效
        moveTouch(target)
        animateTo(target, 1f, EXPAND_MS) {
            touchView?.inputEnabled = true
        }

        handler.removeCallbacks(autoCollapse)
        handler.postDelayed(autoCollapse, AUTO_COLLAPSE_DELAY_MS)
    }

    private fun collapse(after: (() -> Unit)? = null) {
        val view = ballView ?: return
        if (!expanded) {
            after?.invoke()
            return
        }
        expanded = false
        handler.removeCallbacks(autoCollapse)
        // 落点直接算成「已经贴好边」的球位；宿主窗口不动，内容一次收到球尺寸。
        afterCollapse = after
        val target = restFrame()

        view.pressedMode = null
        touchView?.panelMode = false
        touchView?.inputEnabled = false
        // 触摸层提前摆到落点小球矩形，动画结束后输入打开时位置早已生效
        moveTouch(target)
        animateTo(target, 0f, COLLAPSE_MS) {
            touchView?.inputEnabled = true
            runAfterCollapse()
        }
    }

    private fun runAfterCollapse() {
        val action = afterCollapse ?: return
        afterCollapse = null
        action()
    }

    /** 拖动结束：记住贴哪边、多高，然后把球吸到边距上。 */
    private fun snapToEdge() {
        if (expanded) return
        val ball = contentFrame
        rememberPosition(ball.cx, ball.cy)
        val target = restFrame()
        val targetHost = panelFrameFor(target.cx, target.cy)

        touchView?.panelMode = false
        touchView?.inputEnabled = false
        // 触摸层提前摆到落点，吸边动画结束后立即可用
        moveTouch(target)
        // 宿主窗口跟着球一起吸附到新的宿主位置；内容相对宿主的偏移同步插值
        animateTo(target, 0f, SNAP_MS, hostTo = targetHost) {
            touchView?.inputEnabled = true
        }
    }

    /**
     * 屏幕尺寸变了（转屏 / 分辨率切换）。
     *
     * 正在跑的动画必须掐掉：它剩下的每一帧都还指向旧方向的像素坐标。
     * 掐掉之后按相对位置把球摆回新屏幕，转屏本身已经把画面盖住，看不出断点。
     */
    private fun settleIntoBounds() {
        if (ballView == null) return
        // 拖动中不插手：手指还在拖着，坐标由 onDragBy 负责
        if (dragging) return
        val bounds = windowManager.currentWindowMetrics.bounds
        if (bounds.width() == knownWidth && bounds.height() == knownHeight) return
        knownWidth = bounds.width()
        knownHeight = bounds.height()
        cancelFrameAnimation()

        val p = params ?: return
        val tp = touchParams
        ballView?.pressedMode = null
        if (expanded) {
            val home = restFrame()
            val host = panelFrameFor(home.cx, home.cy)
            applyStable(p, host, host, 1f)
            touchView?.panelMode = true
            tp?.let { setTouchFrame(it, host) }
        } else {
            val ball = restFrame()
            val host = panelFrameFor(ball.cx, ball.cy)
            applyStable(p, host, ball, 0f)
            touchView?.panelMode = false
            tp?.let { setTouchFrame(it, ball) }
        }
        touchView?.inputEnabled = true
    }

    private fun rememberPosition(cx: Float, cy: Float) {
        val bounds = windowManager.currentWindowMetrics.bounds
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        onLeft = cx < bounds.width() / 2f
        yRatio = (cy / bounds.height()).coerceIn(0f, 1f)
    }

    /** 收起状态：球贴住左/右边距，纵向停在 [yRatio] 处。 */
    private fun restFrame(): Frame {
        val bounds = windowManager.currentWindowMetrics.bounds
        val ball = context.dp(BALL_DP)
        val margin = context.dp(EDGE_MARGIN_DP)
        val cx = if (onLeft) margin + ball / 2f else bounds.width() - margin - ball / 2f
        val cy = yRatio?.let { bounds.height() * it }
            ?: (bounds.height() * DEFAULT_Y_RATIO - DEFAULT_Y_OFFSET_PX)
        return Frame(
            x = (cx - ball / 2f).roundToInt().coerceIn(0, (bounds.width() - ball).coerceAtLeast(0)),
            y = (cy - ball / 2f).roundToInt().coerceIn(0, (bounds.height() - ball).coerceAtLeast(0)),
            size = ball
        )
    }

    /** 展开状态：尽量以 [cx] / [cy] 为中心，但整块面板必须留在屏幕内。 */
    private fun panelFrameFor(cx: Float, cy: Float): Frame {
        val bounds = windowManager.currentWindowMetrics.bounds
        val panel = context.dp(PANEL_DP)
        return Frame(
            x = (cx - panel / 2f).roundToInt().coerceIn(0, (bounds.width() - panel).coerceAtLeast(0)),
            y = (cy - panel / 2f).roundToInt().coerceIn(0, (bounds.height() - panel).coerceAtLeast(0)),
            size = panel
        )
    }

    /** 直接落到稳定态：宿主矩形 + 内容矩形一次写定（转屏/初始化用）。 */
    private fun applyStable(p: WindowManager.LayoutParams, host: Frame, content: Frame, fraction: Float) {
        if (setLayoutFrame(p, host)) update(ballView, p)
        contentFrame = content
        ballView?.setContent(content.x - host.x, content.y - host.y, content.size, fraction)
    }

    /**
     * 推进内容矩形和展开进度。
     *
     * 宿主窗口默认不动（[hostTo] 为 null）：展开/收起完全在固定窗口内完成，
     * 窗口几何不参与动画，合成器不可能把新内容套到旧窗口位置上。
     * 拖动吸边时才传 [hostTo]，宿主窗口与内容用同一条曲线一起移动，
     * 窗口异步滞后只表现为整颗球晚一帧，不会出现内容与窗口错位的跳动。
     */
    private fun animateTo(
        target: Frame,
        targetFraction: Float,
        duration: Long,
        hostTo: Frame? = null,
        onEnd: (() -> Unit)? = null
    ) {
        cancelFrameAnimation()
        val p = params ?: return
        val view = ballView ?: return

        val from = contentFrame
        val fromFraction = view.fraction
        val hostFrom = Frame(p.x, p.y, p.width)

        val render: (Float) -> Unit = { t ->
            val frame = Frame(
                x = (from.x + (target.x - from.x) * t).roundToInt(),
                y = (from.y + (target.y - from.y) * t).roundToInt(),
                size = (from.size + (target.size - from.size) * t).roundToInt()
            )
            val host = if (hostTo != null) {
                val h = Frame(
                    x = (hostFrom.x + (hostTo.x - hostFrom.x) * t).roundToInt(),
                    y = (hostFrom.y + (hostTo.y - hostFrom.y) * t).roundToInt(),
                    size = hostFrom.size
                )
                if (p.x != h.x || p.y != h.y) {
                    p.x = h.x
                    p.y = h.y
                    update(view, p)
                }
                h
            } else {
                hostFrom
            }
            contentFrame = frame
            view.setContent(
                frame.x - host.x,
                frame.y - host.y,
                frame.size,
                fromFraction + (targetFraction - fromFraction) * t
            )
        }

        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = duration
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { render(it.animatedValue as Float) }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false

            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
                if (frameAnimator === animator) frameAnimator = null
                // 不补最后一帧，让下一次动画/转屏从当前视觉位置接手；挂在动画后的动作仍执行。
                onEnd?.invoke()
            }

            override fun onAnimationEnd(animation: Animator) {
                if (cancelled) return
                if (frameAnimator === animator) frameAnimator = null
                render(1f)
                onEnd?.invoke()
            }
        })
        frameAnimator = animator
        animator.start()
    }

    /** 移动绘制宿主窗口（仅拖动/吸边时调用）。 */
    private fun moveHost(host: Frame) {
        val p = params ?: return
        if (setLayoutFrame(p, host)) update(ballView, p)
    }

    /** 设置触摸窗口矩形并提交。 */
    private fun moveTouch(frame: Frame) {
        val p = touchParams ?: return
        if (setTouchFrame(p, frame)) update(touchView, p)
    }

    private fun setTouchFrame(p: WindowManager.LayoutParams, frame: Frame): Boolean {
        if (p.x == frame.x && p.y == frame.y && p.width == frame.size && p.height == frame.size) return false
        p.x = frame.x
        p.y = frame.y
        p.width = frame.size
        p.height = frame.size
        return true
    }

    /** 更新正方形窗口参数；返回 true 表示 WindowManager 需要收到一次更新。 */
    private fun setLayoutFrame(p: WindowManager.LayoutParams, frame: Frame): Boolean {
        if (p.x == frame.x && p.y == frame.y && p.width == frame.size && p.height == frame.size) return false
        p.x = frame.x
        p.y = frame.y
        p.width = frame.size
        p.height = frame.size
        return true
    }

    private fun cancelFrameAnimation() {
        val animator = frameAnimator ?: return
        frameAnimator = null
        animator.cancel()
    }

    private fun update(view: View?, p: WindowManager.LayoutParams) {
        if (view == null) return
        runCatching { windowManager.updateViewLayout(view, p) }
    }

    /** 窗口矩形：左上角坐标 + 边长（球与面板都是正方形，屏幕像素）。 */
    private data class Frame(val x: Int, val y: Int, val size: Int) {
        val cx: Float get() = x + size / 2f
        val cy: Float get() = y + size / 2f
    }

    private companion object {
        const val TAG = "FloatingBall"
        const val BALL_DP = 54
        const val PANEL_DP = 200
        const val EDGE_MARGIN_DP = 4

        /** 球心初始的纵向相对高度 */
        const val DEFAULT_Y_RATIO = 0.45f

        /** 默认位置在 [DEFAULT_Y_RATIO] 的基础上再向上偏移的像素数 */
        const val DEFAULT_Y_OFFSET_PX = 20f

        /** 动画时长倍率：先整体放慢 5 倍，再加快 3 倍（相对原始时长为 5/3 倍）。 */
        const val ANIMATION_SLOW_FACTOR = 5L
        const val ANIMATION_SPEEDUP_FACTOR = 3L

        const val EXPAND_MS = 210L * ANIMATION_SLOW_FACTOR / ANIMATION_SPEEDUP_FACTOR
        const val COLLAPSE_MS = 160L * ANIMATION_SLOW_FACTOR / ANIMATION_SPEEDUP_FACTOR
        const val SNAP_MS = 200L * ANIMATION_SLOW_FACTOR / ANIMATION_SPEEDUP_FACTOR
        const val AUTO_COLLAPSE_DELAY_MS = 5_000L
    }
}
