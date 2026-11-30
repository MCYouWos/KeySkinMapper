package com.keyskin.app.ui

import android.app.Dialog
import android.content.Context
import android.app.AlertDialog

/**
 * 所有 AlertDialog 的统一出口。
 *
 * 与系统 AlertDialog.Builder 的差别只有一点：show() / create() 之后，
 * 会把弹窗自己的窗口按当前配色刷一遍。
 *
 * 为什么非做不可：AlertDialog 的 decorView 是**独立 Window**，不在 Activity 的视图树里，
 * AccentTint 遍历 Activity 时根本走不到弹窗，于是弹窗里的单选圈、卡片底、
 * 输入框、列表行在换配色后一直是原来的天空蓝 —— 表现为「只有 Activity 那页变了」。
 *
 * 用法与原来完全一样：把 `AlertDialog.Builder(...)` 换成 `AccentDialog.Builder(...)`。
 */
class AccentDialog {

    class Builder(
        context: Context,
    ) : AlertDialog.Builder(
        // 弹窗单独套一层「当前配色的弹窗主题」：系统单选 / 复选的颜色来自 colorAccent，
        // 直接用 Activity 主题的话永远是主题里写死的天空蓝
        android.view.ContextThemeWrapper(
            context,
            com.keyskin.app.data.Palette.dialogTheme(context),
        ),
    ) {

        override fun create(): AlertDialog {
            val d = super.create()
            d.setOnShowListener { tintDialog(context, d) }
            // 有些弹窗自己也会 setOnShowListener（聚焦输入框、调列宽），会把上面这个槽顶掉，
            // 于是弹窗底色、输入框描边就留在原色。这里再挂一个「首次布局后刷一次」的兜底：
            // 只改颜色，不碰任何尺寸，刷完立即摘掉，不会循环
            d.window?.decorView?.let { decor ->
                decor.viewTreeObserver.addOnGlobalLayoutListener(
                    object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                        override fun onGlobalLayout() {
                            decor.viewTreeObserver.removeOnGlobalLayoutListener(this)
                            tintDialog(context, d)
                        }
                    },
                )
            }
            return d
        }

        override fun show(): AlertDialog {
            val d = super.show()
            tintDialog(context, d)
            return d
        }
    }

    companion object {

        /** 刷弹窗自己的窗口：标题、列表、按钮、单选/复选框、输入框一起 */
        fun tintDialog(context: Context, dialog: Dialog) {
            val win = dialog.window ?: return
            win.decorView.post {
                runCatching {
                    // 弹窗圆角底是 windowBackground 上的 bg_dialog，不在视图树里，遍历刷不到。
                    // 只就地改它的颜色，绝不替换 drawable 实例 —— 换实例会连带改掉窗口内边距，
                    // 弹窗会横向收窄。
                    when (val bg = win.decorView.background) {
                        is android.graphics.drawable.GradientDrawable -> bg.setColor(
                            com.keyskin.app.data.Palette.paperBg(context),
                        )
                        is android.graphics.drawable.ColorDrawable -> bg.color =
                            com.keyskin.app.data.Palette.paperBg(context)
                        else -> Unit
                    }
                    AccentTint.applyToWindow(context, win.decorView)
                }.onFailure {
                    com.keyskin.app.data.AppLog.i("Tint", "弹窗刷色失败：$it")
                }
            }
        }
    }
}
