package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.DialogAboutBinding

/**
 * 菜单「关于」弹窗：应用名、版本号与隐私政策入口。
 *
 * 面板上只留一行「关于」（副标题即版本号），点开后才看到版本号与「隐私政策」入口；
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
            AppInfo.versionName(activity)
        )
        b.rowAboutPrivacy.configure(
            R.drawable.ic_shield,
            activity.getString(R.string.privacy_row_title),
            activity.getString(R.string.privacy_row_sub)
        )
        b.rowAboutPrivacy.useChevron {
            d.dismiss()
            onOpenPrivacyPolicy()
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

    fun dismiss() {
        dialog?.dismiss()
    }
}
