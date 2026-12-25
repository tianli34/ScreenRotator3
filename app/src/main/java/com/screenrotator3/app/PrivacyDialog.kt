package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.DialogPrivacyBinding

/**
 * 隐私政策弹窗：启用首启门禁的渠道（华为、应用宝等国内商店，`privacy_gate_enabled=true`）
 * 以 review=false 做首次征询；Google Play 渠道只用 review=true 从「关于」里查看全文。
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
            // 首次征询模式：不可取消；已同意后的「查看」模式允许返回键 / 点外部关闭
            setCancelable(review)
            setCanceledOnTouchOutside(review)
        }
        dialog = d

        // 资源编译会把换行统一压成空格，因此 string 中用 | 保存换行位置，显示时再还原。
        b.privacyText.text = activity.getString(
            R.string.privacy_body,
            activity.getString(R.string.app_name)
        ).replace('|', '\n')

        if (review) {
            // 再次查看全文：只留一个与「关于」同款的次要关闭按钮，不再有同意/退出语义
            b.btnAgree.visibility = android.view.View.GONE
            b.btnDecline.visibility = android.view.View.GONE
            b.btnClose.visibility = android.view.View.VISIBLE
        } else {
            b.btnAgree.setText(R.string.privacy_agree)
            b.btnDecline.setText(R.string.privacy_decline)
            b.btnAgree.visibility = android.view.View.VISIBLE
            b.btnDecline.visibility = android.view.View.VISIBLE
            b.btnClose.visibility = android.view.View.GONE
        }

        b.btnClose.setOnClickListener {
            d.dismiss()
            onAgree()
        }
        b.btnAgree.setOnClickListener {
            PrivacyConsent.accept(activity)
            d.dismiss()
            onAgree()
        }
        b.btnDecline.setOnClickListener {
            // 不同意：干净退出，不落任何「已同意」标记，下次启动会再次征询
            exitApp(activity)
        }

        if (!review) {
            // 应用宝审核明确要求：首次隐私弹窗按返回键绝不能落到主页。
            // 系统返回键（含 Android 13+ 手势返回 / Android 15+ 预测性返回）在这里统一吞掉并按「不同意」处理：
            // 直接退出应用，不写同意标记；只有点「同意并继续」才进入主界面。
            d.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) exitApp(activity)
                    true
                } else {
                    false
                }
            }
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

            // 系统栏图标明暗统一在代码里用 WindowInsetsControllerCompat 同步：
            // 弹窗获得焦点时也要与主界面保持同一套明暗。主题的 windowLight* 只负责首帧默认值。
            val night = (activity.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val controller = WindowCompat.getInsetsController(w, w.decorView)
            controller.isAppearanceLightStatusBars = !night
            controller.isAppearanceLightNavigationBars = !night
        }
    }

    fun dismiss() {
        dialog?.dismiss()
    }

    companion object {
        /**
         * 未同意隐私政策时的退出路径：按「不同意并退出」处理，不写同意标记，
         * 下次启动仍会先弹隐私弹窗。返回键与「不同意并退出」按钮共用。
         */
        fun exitApp(activity: Activity) {
            activity.finishAffinity()
            android.os.Process.killProcess(android.os.Process.myPid())
            kotlin.system.exitProcess(0)
        }
    }
}
