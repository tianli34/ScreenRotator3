package com.screenrotator3.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast

/**
 * 把用户送到「本应用的悬浮窗开关」那一页。
 *
 * 先分清两个容易混的权限 —— 它们是**两个独立开关，不能互相替代**：
 *
 * - `SYSTEM_ALERT_WINDOW`：系统设置里叫「显示在其他应用的上层」/「允许显示在其他应用的上层」。
 *   这才是本应用那个 1×1 透明悬浮窗需要的东西，`Settings.canDrawOverlays()` 查的也是它。
 * - MIUI / HyperOS「其他权限」里的「显示悬浮窗」（appops 里那条 `MIUIOP`）：厂商自己的一套开关，
 *   跟前者无关。把它打开，`canDrawOverlays()` 依旧返回 false，悬浮窗照样创建失败。
 *   真机实测：`SYSTEM_ALERT_WINDOW=deny` 时「显示悬浮窗」是绿的，两者各管各的。
 *
 * 所以落点必须是前者。哪怕要多点一层页面，也不能把人送到那个看起来很像、其实无关的开关上。
 *
 * 落点由 ROM 决定，按「最精确 → 兜底」逐个尝试，第一个能拉起的就停：
 * 1. `android.settings.MANAGE_APP_OVERLAY_PERMISSION` + `package:` —— Settings 里应用级的那个页面
 *    （标题「允许显示在其他应用的上层」），整个页面只有本应用这一个开关。这个 action 没有公开
 *    常量，但 HyperOS 与较新的 AOSP Settings 都注册了它；真机实测（HyperOS 3.0.5）直达本应用。
 * 2. 原生 `ACTION_MANAGE_OVERLAY_PERMISSION` + `package:` —— 老 AOSP 上的等价写法。
 *    HyperOS 会忽略 package 数据、落到总列表，所以只能排在第二。
 * 3. 只带 action 的总列表 —— 最后一档，至少把人送到能开权限的地方，不能「点了没反应」。
 *
 * Android 16 Google Play 镜像（SettingsGoogle）上的实测结论，别再重复踩：
 * - 第一档对应的 `Settings$AppDrawOverlaySettingsActivity` 在清单里声明了
 *   `android.permission.INTERNAL_SYSTEM_WINDOW`（signature|privileged），第三方应用一拉起就
 *   抛 SecurityException（logcat：`Permission Denial ... requires INTERNAL_SYSTEM_WINDOW`）。
 *   只有 shell / 系统 uid 能直达，所以「补个 extra 就能修好」那条路走不通 —— 实测给两个带
 *   package 的 Intent 加上 `android.provider.extra.APP_PACKAGE` 后，从应用里依旧落总列表。
 * - 第二档的 `Settings$OverlaySettingsActivity` 是导出的，但它的 SPA 页面无视 `package:` 数据，
 *   直接转发到「Display over other apps」总列表，没有第三方可达的深链能直达单应用页。
 * 所以在这类 ROM 上只能落到总列表：列表按字母排，本应用沉在底部，给一句提示免得用户找不到。
 */
object OverlayPermissionPage {

    /** 打开本应用的悬浮窗开关页；三档都拉不起来时返回 false。 */
    fun open(activity: Activity): Boolean {
        val pkg = activity.packageName
        candidates(pkg).forEachIndexed { index, intent ->
            if (start(activity, intent)) {
                // 第一档被拒，说明这个 ROM 不让我们直达单应用页，后两档只能到总列表（或干脆没
                // 直达能力），提示一句「在列表里找本应用」——在直达单应用页的 ROM 上第一档就成了，
                // 不会走到这里
                if (index > 0) showListHint(activity)
                return true
            }
        }
        return false
    }

    private fun candidates(pkg: String): List<Intent> = listOf(
        Intent(ACTION_MANAGE_APP_OVERLAY_PERMISSION, Uri.parse("package:$pkg")),
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg")),
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
    )

    /** 列表里显示的是桌面名（`app_name`），提示里也用同一个，用户才能对上号。 */
    private fun showListHint(activity: Activity) {
        val label = runCatching {
            activity.applicationInfo.loadLabel(activity.packageManager).toString()
        }.getOrDefault(activity.getString(R.string.app_name))
        Toast.makeText(
            activity,
            activity.getString(R.string.toast_overlay_find_in_list, label),
            Toast.LENGTH_LONG
        ).show()
    }

    /**
     * 直接 startActivity，失败就换下一档，不先做 resolveActivity 预判。
     *
     * 预判在这种场景反而是风险：这几档都是隐式 intent，`resolveActivity` 对
     * `CATEGORY_DEFAULT` 过滤器的匹配比 `startActivity` 更挑剔，一旦误判成「没有接收者」，
     * 就会跳过一个本来能用的落点、直接掉到总列表。接收者不存在时抛的
     * `ActivityNotFoundException`（非 HyperOS 上第一档的常态）与被策略拦下的 `SecurityException`
     * 都只是少一次便利，吞掉即可，不该崩一次界面。
     */
    private fun start(activity: Activity, intent: Intent): Boolean =
        runCatching { activity.startActivity(intent) }.isSuccess

    /** Settings 的应用级覆盖层页。没有公开常量，AOSP 与 HyperOS 的清单里都是这个字符串。 */
    private const val ACTION_MANAGE_APP_OVERLAY_PERMISSION =
        "android.settings.MANAGE_APP_OVERLAY_PERMISSION"
}
