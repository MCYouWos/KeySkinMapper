package com.keyskin.app.data

import android.view.KeyEvent

object KeyNames {

    /** 把 keyCode 转成好读的名字，例如 KEYCODE_W -> W */
    fun of(keyCode: Int): String {
        if (keyCode <= 0) return I18n.t("未绑定")
        return KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
    }
}
