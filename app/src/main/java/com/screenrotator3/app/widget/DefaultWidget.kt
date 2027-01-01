package com.screenrotator3.app.widget

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.unit.ColorProvider
import com.screenrotator3.app.R
import com.screenrotator3.app.RotationMode
import com.screenrotator3.app.RotationService

/**
 * 默认风格（跟随应用主题）的配色与形状。
 *
 * 形状用 drawable（亮 / 暗各一套，颜色与 `values/colors.xml`、`values-night/colors.xml` 中的
 * surface / surfaceVariant / stroke / accent 一一对应）；图标颜色用固定色值。
 * 不能直接引用 `@color`：桌面进程解析 RemoteViews 资源时用的是桌面的配置，拿不到应用的强制亮 / 暗设置。
 */
private class DefaultPalette(dark: Boolean) {
    val chassis = if (dark) R.drawable.widget_default_chassis_dark else R.drawable.widget_default_chassis_light
    val key = if (dark) R.drawable.widget_default_key_dark else R.drawable.widget_default_key_light
    val keyOn = if (dark) R.drawable.widget_default_key_on_dark else R.drawable.widget_default_key_on_light
    val iconOff = ColorProvider(Color(if (dark) 0xFF9AA1AE else 0xFF6B7280))
    val iconOn = ColorProvider(Color(0xFFFFFFFF))
    val warn = ColorProvider(Color(if (dark) 0xFFFFC46B else 0xFFB7791F))
}

private val LightDefaultPalette = DefaultPalette(dark = false)
private val DarkDefaultPalette = DefaultPalette(dark = true)

/**
 * 默认风格尺寸：图标固定 22dp（1×1 电源符号 26dp），不随宿主尺寸缩放——
 * 键帽本身铺满格子，图标只做固定大小的居中（避免 dea2cb01 报告中 D1 的图标被压小问题）。
 */
private val DefaultIconSize = 22.dp
private val DefaultTinyIconSize = 26.dp

/** 默认风格：跟随应用主题的底盘 + 圆角键帽。交互与 [NeonWidgetContent] / [HudWidgetContent] 共用同一套点击链路。 */
@androidx.compose.runtime.Composable
internal fun DefaultWidgetContent(
    variant: WidgetVariant,
    state: RotationWidgetState,
    hasPermission: Boolean,
    dark: Boolean,
) {
    val palette = if (dark) DarkDefaultPalette else LightDefaultPalette
    val isTiny = variant == WidgetVariant.TINY_1X1

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(ImageProvider(palette.chassis)),
        contentAlignment = Alignment.Center,
    ) {
        when {
            !hasPermission -> DefaultPermissionPrompt(
                palette = palette,
                modifier = GlanceModifier.fillMaxSize().padding(6.dp),
            )
            isTiny -> DefaultTinyToggle(
                state = state,
                palette = palette,
                modifier = GlanceModifier.fillMaxSize().padding(6.dp),
            )
            else -> {
                val modes = when (variant) {
                    WidgetVariant.GRID_2X1 -> WidgetModes.grid
                    WidgetVariant.ROW_2X1 -> WidgetModes.compact
                    else -> WidgetModes.wide
                }
                // 底层：铺满整宽的透明热区（首尾相接，键间无死区）；上层：纯视觉键帽行，不挂点击。
                ModeHitRow(
                    state = state,
                    modes = modes,
                    modifier = GlanceModifier.fillMaxSize().padding(vertical = 6.dp),
                )
                DefaultModeVisualRow(
                    state = state,
                    modes = modes,
                    palette = palette,
                    modifier = GlanceModifier.fillMaxSize().padding(6.dp),
                )
            }
        }
    }
}

/** 纯视觉键帽行（不挂 clickable / semantics，触摸交给底层 [ModeHitRow]）。 */
@androidx.compose.runtime.Composable
private fun DefaultModeVisualRow(
    state: RotationWidgetState,
    modes: List<RotationMode>,
    palette: DefaultPalette,
    modifier: GlanceModifier,
) {
    val isGrid = modes == WidgetModes.grid
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        modes.forEachIndexed { index, mode ->
            // 快捷行：键间 4dp Spacer；方向网格：四键无 Spacer，每键左右各 2dp 内缩，视觉间距同为 4dp
            if (!isGrid && index > 0) Spacer(GlanceModifier.width(4.dp))
            val selected = if (mode == RotationMode.AUTO) {
                !state.active
            } else {
                state.active && state.mode == mode
            }
            Box(
                modifier = GlanceModifier
                    .defaultWeight()
                    .fillMaxHeight()
                    .padding(horizontal = if (isGrid) 2.dp else 0.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(ImageProvider(if (selected) palette.keyOn else palette.key)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(widgetIconRes(mode)),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(if (selected) palette.iconOn else palette.iconOff),
                        modifier = GlanceModifier.size(DefaultIconSize),
                    )
                }
            }
        }
    }
}

/** 1×1：整块圆角键帽，开启为主题蓝底 + 白色粗电源符号，关闭为 surfaceVariant 底 + 灰色待机符号。 */
@androidx.compose.runtime.Composable
private fun DefaultTinyToggle(
    state: RotationWidgetState,
    palette: DefaultPalette,
    modifier: GlanceModifier,
) {
    val ctx = LocalContext.current
    val shown = if (state.active) state.mode else state.lastActive
    val description = if (state.active) {
        ctx.getString(R.string.widget_tiny_on_desc, ctx.getString(widgetTextLabelRes(shown)))
    } else {
        ctx.getString(R.string.widget_tiny_off_desc)
    }
    Box(
        modifier = modifier
            .clickable(widgetClickAction(ctx, RotationService.widgetToggleIntent(ctx)))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ImageProvider(if (state.active) palette.keyOn else palette.key)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(
                    if (state.active) R.drawable.ic_power_standby_on else R.drawable.ic_power_standby
                ),
                contentDescription = null,
                colorFilter = ColorFilter.tint(if (state.active) palette.iconOn else palette.iconOff),
                modifier = GlanceModifier.size(DefaultTinyIconSize),
            )
        }
    }
}

/** 缺少悬浮窗权限：整块键帽显示琥珀警示图标，点击前往授权。 */
@androidx.compose.runtime.Composable
private fun DefaultPermissionPrompt(
    palette: DefaultPalette,
    modifier: GlanceModifier,
) {
    val ctx = LocalContext.current
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${ctx.packageName}"),
    )
    Box(
        modifier = modifier
            .background(ImageProvider(palette.key))
            .clickable(actionStartActivity(intent))
            .semantics { contentDescription = ctx.getString(R.string.widget_grant_desc) },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_alert),
            contentDescription = null,
            colorFilter = ColorFilter.tint(palette.warn),
            modifier = GlanceModifier.size(DefaultIconSize),
        )
    }
}
