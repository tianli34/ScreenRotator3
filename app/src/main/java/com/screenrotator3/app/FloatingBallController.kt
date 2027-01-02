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
 * 悬浮球窗口管理：负责吸附、拖动、展开/收起时的内容矩形与位置。
 * 图形绘制与触摸命中都在 [FloatingBallView] 里完成。
 *
 * 两个窗口，都不设置 FLAG_NOT_TOUCHABLE：
 * - 收起态小球窗口：54dp，稳定态窗口尺寸贴合可见小球，绘制与触摸都在这个窗口里，
 *   周围透明区域不挡下层，也不受系统「触摸穿透上限」的透明度压制；
 * - 展开态面板窗口：200dp，首次点击展开时懒创建并挂载（减少服务启动阶段的一次同步 addView
 *   调用与常驻窗口开销），收起后设为 View.GONE 保留复用；展开/收起动画期间窗口位置与尺寸固定不动，
 *   只在窗口内平移/缩放内容矩形。`updateViewLayout` 的异步生效只影响窗口自身位置，内容不会再被画到
 *   旧窗口左上角——也就是之前收起时「从左上方回落」的来源。
 *
 * 为什么不用 FLAG_NOT_TOUCHABLE：Android 12+ 会把「带 FLAG_NOT_TOUCHABLE 的
 * TYPE_APPLICATION_OVERLAY 窗口」的 alpha 强制压到 InputManager 允许的遮挡上限
 * （0.8），整颗球会被系统淡化，颜色比原设计浅一截。改成窗口本身可触摸，用稳定态
 * 窗口尺寸贴合可见内容来避免挡下层；动画期间关闭 [FloatingBallView.inputEnabled]
 * 吞掉输入，稳定态展开面板与之前的触摸层一样只在面板范围内接收触摸。
 *
 * 展开时先把面板窗口摆到面板矩形并画出与小球完全重合的一帧，等它真的出图后再隐藏
 * 小球窗口并开始动画；收起结束时反向切回小球窗口，切换期间旧窗口多留一帧避免露底。
 *
 * 收起落点直接算成「已经贴好边」的球位，收缩和贴边一次走完，没有第二段。
 * 球的位置只信两个相对量：贴哪一边（[onLeft]）、纵向相对高度（[yRatio]），
 * 屏幕尺寸变化时按这两个量重算像素位置，球不会留在新屏幕外。
 */
class FloatingBallController(
    private val context: Context,
    /** 点击当下回调（调用方在这里领顺序号），返回「收起动画播完后再执行」的提交动作。 */
    private val onSelect: (RotationMode) -> () -> Unit,
    /** 收起态长按小球：调用方负责关闭悬浮球开关、落盘并摘掉窗口。 */
    private val onDismiss: () -> Unit = {}
) {

    private val windowManager: WindowManager =
        context.getSystemService(WindowManager::class.java)
    private val displayManager: DisplayManager =
        context.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    /** 收起态小球窗口（绘制 + 触摸）。 */
    private var ballView: FloatingBallView? = null
    private var ballParams: WindowManager.LayoutParams? = null

    /** 展开态面板窗口（绘制 + 触摸）；首次展开时懒创建，收起时整窗不可见（View.GONE）。 */
    private var panelView: FloatingBallView? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var frameAnimator: ValueAnimator? = null

    /** 内容（球或面板）当前在屏幕上的逻辑矩形，动画逐帧推进。 */
    private var contentFrame = Frame(0, 0, 0)

    private var expanded = false
    private var dragging = false
    private var currentMode = RotationMode.AUTO

    /** 全局暂停时球的视觉状态：不点亮任何方向，收起态中心显示暂停标记；选方向仍会退出暂停。 */
    private var pausedState = false

    /** 球贴左边还是右边。转屏后靠它把球放回同一条边。 */
    private var onLeft = false

    /** 球心的纵向相对高度（0..1）；null 表示尚未拖动过，沿用默认位置。 */
    private var yRatio: Float? = null

    /** 上一次已知的屏幕尺寸，用来过滤「尺寸没变」的 display 回调（刷新率变化也会回调）。 */
    private var knownWidth = 0
    private var knownHeight = 0

    /** 收起播完后要执行的动作（选中方向 = 等收起播完再转屏）。 */
    private var afterCollapse: (() -> Unit)? = null

    /** 状态切换序号：窗口首帧回调、动画结束等异步回调只在序号仍有效时生效。 */
    private var opSeq = 0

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
        panelView?.mode = mode
    }

    /** 同步暂停视觉状态（服务进入/退出暂停时调用）。 */
    fun setPaused(paused: Boolean) {
        pausedState = paused
        ballView?.paused = paused
        panelView?.paused = paused
    }

    /**
     * 当前可见内容（收起态小球 / 展开态罗盘）在屏幕上的矩形是否压到了 [rowTopPx] 以下。
     *
     * 设置面板弹出时用它判定一次要不要把球藏起来：面板内容从「通知栏控制条」行开始往下排，
     * 球整颗在这条线之上（无重叠交集）就不打扰它；压到了就隐藏，关闭面板再放回。
     */
    fun overlapsFrom(rowTopPx: Int): Boolean {
        val frame = if (ballView != null) contentFrame else restFrame()
        return frame.y + frame.size > rowTopPx
    }

    /**
     * 把球摆到 [rowTopPx] 正上方（球底与「通知栏控制条」行留 [PLACE_GAP_DP] 间距），
     * 并记住新位置。开启悬浮球时调用：球直接出现在设置面板内「通知栏控制条」上方，
     * 不再先落在默认高度压住那一行。未挂窗口时只更新落点，等 [attach] 时生效。
     */
    fun placeAbove(rowTopPx: Int) {
        if (rowTopPx <= 0) return
        val bounds = windowManager.currentWindowMetrics.bounds
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        val ball = context.dp(BALL_DP)
        val gap = context.dp(PLACE_GAP_DP)
        val centerY = (rowTopPx - gap - ball / 2f).coerceIn(ball / 2f, bounds.height() - ball / 2f)
        yRatio = (centerY / bounds.height()).coerceIn(0f, 1f)
        val target = restFrame()

        val bv = ballView ?: return
        val bp = ballParams ?: return
        // 展开态不在这里处理（面板打开时开不了球开关）；收起态直接落位并掐掉进行中的动画
        if (expanded) return
        dragging = false
        opSeq++
        cancelFrameAnimation()
        contentFrame = target
        bv.expanded = false
        bv.setContent(0, 0, ball, 0f)
        bv.inputEnabled = true
        if (setLayoutFrame(bp, target)) update(bv, bp)
    }

    fun attach(): Boolean {
        if (ballView != null) return true
        if (!Settings.canDrawOverlays(context)) {
            Log.w(TAG, "缺少悬浮窗权限，无法创建悬浮球")
            return false
        }
        val ball = restFrame()
        val bp = overlayParams(ball)

        val bv = FloatingBallView(context).apply {
            val self = this
            mode = currentMode
            paused = pausedState
            expanded = false
            setContent(0, 0, ball.size, 0f)
            callbacks = object : FloatingBallView.Callbacks {
                override fun onTap() = expand()

                override fun onDragBy(dx: Float, dy: Float) {
                    dragging = true
                    // 手指压过来就掐掉吸附动画，否则两处都在改坐标，球会被来回拽
                    cancelFrameAnimation()
                    dragBallBy(dx, dy)
                }

                override fun onDragEnd() {
                    dragging = false
                    snapToEdge()
                }

                override fun onSelect(mode: RotationMode) = Unit

                override fun onLongPress() {
                    // 显式指定外层控制器成员，避免在 apply 作用域内误命中 FloatingBallView 的同名属性
                    if (this@FloatingBallController.expanded) return
                    // 等本次触摸事件分发结束再交给调用方关球：回调里会同步摘掉窗口；
                    // 若误用 View.getHandler()，在视图未附着或已解绑时会返回 null 并引发 NPE
                    this@FloatingBallController.handler.post { if (ballView === self) onDismiss() }
                }
            }
        }

        return try {
            windowManager.addView(bv, bp)
            ballView = bv
            ballParams = bp
            panelView = null
            panelParams = null
            contentFrame = ball
            expanded = false
            opSeq = 0
            displayManager.registerDisplayListener(displayListener, handler)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "添加悬浮球失败", t)
            ballView = null
            panelView = null
            ballParams = null
            panelParams = null
            runCatching { windowManager.removeView(bv) }
            false
        }
    }

    /** 构造展开态面板视图（首次展开时懒创建，收起后保留复用）。 */
    private fun createPanelView(): FloatingBallView =
        FloatingBallView(context).apply {
            callbacks = object : FloatingBallView.Callbacks {
                override fun onTap() = Unit

                override fun onDragBy(dx: Float, dy: Float) = Unit

                override fun onDragEnd() = Unit

                override fun onLongPress() = Unit

                override fun onSelect(mode: RotationMode) {
                    // 等收起动画播完再换方向：转屏会把屏幕尺寸换掉，收在半途就转，
                    // 动画剩下的每一帧都指向旧屏幕的坐标，看着就是乱飞。
                    // 领号发生在点击当下：动画收完前若已有更新选择生效，这次提交会因序号过期被丢弃。
                    val commit = this@FloatingBallController.onSelect(mode)
                    collapse(commit)
                }
            }
        }

    fun detach() {
        handler.removeCallbacks(autoCollapse)
        // 窗口都要撤了，别再补一次「收起后转屏」
        afterCollapse = null
        opSeq++
        cancelFrameAnimation()
        val bv = ballView ?: return
        val pv = panelView
        bv.onDrawn = null
        pv?.onDrawn = null
        ballView = null
        panelView = null
        ballParams = null
        panelParams = null
        expanded = false
        dragging = false
        displayManager.unregisterDisplayListener(displayListener)
        if (pv != null) {
            runCatching { windowManager.removeView(pv) }
                .onFailure { Log.w(TAG, "移除悬浮球面板失败", it) }
        }
        runCatching { windowManager.removeView(bv) }
            .onFailure { Log.w(TAG, "移除悬浮球失败", it) }
    }

    private fun expand() {
        if (expanded) return

        // 面板以当前球心为中心展开，贴边时由 panelFrameFor 把整块面板推进屏幕内。
        // 面板窗口固定为这块面板矩形，整个动画只改窗口内的内容矩形。
        val from = contentFrame
        val host = panelFrameFor(from.cx, from.cy)

        val existingPv = panelView
        val existingPp = panelParams
        if (existingPv != null && existingPp != null) {
            expanded = true
            val seq = ++opSeq
            handler.removeCallbacks(autoCollapse)
            handler.postDelayed(autoCollapse, AUTO_COLLAPSE_DELAY_MS)

            existingPv.mode = currentMode
            existingPv.paused = pausedState
            existingPv.expanded = true
            existingPv.inputEnabled = false
            existingPv.setContent(from.x - host.x, from.y - host.y, from.size, 0f)
            if (setLayoutFrame(existingPp, host)) update(existingPv, existingPp)
            existingPv.onDrawn = {
                existingPv.onDrawn = null
                existingPv.post {
                    if (seq != opSeq) return@post
                    startExpandAnimation(seq, existingPv, from, host)
                }
            }
            if (existingPv.visibility != View.VISIBLE) existingPv.visibility = View.VISIBLE else existingPv.invalidate()
            return
        }

        // 首次展开才创建并挂载面板窗口，避免服务启动阶段连续执行多次同步 addView。
        if (!Settings.canDrawOverlays(context)) {
            Log.w(TAG, "缺少悬浮窗权限，无法创建悬浮球面板")
            return
        }
        val seq = opSeq + 1
        val pp = overlayParams(host)
        val pv = createPanelView().apply {
            mode = currentMode
            paused = pausedState
            expanded = true
            inputEnabled = false
            setContent(from.x - host.x, from.y - host.y, from.size, 0f)
            visibility = View.VISIBLE
            onDrawn = {
                onDrawn = null
                post {
                    if (seq != opSeq) return@post
                    startExpandAnimation(seq, this, from, host)
                }
            }
        }
        try {
            windowManager.addView(pv, pp)
        } catch (t: Throwable) {
            pv.onDrawn = null
            Log.w(TAG, "添加悬浮球面板失败", t)
            return
        }
        panelView = pv
        panelParams = pp
        expanded = true
        opSeq = seq
        handler.removeCallbacks(autoCollapse)
        handler.postDelayed(autoCollapse, AUTO_COLLAPSE_DELAY_MS)
    }

    /** 面板窗口已经画出与小球的同位置首帧后，藏掉小球窗口并开始展开动画。 */
    private fun startExpandAnimation(seq: Int, pv: FloatingBallView, from: Frame, host: Frame) {
        ballView?.let { bv ->
            bv.inputEnabled = false
            bv.expanded = false
            if (bv.visibility != View.GONE) bv.visibility = View.GONE
        }
        animateContent(from, host, 0f, 1f, EXPAND_MS) {
            if (seq == opSeq) pv.inputEnabled = true
        }
    }

    private fun collapse(after: (() -> Unit)? = null) {
        val pv = panelView ?: return
        if (!expanded) {
            after?.invoke()
            return
        }
        expanded = false
        handler.removeCallbacks(autoCollapse)
        // 落点直接算成「已经贴好边」的球位；面板窗口不动，内容一次收到球尺寸。
        afterCollapse = after
        val seq = ++opSeq
        val from = contentFrame
        val target = restFrame()

        pv.expanded = false
        pv.inputEnabled = false
        animateContent(from, target, pv.fraction, 0f, COLLAPSE_MS) {
            if (seq == opSeq) finishCollapse(seq, target)
        }
    }

    /** 收起动画播完：切回贴边小球窗口，隐藏面板窗口，再执行待提交动作。 */
    private fun finishCollapse(seq: Int, rest: Frame) {
        val bv = ballView ?: return
        val bp = ballParams ?: return
        val pv = panelView

        contentFrame = rest
        bv.mode = currentMode
        bv.expanded = false
        bv.inputEnabled = false
        bv.setContent(0, 0, rest.size, 0f)
        if (setLayoutFrame(bp, rest)) update(bv, bp)
        bv.onDrawn = {
            bv.onDrawn = null
            bv.post {
                if (seq != opSeq) return@post
                pv?.let { p ->
                    p.inputEnabled = false
                    p.expanded = false
                    if (p.visibility != View.GONE) p.visibility = View.GONE
                }
                bv.inputEnabled = true
                runAfterCollapse()
            }
        }
        if (bv.visibility != View.VISIBLE) bv.visibility = View.VISIBLE else bv.invalidate()
    }

    private fun runAfterCollapse() {
        val action = afterCollapse ?: return
        afterCollapse = null
        action()
    }

    /** 拖动小球窗口：窗口与内容一起走，内容始终居中，窗口滞后只表现为整颗球晚一帧。 */
    private fun dragBallBy(dx: Float, dy: Float) {
        val ball = contentFrame
        val ballSize = context.dp(BALL_DP)
        val b = windowManager.currentWindowMetrics.bounds
        val nx = (ball.x + dx).roundToInt().coerceIn(0, (b.width() - ballSize).coerceAtLeast(0))
        val ny = (ball.y + dy).roundToInt().coerceIn(0, (b.height() - ballSize).coerceAtLeast(0))
        val moved = Frame(nx, ny, ballSize)
        contentFrame = moved
        val bp = ballParams ?: return
        if (setLayoutFrame(bp, moved)) update(ballView, bp)
    }

    /** 拖动结束：记住贴哪边、多高，然后把球吸到边距上。 */
    private fun snapToEdge() {
        if (expanded) return
        val seq = ++opSeq
        rememberPosition(contentFrame.cx, contentFrame.cy)
        val target = restFrame()
        val from = contentFrame
        val bv = ballView ?: return
        val bp = ballParams ?: return
        bv.inputEnabled = false
        animateBallWindow(from, target, SNAP_MS) {
            if (seq == opSeq) {
                contentFrame = target
                if (setLayoutFrame(bp, target)) update(bv, bp)
                bv.inputEnabled = true
            }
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
        opSeq++
        cancelFrameAnimation()
        // 收起动画被打断时，待提交的转屏动作仍要执行
        runAfterCollapse()

        val bv = ballView ?: return
        val bp = ballParams ?: return
        val pv = panelView
        val pp = panelParams
        bv.onDrawn = null
        pv?.onDrawn = null
        bv.expanded = false
        pv?.expanded = false

        if (expanded && pv != null && pp != null) {
            val home = restFrame()
            val host = panelFrameFor(home.cx, home.cy)
            setLayoutFrame(pp, host)
            update(pv, pp)
            pv.setContent(0, 0, host.size, 1f)
            pv.inputEnabled = true
            if (pv.visibility != View.VISIBLE) pv.visibility = View.VISIBLE
            contentFrame = host
            bv.inputEnabled = false
            if (bv.visibility != View.GONE) bv.visibility = View.GONE
            // 小球窗口也同步到新落点，收起时直接可用
            setLayoutFrame(bp, home)
            update(bv, bp)
            bv.setContent(0, 0, home.size, 0f)
        } else {
            expanded = false
            val ball = restFrame()
            setLayoutFrame(bp, ball)
            update(bv, bp)
            bv.setContent(0, 0, ball.size, 0f)
            bv.inputEnabled = true
            if (bv.visibility != View.VISIBLE) bv.visibility = View.VISIBLE
            if (pv != null && pv.visibility != View.GONE) pv.visibility = View.GONE
            pv?.inputEnabled = false
            contentFrame = ball
        }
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

    /**
     * 在固定的面板窗口里推进内容矩形和展开进度。
     * [from] / [to] 是屏幕坐标下的内容矩形，窗口几何始终取 [panelParams]（动画期间不变）。
     */
    private fun animateContent(
        from: Frame,
        to: Frame,
        fromFraction: Float,
        toFraction: Float,
        duration: Long,
        onEnd: () -> Unit
    ) {
        cancelFrameAnimation()
        val pv = panelView ?: return
        val pp = panelParams ?: return
        val host = Frame(pp.x, pp.y, pp.width)

        val render: (Float) -> Unit = { t ->
            val frame = Frame(
                x = (from.x + (to.x - from.x) * t).roundToInt(),
                y = (from.y + (to.y - from.y) * t).roundToInt(),
                size = (from.size + (to.size - from.size) * t).roundToInt()
            )
            contentFrame = frame
            pv.setContent(
                frame.x - host.x,
                frame.y - host.y,
                frame.size,
                fromFraction + (toFraction - fromFraction) * t
            )
        }
        startAnimator(render, duration, onEnd)
    }

    /** 吸边时整颗小球移动：窗口位置逐帧插值，内容始终居中于窗口。 */
    private fun animateBallWindow(
        from: Frame,
        to: Frame,
        duration: Long,
        onEnd: () -> Unit
    ) {
        cancelFrameAnimation()
        val bv = ballView ?: return
        val bp = ballParams ?: return
        val render: (Float) -> Unit = { t ->
            val frame = Frame(
                x = (from.x + (to.x - from.x) * t).roundToInt(),
                y = (from.y + (to.y - from.y) * t).roundToInt(),
                size = from.size
            )
            contentFrame = frame
            if (setLayoutFrame(bp, frame)) update(bv, bp)
        }
        startAnimator(render, duration, onEnd)
    }

    private fun startAnimator(render: (Float) -> Unit, duration: Long, onEnd: () -> Unit) {
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = duration
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { render(it.animatedValue as Float) }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false

            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
                if (frameAnimator === animator) frameAnimator = null
            }

            override fun onAnimationEnd(animation: Animator) {
                if (cancelled) return
                if (frameAnimator === animator) frameAnimator = null
                render(1f)
                onEnd()
            }
        })
        frameAnimator = animator
        animator.start()
    }

    private fun overlayParams(frame: Frame): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            frame.size,
            frame.size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // 注意：不能加 FLAG_NOT_TOUCHABLE，否则 Android 12+ 会把窗口 alpha 压到 0.8，整球被淡化
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = frame.x
            y = frame.y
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

        /** 开启悬浮球时把球摆到「通知栏控制条」行上方，球底与该行留的间距。 */
        const val PLACE_GAP_DP = 6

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
