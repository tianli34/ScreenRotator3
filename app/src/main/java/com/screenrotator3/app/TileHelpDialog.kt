package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.DialogTileHelpBinding

/**
 * 添加磁贴确认框不再弹出时的引导弹窗。
 *
 * 系统对同一磁贴累计 3 次拒绝后会直接自动拒绝（不再显示确认框）。此时给出三种
 * 都确实有效的补救办法：重启手机、控制中心手动添加、清除应用数据。
 *
 * 与「关于」弹窗同款：居中卡片、点外部 / 返回键可关。
 */
class TileHelpDialog(private val activity: Activity) {

    var binding: DialogTileHelpBinding? = null
        private set
    private var dialog: Dialog? = null

    fun show() {
        if (dialog?.isShowing == true) return

        val b = DialogTileHelpBinding.inflate(activity.layoutInflater)
        binding = b

        val d = Dialog(activity, R.style.Theme_ScreenRotator_Privacy).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
        }
        dialog = d

        // 路径里的应用名按当前渠道的 app_name 填入，避免各渠道/语言应用名不同时写死出错
        b.tvTileHelpClearBody.text =
            activity.getString(R.string.tile_help_clear_body, activity.getString(R.string.app_name))
        b.btnTileHelpClose.setOnClickListener { d.dismiss() }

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
            // 左右留白：卡片不顶到屏幕边缘（与 PrivacyDialog / AboutDialog 同款）
            val lp = w.attributes
            val margin = (20 * activity.resources.displayMetrics.density).toInt()
            lp.horizontalMargin = margin.toFloat()
            w.attributes = lp

            // 系统栏图标明暗与主界面、其它弹窗保持同一套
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
