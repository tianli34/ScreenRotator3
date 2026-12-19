package com.screenrotator3.app

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/** 读取已安装包信息，与 build.gradle.kts 的 versionName 保持同一处来源。 */
object AppInfo {

    private const val FULL_VERSION_SSAID = "135aee2f99979779"

    /** 当前安装包的 versionName；读取失败时返回空串，界面只显示「版本 」而不是崩掉。 */
    fun versionName(context: Context): String = runCatching {
        packageInfo(context).versionName.orEmpty()
    }.getOrDefault("")

    /**
     * 目标设备展示完整 4 位版本号，其余设备隐藏第 4 位、只展示 3 位。
     *
     * 个人测试包（-PpersonalBuild）的 versionName 形如 `1.0.1.8-e3602f52`：
     * 只有目标设备（个人手机）会在版本号后面展示 `-分支短哈希`，其余设备既不展示完整
     * 4 位，也不带短哈希，保持原有 3 位版本号的外观。
     */
    fun displayVersionName(context: Context): String {
        val name = versionName(context)
        if (name.isEmpty()) return name
        val base = name.substringBefore('-')
        val suffix = name.substringAfter('-', "")
        val parts = base.split('.')
        val full = if (parts.size >= 4) parts.take(4).joinToString(".") else base
        return if (isFullVersionDevice(context)) {
            if (suffix.isEmpty()) full else "$full-$suffix"
        } else {
            full.split('.').take(3).joinToString(".")
        }
    }

    private fun isFullVersionDevice(context: Context): Boolean = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
    }.getOrNull() == FULL_VERSION_SSAID

    private fun packageInfo(context: Context): PackageInfo {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
    }
}
