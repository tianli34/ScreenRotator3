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
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.DialogAboutBinding

/**
 * 菜单「关于」弹窗：应用名、版本号、隐私政策入口与「给我们发邮件」。
 *
 * 面板上只留一个纯文本按钮「关于」，点开后才看到版本号、隐私政策与发邮件入口；
 * 隐私政策全文仍由 [PrivacyDialog] 的 review 模式展示。整条路径
 * 主界面 → 菜单 → 关于 → 隐私政策 共 3 次点击，满足商店「≤4 次点击可达」的要求。
 *
 * 与隐私查看弹窗同款：居中卡片、点外部 / 返回键可关，不拦返回键（只有首次征询才必须二选一）。
 */
class AboutDialog(private val activity: Activity) {

    var binding: DialogAboutBinding? = null
        private set
    private var dialog: Dialog? = null

    fun show(onOpenPrivacyPolicy: () -> Unit) {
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
        b.btnAboutEmail.setOnClickListener { sendEmail() }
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
     * 拉起系统邮件客户端给开发者发邮件：带上收件人与主题（应用名 + 版本号），正文留给用户自己写。
     * 应用本身不申请 INTERNET 权限，邮件完全由外部邮件客户端发送；没有邮件客户端时
     * 退化为复制邮箱地址并提示，避免点了没反应。
     */
    private fun sendEmail() {
        val subject = activity.getString(
            R.string.email_subject,
            activity.getString(R.string.app_name),
            AppInfo.displayVersionName(activity)
        )
        val uri = Uri.parse("mailto:$CONTACT_EMAIL").buildUpon()
            .appendQueryParameter("subject", subject)
            .build()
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

    fun dismiss() {
        dialog?.dismiss()
    }

    private companion object {
        /** 与隐私政策「八、联系我们」中的邮箱保持一致。 */
        const val CONTACT_EMAIL = "409854721@qq.com"
    }
}
