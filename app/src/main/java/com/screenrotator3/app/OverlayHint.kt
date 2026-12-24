package com.screenrotator3.app

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * 应用自己绘制的轻提示浮层。
 *
 * 为什么不用系统 Toast：应用界面不在前台时（服务进程里）调用的 Toast 在部分 ROM 上会被拦截，
 * 实测 HyperOS 上长按关闭悬浮球后系统 Toast 不出现。此时本应用已持有悬浮窗权限（悬浮球正显示），
 * 直接挂一条 TYPE_APPLICATION_OVERLAY 的提示，在任何界面之上都能看到。
 *
 * 窗口不挡触摸、不抢焦点，短暂停留后淡出并自行摘除。只持有应用 Context 的窗口管理器与主线程
 * Handler：关闭悬浮球后若服务随之退出，提示仍会按定时消失。
 */
object OverlayHint {
    private const val TAG = "OverlayHint"
    private const val FADE_IN_MS = 160L
    private const val FADE_OUT_MS = 240L
    private const val HOLD_MS = 2_000L
    private const val BOTTOM_OFFSET_DP = 120
    private const val BG_COLOR = 0xE6171920.toInt()
    private const val TEXT_COLOR = Color.WHITE

    private val handler = Handler(Looper.getMainLooper())
    private var current: View? = null
    private var currentManager: WindowManager? = null
    private var dismissRunnable: Runnable? = null

    /** 显示一条轻提示；缺少悬浮窗权限或挂窗失败返回 false，调用方可回退到系统 Toast。 */
    fun show(context: Context, text: CharSequence): Boolean {
        val app = context.applicationContext
        if (!Settings.canDrawOverlays(app)) return false
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { show(app, text) }
            return true
        }
        removeCurrent()

        val wm = app.getSystemService(WindowManager::class.java) ?: return false
        val paddingH = app.dp(18f)
        val paddingV = app.dp(10f)
        val view = TextView(app).apply {
            this.text = text
            setTextColor(TEXT_COLOR)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(paddingH, paddingV, paddingH, paddingV)
            maxWidth = (app.resources.displayMetrics.widthPixels * 0.86f).toInt()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = app.dp(20f).toFloat()
                setColor(BG_COLOR)
            }
            alpha = 0f
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // 不抢焦点、不挡触摸；Android 12+ 会给 NOT_TOUCHABLE 的悬浮窗压一点透明度，对提示无碍
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = app.dp(BOTTOM_OFFSET_DP)
        }
        val added = try {
            wm.addView(view, params)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "添加轻提示浮层失败", t)
            false
        }
        if (!added) return false

        current = view
        currentManager = wm
        view.animate().alpha(1f).setDuration(FADE_IN_MS).start()
        val runnable = Runnable { fadeOutAndRemove(view, wm) }
        dismissRunnable = runnable
        handler.postDelayed(runnable, FADE_IN_MS + HOLD_MS)
        return true
    }

    private fun fadeOutAndRemove(view: View, wm: WindowManager) {
        if (current !== view) return
        view.animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction {
            if (current === view) removeCurrent()
        }.start()
    }

    private fun removeCurrent() {
        dismissRunnable?.let { handler.removeCallbacks(it) }
        dismissRunnable = null
        val view = current ?: return
        val wm = currentManager
        current = null
        currentManager = null
        view.animate().cancel()
        if (wm != null) {
            runCatching { wm.removeView(view) }
                .onFailure { Log.w(TAG, "移除轻提示浮层失败", it) }
        }
    }
}
