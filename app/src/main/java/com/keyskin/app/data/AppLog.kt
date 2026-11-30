package com.keyskin.app.data

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * App 自己的运行日志：服务启停、浮层显隐、注入通道、异常……
 * 全部进同一个环形缓冲 + 同一个文件，设置页「APP运行日志」直接看这一份。
 * 只保留最近 [MAX_LINES] 行 / 文件超过 [MAX_BYTES] 时自动截断，不会越攒越大。
 */
object AppLog {

    private const val MAX_LINES = 1200
    private const val MAX_BYTES = 512 * 1024L
    private const val FILE_NAME = "app.log"

    private val lines = ArrayDeque<String>()
    private val lock = Any()
    private var file: File? = null
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        synchronized(lock) {
            if (file != null) return
            file = File(context.applicationContext.filesDir, FILE_NAME)
            // 上次运行留下的内容接上，重启后还能看到上一轮的问题
            runCatching {
                file?.takeIf { it.exists() && it.length() < MAX_BYTES }?.readLines()?.let { old ->
                    old.takeLast(MAX_LINES).forEach { lines.addLast(it) }
                }
            }
        }
    }

    fun i(tag: String, msg: String) = write("I", tag, msg)

    fun w(tag: String, msg: String) = write("W", tag, msg)

    fun e(tag: String, msg: String, t: Throwable? = null) {
        write("E", tag, if (t == null) msg else "$msg: ${t.javaClass.simpleName} ${t.message ?: ""}")
    }

    private fun write(level: String, tag: String, msg: String) {
        val line = "${fmt.format(Date())} $level/$tag: $msg"
        synchronized(lock) {
            lines.addLast(line)
            while (lines.size > MAX_LINES) lines.removeFirst()
            val f = file ?: return
            runCatching {
                if (f.exists() && f.length() > MAX_BYTES) {
                    val kept = f.readLines().takeLast(MAX_LINES / 2)
                    f.writeText(kept.joinToString("\n") + "\n")
                }
                f.appendText(line + "\n")
            }
        }
    }

    /**
     * 把 Java 层（logcat）的日志也收进来：本进程的运行日志 + crash 缓冲里跟本应用有关的部分。
     * 返回导入的行数，-1 表示没有 root / Shizuku 通道（普通应用读不到 logcat）。
     */
    fun importSystemLog(): Int {
        val pid = android.os.Process.myPid()
        val cmd = "logcat -d -v time -t 400 --pid=$pid 2>/dev/null; " +
            "logcat -d -b crash -v time -t 60 2>/dev/null"
        val out = com.keyskin.app.overlay.Shell.runPrivilegedOutput(cmd) ?: return -1
        val kept = out.split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("-----") }
            .takeLast(400)
        if (kept.isEmpty()) return 0
        write("I", "syslog", I18n.t("—— 系统日志 ——\n").trim())
        kept.forEach { write("J", "logcat", it) }
        return kept.size
    }

    /** 当前全部日志（新的在下），没有内容时返回空串 */
    fun dump(): String = synchronized(lock) { lines.joinToString("\n") }

    fun clear() {
        synchronized(lock) {
            lines.clear()
            runCatching { file?.writeText("") }
            lines.addLast("${fmt.format(Date())} I/Log: 日志已清除")
        }
    }

    fun size(): Int = synchronized(lock) { lines.size }
}
