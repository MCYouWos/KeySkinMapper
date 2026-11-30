package com.keyskin.app.ui

import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.keyskin.app.R
import com.keyskin.app.overlay.RootInjector

/** 排查用：把注入守护进程的输出和本机下发的命令显示出来 */
class LogActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    private lateinit var tvLog: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)
        installBackBar()
        tvLog = findViewById(R.id.tvLog)
        findViewById<Button>(R.id.btnRefresh).setOnClickListener { refresh() }
        findViewById<Button>(R.id.btnImportSyslog).apply {
            text = I18n.t("导入系统日志（Java）")
            setOnClickListener {
                val n = com.keyskin.app.data.AppLog.importSystemLog()
                when {
                    n < 0 -> Toasts.show(this@LogActivity, I18n.t("需要 root 或 Shizuku 才能读取系统日志"))
                    n == 0 -> Toasts.show(this@LogActivity, I18n.t("系统日志里没有本应用的内容"))
                    else -> {
                        refresh()
                        Toasts.show(this@LogActivity, I18n.t("已导入 {0} 行系统日志", n))
                    }
                }
            }
        }
        findViewById<Button>(R.id.btnCopy).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("keyskin-log", tvLog.text))
            Toasts.show(this, I18n.t("已复制"))
        }
        findViewById<Button>(R.id.btnClearLog).setOnClickListener {
            com.keyskin.app.data.AppLog.clear()
            refresh()
            Toasts.show(this, I18n.t("日志已删除"))
        }
        refresh()
    }

    private fun refresh() {
        val app = com.keyskin.app.data.AppLog.dump()
        val inject = RootInjector.diagnostic()
        val merged = buildString {
            if (app.isNotBlank()) append(app)
            if (inject.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(I18n.t("—— 注入通道 ——\n")).append(inject)
            }
        }
        tvLog.text = merged.ifBlank { I18n.t("（还没有日志）先点一下浮层上的按键再回来刷新") }
    }
}
