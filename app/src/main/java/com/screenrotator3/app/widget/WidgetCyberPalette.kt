package com.screenrotator3.app.widget

import androidx.annotation.ColorInt

/**
 * 赛博朋克小部件固定霓虹色板。
 *
 * 小部件刻意不跟随 Material You 动态取色：深空蓝黑底盘 + 电光青主霓虹 + 品红点缀是这套
 * 视觉的核心识别，固定色能保证在任何壁纸和系统主题下对比度与气质一致。
 */
object WidgetCyberPalette {
    /** 主霓虹电光青：选中描边、底灯、开启光晕。 */
    @ColorInt val CYAN: Int = 0xFF00F0FF.toInt()

    /** 冰青白：选中键帽内的图标，避免青底青图标糊成一片。 */
    @ColorInt val ICON_ON: Int = 0xFFE6FDFF.toInt()

    /** 未选中图标钢蓝灰：在深色键帽上保持充足可读性。 */
    @ColorInt val ICON_OFF: Int = 0xFFA6C0D4.toInt()

    /** 赛博品红：左上角双联灯带与选中键右上角微标。 */
    @ColorInt val MAGENTA: Int = 0xFFFF2E93.toInt()

    /** 未选中底灯与装饰线。 */
    @ColorInt val LED_OFF: Int = 0xFF355873.toInt()

    /** 顶部导轨弱信号条。 */
    @ColorInt val RAIL_DIM: Int = 0xFF3A6E8C.toInt()

    /** 权限缺失的琥珀警示色。 */
    @ColorInt val AMBER: Int = 0xFFFFB020.toInt()
}
