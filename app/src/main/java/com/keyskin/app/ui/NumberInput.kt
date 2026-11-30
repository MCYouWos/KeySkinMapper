package com.keyskin.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts

/**
 * 滑条旁边的数字点一下就能用键盘输入。
 * 统一弹一个输入框：精确定位到范围、非法输入直接提示，不让它把配置写成怪值。
 */
object NumberInput {

    fun show(
        context: Context,
        title: String,
        min: Int,
        max: Int,
        current: Int,
        unit: String = "",
        /** 登记给 DialogKeeper 用的 key；不传就不登记（旋转后照旧会被吃掉） */
        keeperKey: String? = null,
        /** 横竖屏重建时怎么再弹一次：(新 Activity, 输入框里已经打了一半的数字) */
        rebuild: ((Activity, Int) -> Unit)? = null,
        /** 弹窗显隐回调：true = 已关闭（可以恢复预览），false = 即将弹出 */
        onDialogVisible: ((Boolean) -> Unit)? = null,
        onValue: (Int) -> Unit,
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (context.resources.displayMetrics.density * 20).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val input = OutlinedEditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setFieldLabel(if (unit.isBlank()) I18n.t("数值") else I18n.t("数值（{0}）", unit))
            setText(current.toString())
            setSelection(text.length)
            hint = I18n.t("范围 {0} ~ {1}", min, max)
        }
        container.addView(input)

        val dialog = com.keyskin.app.ui.AccentDialog.Builder(context)
            .setTitle(title)
            .setView(container)
            .setPositiveButton(I18n.t("确定"), null)
            .setNegativeButton(I18n.t("取消"), null)
            .create()

        // 旋转重建时要带回「已经打到一半的数字」，所以一直跟着记最新的
        var typed = current
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                s?.toString()?.trim()?.toIntOrNull()?.let { typed = it }
            }
        })
        // 登记重建方式：闭包里只有 Int 和调用方的重建回调，不攥着这个 Activity 或输入框
        if (context is Activity && keeperKey != null && rebuild != null) {
            DialogKeeper.track(context, dialog, keeperKey) { act -> rebuild.invoke(act, typed) }
        }

        dialog.setOnShowListener {
            val ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ok.setOnClickListener {
                val raw = input.text.toString().trim()
                val value = raw.toIntOrNull()
                if (value == null) {
                    Toasts.show(context, I18n.t("请输入数字"))
                    return@setOnClickListener
                }
                if (value < min || value > max) {
                    Toasts.show(context, I18n.t("请输入 {0} ~ {1} 之间的数字{2}", min, max, unit))
                    return@setOnClickListener
                }
                dialog.dismiss()
                onValue(value)
            }
            input.requestFocus()
            input.postDelayed({
                context.getSystemService(Context.INPUT_METHOD_SERVICE)
                    ?.let { it as InputMethodManager }
                    ?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }, 120)
        }
        dialog.setOnDismissListener { onDialogVisible?.invoke(true) }
        dialog.fitCard(context)
        onDialogVisible?.invoke(false)
        dialog.show()
        dialog?.apply { applyPillButtonStyle() }
    }
}
