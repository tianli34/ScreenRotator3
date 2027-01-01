package com.screenrotator3.app.widget

/**
 * 默认主题小部件色板：与应用主题（`values/colors.xml` / `values-night/colors.xml`）一一镜像。
 *
 * - 底盘 = `surface`，未选中键帽 = `surface_variant`，选中填充 = `accent`；
 * - 未选中图标 = `text_secondary`，选中图标 = `on_accent`，描边 = `stroke`；
 * - 缺权限警告 = `warn` / `warn_card`。
 *
 * 这里直接写死色值而不是让 Glance 在桌面进程里解析 `@color` 资源：资源解析走的是桌面进程的
 * Configuration，拿不到应用内「外观」偏好（用户在应用里强制深色、系统仍是浅色时，桌面进程会把
 * 小部件取回浅色版）。色值由 [forDark] 按当前解析出的深浅选取，并随应用主题偏好流实时切换，
 * 保证效果与应用内预览（走 `DisplayContext` 包装后的资源）一致。
 *
 * 改主题色时注意同步这一份常量与 `values/colors.xml`、`values-night/colors.xml`。
 */
data class WidgetDefaultPalette(
    // 以下均为 ARGB 色值（镜像 colors.xml），改色时与资源同步
    val chassis: Int,
    val chassisStroke: Int,
    val keyOff: Int,
    val keyOffStroke: Int,
    val accent: Int,
    val onAccent: Int,
    val iconOff: Int,
    val warn: Int,
    val warnCard: Int,
) {
    companion object {
        /** 浅色一套，镜像 `values/colors.xml`。 */
        val LIGHT = WidgetDefaultPalette(
            chassis = 0xFFFFFFFF.toInt(),
            chassisStroke = 0xFFE3E7EF.toInt(),
            keyOff = 0xFFF7F8FC.toInt(),
            keyOffStroke = 0xFFE3E7EF.toInt(),
            accent = 0xFF4368FF.toInt(),
            onAccent = 0xFFFFFFFF.toInt(),
            iconOff = 0xFF6B7280.toInt(),
            warn = 0xFFB7791F.toInt(),
            warnCard = 0xFFF6EFE4.toInt(),
        )

        /** 深色一套，镜像 `values-night/colors.xml`。 */
        val DARK = WidgetDefaultPalette(
            chassis = 0xFF1B1D23.toInt(),
            chassisStroke = 0xFF2C313B.toInt(),
            keyOff = 0xFF20232B.toInt(),
            keyOffStroke = 0xFF2C313B.toInt(),
            accent = 0xFF5B78FF.toInt(),
            onAccent = 0xFFFFFFFF.toInt(),
            iconOff = 0xFF9AA1AE.toInt(),
            warn = 0xFFFFC46B.toInt(),
            warnCard = 0xFF37312C.toInt(),
        )

        fun forDark(dark: Boolean): WidgetDefaultPalette = if (dark) DARK else LIGHT
    }
}
