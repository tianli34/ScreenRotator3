package com.screenrotator3.app.widget

import android.content.Context
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.glance.unit.ColorProvider
import com.screenrotator3.app.DisplayContext
import com.screenrotator3.app.R

/**
 * 「默认」风格小部件的色板：直接取应用主题色（`values/colors.xml` 与 `values-night/colors.xml`
 * 的 surface / accent 那一套），与主界面 Bento 方向卡、设置面板的选择器同源。
 *
 * 与 [WidgetCyberPalette] 的固定色不同，这里刻意不写死hex：色值在 [resolve] 里从应用进程
 * 按 [com.screenrotator3.app.ThemePrefs]（跟随系统 / 浅色 / 深色）解析成普通颜色整数，
 * 再以 `ColorProvider(Color(int))` 喂给 Glance。
 *
 * 之所以不直接用 `ColorProvider(@ColorRes)` 或引用 `@color` 的 shape drawable：
 * 小部件的 RemoteViews 由桌面进程按**桌面侧**的配置解析资源，用户在应用内强制浅色 /
 * 深色（与系统相反）时就会取到反主题的颜色，预览页（应用进程、已套应用主题）与桌面
 * 真实显示还会对不上。在应用进程解析成整数后，桌面只拿到最终色值，与选哪个应用主题无关。
 */
data class WidgetThemePalette(
    /** 底盘背景：`@color/surface`。 */
    @ColorInt val surface: Int,
    /** 未选中键帽背景：`@color/surface_variant`。 */
    @ColorInt val surfaceVariant: Int,
    /** 描边色（底盘与未选中键帽的 1dp 边）：`@color/stroke`。 */
    @ColorInt val stroke: Int,
    /** 选中键帽整块填充：`@color/accent`。 */
    @ColorInt val accent: Int,
    /** 选中键帽上的图标：`@color/on_accent`。 */
    @ColorInt val onAccent: Int,
    /** 未选中图标：`@color/text_secondary`（主界面方向卡未选中时字形轮廓同色）。 */
    @ColorInt val iconMuted: Int,
    /** 缺权限警告图标：`@color/warn`。 */
    @ColorInt val warn: Int,
    /** 缺权限警告底：`@color/warn_container`。 */
    @ColorInt val warnContainer: Int,
) {
    val surfaceColor: ColorProvider get() = ColorProvider(Color(surface))
    val surfaceVariantColor: ColorProvider get() = ColorProvider(Color(surfaceVariant))
    val strokeColor: ColorProvider get() = ColorProvider(Color(stroke))
    val accentColor: ColorProvider get() = ColorProvider(Color(accent))
    val onAccentColor: ColorProvider get() = ColorProvider(Color(onAccent))
    val iconMutedColor: ColorProvider get() = ColorProvider(Color(iconMuted))
    val warnColor: ColorProvider get() = ColorProvider(Color(warn))
    val warnContainerColor: ColorProvider get() = ColorProvider(Color(warnContainer))

    companion object {
        /**
         * 按应用外观偏好解析一套主题色。调用方须传应用上下文（内部会再取 applicationContext 并套
         * [DisplayContext]，把强制浅色 / 深色写进 Configuration 的夜间位）。
         *
         * 不要放进重组热路径：套 [DisplayContext] 会生成一套 Resources，只在小部件会话启动、
         * 应用主题变化（见 RotationWidgetRepository.observeThemePalette）时解析即可。
         */
        fun resolve(context: Context): WidgetThemePalette {
            val themed = DisplayContext.wrap(context.applicationContext)
            fun color(@ColorRes res: Int): Int = ContextCompat.getColor(themed, res)
            return WidgetThemePalette(
                surface = color(R.color.surface),
                surfaceVariant = color(R.color.surface_variant),
                stroke = color(R.color.stroke),
                accent = color(R.color.accent),
                onAccent = color(R.color.on_accent),
                iconMuted = color(R.color.text_secondary),
                warn = color(R.color.warn),
                warnContainer = color(R.color.warn_container),
            )
        }
    }
}
