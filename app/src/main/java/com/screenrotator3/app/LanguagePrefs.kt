package com.screenrotator3.app

import android.content.Context

/**
 * 界面语言模式。
 *
 * - [SYSTEM]：跟随系统（默认）。系统语言有对应资源目录（values-xx）就用它，没有则回落 values/。
 * - [DEFAULT]：强制回退到默认语言（values/ 的英文原文）。用于系统语言命中了质量不佳 /
 *   机器翻译的资源目录时，一键跳过所有 values-xx，所有界面文案回到默认英文。
 *
 * 与外观偏好分开存：切换语言不会改动方向、主题等任何其它设置。
 */
enum class LanguageMode(val key: String) {
    SYSTEM("system"),
    DEFAULT("default");

    companion object {
        fun fromKey(key: String?): LanguageMode =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

object LanguagePrefs {
    private const val FILE = "language"
    private const val KEY_MODE = "mode"

    fun load(context: Context): LanguageMode = LanguageMode.fromKey(
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_MODE, null)
    )

    fun save(context: Context, mode: LanguageMode) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.key)
            .apply()
    }
}
