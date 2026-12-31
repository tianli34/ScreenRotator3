package com.screenrotator3.app.widget

import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver

/**
 * 固定尺寸小部件 Receiver 基类。
 *
 * 每个具体子类绑定一个 [WidgetVariant]，并在清单中指向对应 `resizeMode="none"` 的 provider XML。
 */
abstract class BaseRotationWidgetReceiver(
    private val variant: WidgetVariant,
) : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RotationWidget(variant)
}

/** 快捷模式 2×1（沿用历史类名，桌面上已有的小部件实例继续有效并固定为 2×1）。 */
class RotationWidgetReceiver : BaseRotationWidgetReceiver(WidgetVariant.ROW_2X1)

/** 简洁开关 1×1。 */
class WidgetTinyReceiver : BaseRotationWidgetReceiver(WidgetVariant.TINY_1X1)

/** 快捷模式 4×1。 */
class WidgetWideRowReceiver : BaseRotationWidgetReceiver(WidgetVariant.ROW_4X1)

/** 方向网格 2×1（四方向、无开关；沿用历史类名，桌面上已有的 2×2 旧实例升级后仍能正常渲染）。 */
class WidgetGridReceiver : BaseRotationWidgetReceiver(WidgetVariant.GRID_2X1)

/** 完整面板 4×2。 */
class WidgetWideGridReceiver : BaseRotationWidgetReceiver(WidgetVariant.GRID_4X2)

/** 全部固定尺寸小部件的注册表：刷新、添加与展示顺序的唯一数据源。 */
object WidgetCatalog {
    data class Entry(
        val variant: WidgetVariant,
        val receiverClass: Class<out BaseRotationWidgetReceiver>,
        val cellsWide: Int,
        val cellsHigh: Int,
    )

    val entries: List<Entry> = listOf(
        Entry(WidgetVariant.TINY_1X1, WidgetTinyReceiver::class.java, 1, 1),
        Entry(WidgetVariant.ROW_2X1, RotationWidgetReceiver::class.java, 2, 1),
        Entry(WidgetVariant.ROW_4X1, WidgetWideRowReceiver::class.java, 4, 1),
        Entry(WidgetVariant.GRID_2X1, WidgetGridReceiver::class.java, 2, 1),
        Entry(WidgetVariant.GRID_4X2, WidgetWideGridReceiver::class.java, 4, 2),
    )

    fun entryFor(variant: WidgetVariant): Entry =
        entries.first { it.variant == variant }
}
