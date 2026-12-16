package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.WindowManager
import com.screenrotator3.app.databinding.DialogPrivacyBinding

/**
 * 首次启动的隐私政策弹窗（应用宝等国内商店硬性要求）。
 *
 * 约束：
 * - 独立成文，不与用户协议混排；
 * - 「同意并继续」「不同意并退出」两个明确按钮，不使用含糊文案、不默认勾选；
 * - 不可通过点外部 / 返回键跳过 —— 必须先做出选择；
 * - 同意之前MainActivity 不会申请任何权限、不会拉起服务；
 * - 不同意直接退出应用（finish + 结束进程），不留一个「没同意却在跑」的状态。
 *
 * 正文取自 [R.string.privacy_body]，与线上隐私政策页逐字对应。
 */
class PrivacyDialog(private val activity: Activity) {

    var binding: DialogPrivacyBinding? = null
        private set
    private var dialog: Dialog? = null

    /** 已同意时从菜单再次查看：主按钮改成「关闭」，不再有退出语义。 */
    private var reviewMode: Boolean = false

    fun show(review: Boolean = false, onAgree: () -> Unit) {
        if (dialog?.isShowing == true) return
        reviewMode = review

        val b = DialogPrivacyBinding.inflate(activity.layoutInflater)
        binding = b

        val d = Dialog(activity, R.style.Theme_ScreenRotator_Privacy).apply {
            setContentView(b.root)
            setCancelable(false)
            setCanceledOnTouchOutside(false)
        }
        dialog = d

        b.privacyText.text = activity.getString(R.string.privacy_body)

        if (review) {
            b.btnAgree.setText(R.string.privacy_reopen_close)
            b.btnDecline.visibility = android.view.View.GONE
        } else {
            b.btnAgree.setText(R.string.privacy_agree)
            b.btnDecline.setText(R.string.privacy_decline)
            b.btnDecline.visibility = android.view.View.VISIBLE
        }

        b.btnAgree.setOnClickListener {
            if (!review) PrivacyConsent.accept(activity)
            d.dismiss()
            onAgree()
        }
        b.btnDecline.setOnClickListener {
            // 不同意：干净退出，不落任何「已同意」标记，下次启动会再次征询
            d.dismiss()
            activity.finish()
            android.os.Process.killProcess(android.os.Process.myPid())
            kotlin.system.exitProcess(0)
        }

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
            // 左右留白：卡片不顶到屏幕边缘
            val lp = w.attributes
            val margin = (20 * activity.resources.displayMetrics.density).toInt()
            lp.horizontalMargin = margin.toFloat()
            w.attributes = lp
        }
    }

    fun dismiss() {
        dialog?.dismiss()
    }
}
