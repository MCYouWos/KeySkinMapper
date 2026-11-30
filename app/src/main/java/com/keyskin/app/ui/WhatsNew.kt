package com.keyskin.app.ui

import android.app.Activity
import android.content.Intent
import com.keyskin.app.data.I18n

/**
 * App 内统一的 What's New 弹窗（跟主页升级后自动弹的那只完全同一套）：
 * 标题「What's New?」、正文写明新版本号，底下「确定」+「查看更新日志」两颗胶囊按钮。
 * 主页和关于页的调试入口都走这里，保证看到的是同一个弹窗。
 */
object WhatsNew {

    fun show(activity: Activity, markSeen: Boolean = false) {
        val current = runCatching {
            activity.packageManager.getPackageInfo(activity.packageName, 0).let {
                @Suppress("DEPRECATION")
                it.versionCode to it.versionName
            }
        }.getOrNull() ?: return
        val code = current.first
        val name = current.second ?: ""

        fun mark() {
            if (!markSeen) return
            activity.getSharedPreferences("keyskin", Activity.MODE_PRIVATE)
                .edit().putInt("whats_new_code", code).apply()
        }

        val dlg = AccentDialog.Builder(activity)
            .setTitle("What's New?")
            .setMessage(I18n.t("云键已更新至 {0}\n（versionCode {1}）", name, code))
            .setPositiveButton(I18n.t("确定")) { _, _ -> mark() }
            .setNeutralButton(I18n.t("查看更新日志")) { _, _ ->
                mark()
                activity.startActivity(Intent(activity, AboutActivity::class.java))
            }
            .setOnCancelListener { mark() }
            .create()
        dlg.fitCard(activity)
        dlg.show()
        dlg.applyPillButtonStyle()
    }
}
