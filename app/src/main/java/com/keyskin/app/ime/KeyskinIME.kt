package com.keyskin.app.ime

import android.inputmethodservice.InputMethodService
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

/**
 * 云键自带输入法：**不弹任何软键盘**，只做一件事——
 * 让浮层按钮在有输入框时可以 commitText 一个字符，完全不产生按键事件。
 *
 * 这样打字时不会有“系统多了一个实体键盘”的副作用，
 * 游戏按键仍然走内核虚拟键盘那条通道。
 */
class KeyskinIME : InputMethodService() {

    override fun onStartInput(editorInfo: EditorInfo?, restarting: Boolean) {
        super.onStartInput(editorInfo, restarting)
        active = this
    }

    override fun onFinishInput() {
        super.onFinishInput()
        if (active === this) active = null
    }

    override fun onCreateInputView(): android.view.View? = null   // 不显示键盘

    override fun onEvaluateInputViewShown(): Boolean = false       // 软键盘区域永不出现

    /** 往当前输入框塞一个字符，成功返回 true */
    fun commit(text: CharSequence): Boolean {
        val ic: InputConnection = currentInputConnection ?: return false
        return runCatching {
            ic.commitText(text, 1)
            true
        }.getOrDefault(false)
    }

    companion object {
        /** 当前是否有云键输入法正在接收文字 */
        @Volatile
        var active: KeyskinIME? = null
            private set

        fun isActive(): Boolean = active != null
    }
}
