package com.screenrotator3.app

import android.content.Context
import android.graphics.Color
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import kotlin.math.roundToInt

/** 线性混合两个 ARGB 颜色（含 alpha），用于状态切换时的颜色过渡。 */
fun blendColor(from: Int, to: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    fun mix(a: Int, b: Int) = (a + (b - a) * f).roundToInt()
    return Color.argb(
        mix(Color.alpha(from), Color.alpha(to)),
        mix(Color.red(from), Color.red(to)),
        mix(Color.green(from), Color.green(to)),
        mix(Color.blue(from), Color.blue(to))
    )
}

fun Context.dp(value: Float): Int =
    (value * resources.displayMetrics.density).roundToInt()

fun Context.dp(value: Int): Int = dp(value.toFloat())

/**
 * 在没有本应用 View 可调用 `View.performHapticFeedback` 的入口补一次轻触振动：
 * 通知栏控制条（RemoteViews 的点击由系统通知栏接管）与桌面快捷方式（启动器拉起透明中转页）。
 * 依赖普通权限 VIBRATE；系统「触感反馈」总开关关闭时保持安静。
 */
@Suppress("DEPRECATION")
fun Context.hapticTick() {
    // HAPTIC_FEEDBACK_ENABLED 在新 SDK 中标记弃用，但读这个键仍是系统「触感反馈」总开关
    if (Settings.System.getInt(contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return
    val vibrator = getSystemService(Vibrator::class.java) ?: return
    if (!vibrator.hasVibrator()) return
    runCatching { vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)) }
}
