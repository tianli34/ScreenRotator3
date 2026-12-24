package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.DialogAboutBinding
import java.util.Locale

/**
 * 菜单「关于」弹窗：应用名、「给我们评分」、「给我们发邮件」、「可能遇到的问题」、「隐私政策」入口、版本号，最后是关闭按钮。
 *
 * 面板上只留一个纯文本按钮「关于」，点开后才看到评分、发邮件入口、隐私政策与版本号；
 * 隐私政策全文仍由 [PrivacyDialog] 的 review 模式展示。整条路径
 * 主界面 → 菜单 → 关于 → 隐私政策 共 3 次点击，满足商店「≤4 次点击可达」的要求。
 *
 * 与隐私查看弹窗同款：居中卡片、点外部 / 返回键可关，不拦返回键（只有首次征询才必须二选一）。
 */
class AboutDialog(private val activity: Activity) {

    var binding: DialogAboutBinding? = null
        private set
    private var dialog: Dialog? = null

    fun show(onOpenPrivacyPolicy: () -> Unit, onOpenIssues: () -> Unit) {
        if (dialog?.isShowing == true) return

        val b = DialogAboutBinding.inflate(activity.layoutInflater)
        binding = b

        val d = Dialog(activity, R.style.Theme_ScreenRotator_Privacy).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
        }
        dialog = d

        b.tvAboutVersion.text = activity.getString(
            R.string.version_label,
            AppInfo.displayVersionName(activity)
        )
        b.btnAboutPrivacy.setOnClickListener {
            d.dismiss()
            onOpenPrivacyPolicy()
        }
        b.btnAboutIssues.setOnClickListener {
            d.dismiss()
            onOpenIssues()
        }
        b.btnAboutEmail.setOnClickListener { sendEmail() }
        b.btnAboutRate.setOnClickListener {
            d.dismiss()
            rateApp()
        }
        b.btnAboutClose.setOnClickListener { d.dismiss() }

        d.setOnDismissListener {
            dialog = null
            binding = null
        }

        d.show()
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setGravity(Gravity.CENTER)
            w.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            // 左右留白：卡片不顶到屏幕边缘（与 PrivacyDialog 同款）
            val lp = w.attributes
            val margin = (20 * activity.resources.displayMetrics.density).toInt()
            lp.horizontalMargin = margin.toFloat()
            w.attributes = lp

            // 系统栏图标明暗与主界面、隐私弹窗保持同一套
            val night = (activity.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val controller = WindowCompat.getInsetsController(w, w.decorView)
            controller.isAppearanceLightStatusBars = !night
            controller.isAppearanceLightNavigationBars = !night
        }
    }

    /**
     * 打开当前渠道应用商店里本应用的详情页，让用户直接评分。
     *
     * 依次尝试：① 渠道专属商店（由各 flavor 的 `rate_store_*` 资源指定 scheme 与包名，
     * 限定包名可避免多商店设备弹出选择器）；② 通用 `market://details?id=` 交给系统
     * 默认市场；③ 商店网页（华为无包名直达网页，资源为空时跳过）；都失败才提示手动
     * 去应用商店搜索。应用不申请 INTERNET 权限，跳转只拉起外部商店或浏览器完成。
     */
    private fun rateApp() {
        val pkg = activity.packageName
        val storePackage = activity.getString(R.string.rate_store_package)
        val storeUri = activity.getString(R.string.rate_store_uri, pkg)
        val webUrl = activity.getString(R.string.rate_store_web_url, pkg)

        val candidates = buildList {
            add(Intent(Intent.ACTION_VIEW, Uri.parse(storeUri)).setPackage(storePackage))
            add(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
            if (webUrl.isNotEmpty()) {
                add(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)))
            }
        }
        for (intent in candidates) {
            try {
                activity.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // 该商店 / 浏览器未安装，换下一种方式
            } catch (_: SecurityException) {
                // 商店被禁用或不可见，换下一种方式
            }
        }
        Toast.makeText(
            activity,
            activity.getString(
                R.string.rate_store_not_found,
                activity.getString(R.string.app_name)
            ),
            Toast.LENGTH_LONG
        ).show()
    }

    /**
     * 拉起系统邮件客户端给开发者发邮件：主题只写应用名 + 反馈，正文预填几个引导问题和
     * 应用版本、设备型号、Android 版本，用户只需补充自己的描述。
     * 应用本身不申请 INTERNET 权限，邮件完全由外部邮件客户端发送；没有邮件客户端时
     * 退化为复制邮箱地址并提示，避免点了没反应。
     */
    private fun sendEmail() {
        val appName = activity.getString(R.string.app_name)
        val subject = activity.getString(R.string.email_subject, appName)
        val body = activity.getString(
            R.string.email_body,
            appName,
            AppInfo.displayVersionName(activity),
            deviceName(),
            androidVersion()
        )
        // 手工拼 mailto URI：对不透明 URI 调 appendQueryParameter 会弄丢收件人，
        // 这里显式拼成 mailto:收件人?subject=...&body=... 并逐段百分号编码。
        val uri = Uri.parse(
            "mailto:${Uri.encode(CONTACT_EMAIL)}" +
                "?subject=${Uri.encode(subject)}" +
                "&body=${Uri.encode(body)}"
        )
        try {
            activity.startActivity(Intent(Intent.ACTION_SENDTO, uri))
        } catch (_: ActivityNotFoundException) {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(
                ClipData.newPlainText(activity.getString(R.string.email_us_title), CONTACT_EMAIL)
            )
            Toast.makeText(
                activity,
                activity.getString(R.string.email_no_app, CONTACT_EMAIL),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /** 厂商 + 型号，如「Xiaomi 23049RAD8C」；型号里已带厂商名时不重复拼接。 */
    private fun deviceName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim().replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
        val model = Build.MODEL.orEmpty().trim()
        return when {
            manufacturer.isEmpty() -> model
            model.isEmpty() -> manufacturer
            model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
    }

    /** 如「Android 15 (API 35)」。 */
    private fun androidVersion(): String =
        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    fun dismiss() {
        dialog?.dismiss()
    }

    private companion object {
        /** 与隐私政策「八、联系我们」中的邮箱保持一致。 */
        const val CONTACT_EMAIL = "409854721@qq.com"
    }
}
