package com.keyskin.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.TextView
import com.keyskin.app.data.I18n
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

/**
 * 内建下载：发布页/Shizuku 页的文件由 App 自己拉，不走系统 DownloadManager。
 *
 * 为什么不走系统下载器：它下完的「完成」广播在部分机型 / 部分网盘跳转链路上根本不触发，
 * 而且 .zip 落地后用户只能从通知栏点开压缩包。这里自己下载——带上网页的 Cookie / UA / Referer，
 * 落地就存成 .apk（APK 本来就是 zip，改扩展名即可），下完直接问要不要安装。
 */
object ApkDownloader {

    /** 同一时刻只跑一个下载；取消或页面销毁都从这两个引用掐断 */
    private var worker: Thread? = null
    private var conn: HttpURLConnection? = null

    /**
     * 开始下载。url 可能是网盘生成的中转地址，所以要带上当前网页的 Cookie 和 Referer，
     * 否则服务器只会丢回一个网页/错误页。
     */
    fun download(act: Activity, url: String, userAgent: String?, referer: String?, name: String) {
        cancel()

        val dir = File(act.cacheDir, "install").apply { mkdirs() }
        val base = name.substringBeforeLast('.').trim().ifBlank { "KeySkin" }
        val out = File(dir, base + ".apk")

        val label = TextView(act).apply {
            textSize = 14.5f
            // 跟弹窗正文同一个颜色：TextView 默认会走 textAppearanceSmall（次要色），
            // 不显式指定就会比上面「正在下载」那行标题浅一大截
            setTextColor(act.getColor(com.keyskin.app.R.color.text_primary))
            setText(I18n.t("正在下载") + " 0%")
        }
        // 圆角进度条：跟设置页滑条同一套画法（胶囊轨道 + 1.2dp 描边），系统 ProgressBar 的
        // 进度右端会被切成方角，所以这里用自绘的 DownloadBar
        val bar = DownloadBar(act).apply {
            max = 100
            val density = act.resources.displayMetrics.density
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (12 * density).toInt(),
            ).apply { topMargin = (8 * density).toInt() }
        }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (act.resources.displayMetrics.density * 20).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(label)
            addView(bar)
        }

        val dialog = com.keyskin.app.ui.AccentDialog.Builder(act)
            .setTitle(I18n.t("正在下载"))
            .setView(box)
            .setNegativeButton(I18n.t("取消")) { _, _ -> cancel() }
            .setCancelable(false)
            .create()
        // 进度框同样只能点「取消」：点外面、按返回键都不关
        dialog.setCanceledOnTouchOutside(false)
        dialog.fitCard(act)
        dialog.show()
        dialog.applyPillButtonStyle()
        // 进度文字和进度条的左边缘都对齐到「正在下载」这个标题文字上
        dialog.alignListToTitle(I18n.t("正在下载"), box)

        fun ui(block: () -> Unit) {
            if (!act.isFinishing) act.runOnUiThread(block)
        }

        val t = Thread {
            var done = false
            try {
                val c = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    instanceFollowRedirects = true
                    // 网盘把 UA 当风控依据，必须跟网页一致；Referer 不给会被当中转链盗用
                    userAgent?.let { setRequestProperty("User-Agent", it) }
                    referer?.let { setRequestProperty("Referer", it) }
                    android.webkit.CookieManager.getInstance().getCookie(url)?.let {
                        setRequestProperty("Cookie", it)
                    }
                    setRequestProperty("Accept-Encoding", "identity")
                }
                conn = c
                c.connect()
                val code = c.responseCode
                if (code !in 200..299) {
                    ui { fail(act, dialog, I18n.t("下载失败")) }
                    return@Thread
                }
                val total = c.contentLengthLong
                c.inputStream.use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        var read: Long = 0
                        var last = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            o.write(buf, 0, n)
                            read += n
                            val pct = if (total > 0) ((read * 100) / total).toInt() else -1
                            if (pct != last) {
                                last = pct
                                ui { bar.progress = if (pct > 0) pct else 0 }
                                ui {
                                    label.text = if (pct > 0) {
                                        I18n.t("正在下载") + " " + pct + "%"
                                    } else {
                                        I18n.t("正在下载")
                                    }
                                }
                            }
                        }
                    }
                }
                done = true
                if (!isApk(out)) {
                    out.delete()
                    ui { fail(act, dialog, I18n.t("下载到的不是安装包")) }
                    return@Thread
                }
                ui {
                    if (!act.isFinishing) runCatching { dialog.dismiss() }
                    ApkInstall.askInstall(act, out)
                }
            } catch (e: Throwable) {
                // 用户自己取消时连接被掐断，这里不弹错
                if (done || Thread.currentThread().isInterrupted) return@Thread
                out.delete()
                ui { fail(act, dialog, I18n.t("下载失败")) }
            } finally {
                runCatching { conn?.disconnect() }
                conn = null
                worker = null
            }
        }
        worker = t
        t.isDaemon = true
        t.start()
    }

    /** 掐断当前下载（用户点取消 / 页面销毁） */
    fun cancel() {
        runCatching { conn?.disconnect() }
        worker?.interrupt()
        conn = null
        worker = null
    }

    private fun fail(act: Activity, dialog: AlertDialog, msg: String) {
        if (!act.isFinishing) runCatching { dialog.dismiss() }
        com.keyskin.app.Toasts.show(act, msg)
    }

    /** 下回来的到底是不是个 APK：zip 里得有 AndroidManifest.xml 这个条目 */
    private fun isApk(f: File): Boolean = runCatching {
        if (f.length() <= 0) return@runCatching false
        ZipFile(f).use { it.getEntry("AndroidManifest.xml") != null }
    }.getOrDefault(false)
}
