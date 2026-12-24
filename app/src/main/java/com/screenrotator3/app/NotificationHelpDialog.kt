package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.DialogNotificationHelpBinding

class NotificationHelpDialog(private val activity: Activity) {

    private var dialog: Dialog? = null

    fun show(onOpenSettings: () -> Unit) {
        if (dialog?.isShowing == true) return

        val b = DialogNotificationHelpBinding.inflate(activity.layoutInflater)
        val d = Dialog(activity, R.style.Theme_ScreenRotator_Privacy).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
        }
        dialog = d

        b.btnNotificationHelpSettings.setOnClickListener {
            d.dismiss()
            onOpenSettings()
        }
        b.btnNotificationHelpClose.setOnClickListener { d.dismiss() }

        d.setOnDismissListener { dialog = null }

        d.show()
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setGravity(Gravity.CENTER)
            w.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            val lp = w.attributes
            val margin = (20 * activity.resources.displayMetrics.density).toInt()
            lp.horizontalMargin = margin.toFloat()
            w.attributes = lp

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
