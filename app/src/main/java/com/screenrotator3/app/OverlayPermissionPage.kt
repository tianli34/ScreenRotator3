package com.screenrotator3.app

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * 把用户送到「本应用的悬浮窗开关」那一页。
 *
 * 原生做法只有一个 intent：
 * `Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg"))`。
 * 在 AOSP / Pixel / 大部分接近原生的 ROM 上它直达本应用的「显示在其他应用上层」开关页。
 *
 * 问题出在 ROM 这一层：这个 action 的落点由系统设置决定，厂商可以改写。MIUI / HyperOS 的
 * SecurityCenter 接管了它，却**不看** intent 里的 package 数据，于是用户被丢进
 * 「所有应用」的总列表，得在一长串里自己翻到本应用 —— 这就是「不够精准」的来源。
 * 系统没有提供更细的原生接口（悬浮窗权限也无法由应用自己授予），只能按 ROM 分流。
 *
 * 因此这里按「最精确 → 最兜底」的顺序逐个尝试，第一个能落地的就停：
 * 1. MIUI / HyperOS：`miui.intent.action.APP_PERM_EDITOR` + `extra_pkgname`，
 *    落到本应用的权限管理页 —— 悬浮窗开关就在这一页里，不必在所有应用里找。
 *    这个组件只在 MIUI 系上存在，别的 ROM 上会被 [start] 直接跳过，所以不用先判断厂商。
 * 2. 原生 per-app：上面那条走不通时（非 MIUI、或厂商改了组件名）用回标准写法。
 * 3. 总列表：连 per-app 都不认的老 ROM，至少把人送到能开权限的地方，不能「点了没反应」。
 */
object OverlayPermissionPage {

    /** 打开本应用的悬浮窗开关页；失败到最后一档都没有落点时返回 false。 */
    fun open(activity: Activity): Boolean {
        for (intent in candidates(activity)) {
            if (start(activity, intent)) return true
        }
        return false
    }

    private fun candidates(activity: Activity): List<Intent> = listOfNotNull(
        // MIUI 的旧版本用 AppPermissionsEditorActivity，新版本（含 HyperOS）用 PermissionsEditorActivity。
        // 两个类名都不存在的 ROM 上 resolveActivity 返回 null，会被跳过。
        miuiEditor(activity, "com.miui.permcenter.permissions.PermissionsEditorActivity"),
        miuiEditor(activity, "com.miui.permcenter.permissions.AppPermissionsEditorActivity"),
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${activity.packageName}")
        ),
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
    )

    private fun miuiEditor(activity: Activity, className: String): Intent =
        Intent(ACTION_MIUI_PERM_EDITOR).apply {
            component = ComponentName(SECURITY_CENTER, className)
            // MIUI 靠这个 extra 决定编辑哪个应用，少了它就只是打开一个空壳页面
            putExtra(EXTRA_PKG_NAME, activity.packageName)
        }

    /**
     * 先问包管理器有没有接收者，再真正 startActivity。
     *
     * 两步都要：`resolveActivity` 挡掉「组件不存在」（非 MIUI 上的常态），
     * `runCatching` 挡掉「存在但没导出 / 被策略拦下」（SecurityException），
     * 两者都不能让异常冒到 UI 层 —— 跳设置失败只是少一次便利，不该崩一次界面。
     */
    private fun start(activity: Activity, intent: Intent): Boolean {
        if (activity.packageManager.resolveActivity(intent, 0) == null) return false
        return runCatching { activity.startActivity(intent) }.isSuccess
    }

    private const val ACTION_MIUI_PERM_EDITOR = "miui.intent.action.APP_PERM_EDITOR"
    private const val SECURITY_CENTER = "com.miui.securitycenter"
    private const val EXTRA_PKG_NAME = "extra_pkgname"
}
