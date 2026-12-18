package com.screenrotator3.app

import android.content.Context
import java.util.Locale

/**
 * 应用内语言。只有两种，所以设置面板不提供「跟随系统」——默认值只在没落盘时
 * 按系统语言定一次（中文系统落到简体中文，其余落到英文），之后完全由用户选择决定。
 *
 * [key] 是落盘标识，稳定不变（`en` / `zh`），与界面文案彻底分离；
 * [locale] 是对应的 Locale，非空——界面语言总能明确写进 Configuration。
 *
 * 简体中文用 zh-CN 而不是裸 zh：现在只有 values-zh 时 zh-CN 会正常回落到它；
 * 将来加了 values-zh-rTW，选「简体中文」也不会被繁体资源抢走。
 *
 * 新增语种：加一项枚举 + 一份 values-xx/strings.xml + 设置面板语言段加一段。
 */
enum class AppLanguage(val key: String, val locale: Locale) {
    ENGLISH("en", Locale.ENGLISH),
    CHINESE("zh", Locale.SIMPLIFIED_CHINESE);

    companion object {
        fun fromKey(key: String?): AppLanguage? =
            entries.firstOrNull { it.key == key }

        /** 初始语言：中文环境用简体中文，其余一律英文。 */
        fun forSystem(locale: Locale): AppLanguage =
            if (locale.language == "zh") CHINESE else ENGLISH
    }
}

/**
 * 语言偏好。与 [ThemePrefs] 一样一个文件一个 object，不引入新依赖。
 *
 * 用 apply() 落盘：写入先发生在内存里，紧接着的 recreate() 一定读得到新值。
 */
object LanguagePrefs {
    private const val FILE = "language"
    private const val KEY_LANGUAGE = "language"

    fun load(context: Context): AppLanguage {
        val saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, null)
        // 未落盘，或旧版本留下的 "system"：按系统语言给初始值
        return AppLanguage.fromKey(saved)
            ?: AppLanguage.forSystem(context.resources.configuration.locales[0])
    }

    fun save(context: Context, language: AppLanguage) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language.key)
            .apply()
    }
}
