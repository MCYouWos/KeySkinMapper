package com.keyskin.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import com.keyskin.app.data.ThemeMode

/**
 * 统一的提示气泡：自己画一个，跟着 App 现在的深/浅色走。
 * 系统默认的 Toast 在深色模式下会出现浅底黑字、浅色模式下深底白字，
 * 跟界面颜色对不上，所以这里全部改成自绘。
 */
object Toasts {

    fun show(context: Context, text: CharSequence, long: Boolean = false) {
        runCatching { realShow(context, text, long) }
            .onFailure {
                // 万一没画出来，退回系统 Toast，至少让提示别丢
                Toast.makeText(context, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            }
    }

    private fun realShow(context: Context, text: CharSequence, long: Boolean) {
        val density = context.resources.displayMetrics.density
        // 跟着「云与天」配色走：深色是夜空蓝底、浅色是云白底。
        // 值放在色板里（values / values-night 各一套），这里不再手写颜色
        val bgColor = context.getColor(com.keyskin.app.R.color.toast_bg)
        val textColor = context.getColor(com.keyskin.app.R.color.toast_text)
        val strokeColor = context.getColor(com.keyskin.app.R.color.toast_stroke)

        val bubble = TextView(context).apply {
            this.text = com.keyskin.app.data.I18n.t(text)
            setTextColor(textColor)
            textSize = 14f
            setPadding((16 * density).toInt(), (10 * density).toInt(), (16 * density).toInt(), (10 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 22f * density
                setColor(bgColor)
                setStroke((1 * density).toInt().coerceAtLeast(1), strokeColor)
            }
            maxWidth = (context.resources.displayMetrics.widthPixels * 0.86f).toInt()
        }

        Toast(context).apply {
            duration = if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            view = bubble
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, (72 * density).toInt())
            show()
        }
    }
}
