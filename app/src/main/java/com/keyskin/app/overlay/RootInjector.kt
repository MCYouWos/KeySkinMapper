package com.keyskin.app.overlay

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue

/**
 * 按键注入通道。
 *
 * 主通道：rootinject.jar（root 通过 app_process 起的常驻进程），它直接拿 "input" 服务的
 * IInputManager 调 injectInputEvent —— 和 KeyMapper 专家模式的 SystemBridge 是同一条路。
 *
 * 关键点（也是和以前版本最大的区别）：
 * - 不再注册 uinput 虚拟键盘设备。以前那个“假实体键盘”会让输入法以为接了个硬件键盘，
 *   于是软键盘收起、按键被输入法当成硬件键吃掉，回游戏后全部失效，之后又一次性倒灌进输入框。
 * - 注入的 KeyEvent 用 deviceId = -1（虚拟键盘），系统按“软输入”处理，行为和 KeyMapper 一致。
 * - 注入进程常驻、不随每次按键重启；被杀时清空队列，绝不把旧按键攒着晚点一起打出去。
 *
 * 备用通道：uinput 内核虚拟键盘（只在系统注入被 SELinux 拒绝时才用）。
 */
object RootInjector {

    private const val JAR_ASSET = "rootinject.jar"
    private const val JAR_NAME = "rootinject.jar"
    private const val BIN_ASSET = "keyskin_key"
    private const val MAIN_CLASS = "com.keyskin.inject.RootInject"
    private const val PROC_NAME = "keyskin_sysbridge"

    /** 队列上限：超了直接丢最老的，绝不让积压变成“延迟 + 倒灌” */
    private const val MAX_QUEUE = 64
    /** 排队超过这么久还没发出去的按键已经没意义了，丢弃 */
    private const val STALE_MS = 700L

    private class Cmd(val text: String, val at: Long)

    private val queue = LinkedBlockingQueue<Cmd>()

    private var process: Process? = null
    private var writer: OutputStreamWriter? = null
    private var reader: BufferedReader? = null

    @Volatile
    private var ready = false

    @Volatile
    private var workerStarted = false

    @Volatile
    private var lastError: String = ""

    /** 当前生效的注入通道：iim（系统注入，同 KeyMapper）/ uinput（内核虚拟键盘，备用） */
    @Volatile
    var channel: String = ""
        private set

    /**
     * 有一次抬键没能发出去（通道死过 / 队列满被挤掉 / 清理积压）：
     * 通道恢复后先补一条 R 全抬，否则那颗键会一直卡在按下态，用户得重进游戏才能松开。
     */
    @Volatile
    private var pendingReleaseAll = false

    private var appContext: Context? = null
    private var suPath: String? = null

    /** 注入进程自动补抬（看门狗兜底）时，通知浮层撤掉按下态 */
    @Volatile
    var onAutoRelease: (() -> Unit)? = null

    private val diagnostics = StringBuilder()

    fun lastError(): String = lastError

    fun diagnostic(): String = synchronized(diagnostics) {
        diagnostics.toString().trim().ifBlank { lastError }
    }

    /** 记一条运行日志（错误也会进「APP运行日志」） */
    private fun logEvent(level: String, msg: String) {
        when (level) {
            "E" -> com.keyskin.app.data.AppLog.e("Inject", msg)
            "W" -> com.keyskin.app.data.AppLog.w("Inject", msg)
            else -> com.keyskin.app.data.AppLog.i("Inject", msg)
        }
    }

    /**
     * 注意：不能碰 process.isAlive —— Shizuku 的 Process 实现里 exitValue() 会抛
     * IllegalArgumentException("process hasn't exited")，而 isAlive() 只拦 IllegalThreadStateException，
     * 结果就是一次状态查询直接把 App 崩掉。进程死没死由读线程的 EOF 来判定。
     */
    fun isReady(): Boolean = ready && process != null

    // ---------------- 对外命令 ----------------

    /** 浮层启动时预热：提前把 su 授权弹出来，第一次按键就没有启动开销 */
    fun warmUp(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        ensureWorker(ctx)
        Thread {
            runCatching { startDaemon(ctx) }
        }.apply {
            name = "keyskin-warmup"
            isDaemon = true
        }.start()
    }

    fun press(context: Context, keyCode: Int) = enqueue("d $keyCode")

    fun release(context: Context, keyCode: Int) = enqueue("u $keyCode")

    fun tap(context: Context, keyCode: Int) = enqueue("t $keyCode")

    fun releaseAll(context: Context) = enqueue("R")

    /** 同步启动（测试按钮 / 后台线程使用） */
    fun ensureStarted(context: Context): Boolean = startDaemon(context)

    /** 工作模式切换后重启注入进程，让新身份（root / shizuku）生效 */
    @Synchronized
    fun restart(context: Context): Boolean {
        shutdown()
        Shell.sync(context)
        return startDaemon(context)
    }

    /**
     * root 检测结果：成败单独给，另一句只用来显示。
     *
     * 以前返回的是一个字符串，调用方拿 `startsWith("已 root")` 去猜成败 ——
     * 只要改一个字的文案，root 检测就永久判失败。判断和文案从此分开。
     */
    data class RootCheck(val ok: Boolean, val message: String)

    fun checkRoot(context: Context): RootCheck {
        val candidates = File("/system/bin/su").exists() ||
            File("/system/xbin/su").exists() ||
            File("/sbin/su").exists() ||
            File("/debug_ramdisk/su").exists() ||
            File("/data/adb/ksu/bin/su").exists() ||
            File("/data/adb/magisk/su").exists() ||
            File("/system/bin/ksu").exists()
        if (!candidates) return RootCheck(false, "没找到 su（KernelSU / Magisk 的常见路径都试过）")

        val su = suBinary()
        return try {
            val p = ProcessBuilder(su, "-c", "id").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            p.waitFor()
            when {
                out.contains("uid=0") -> RootCheck(true, "已 root（$su）")
                out.isBlank() -> RootCheck(false, "有 su（$su），但还没拿到授权（去 root 管理器里允许本应用）")
                else -> RootCheck(false, "su 返回：$out")
            }
        } catch (e: Throwable) {
            RootCheck(false, "调用 su 失败（$su）：${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ---------------- 队列 ----------------

    private fun enqueue(command: String) {
        val ctx = appContext
        if (queue.size >= MAX_QUEUE) {
            val dropped = queue.poll()
            if (dropped != null) {
                record("DROP-OVERFLOW [${dropped.text}]")
                // 被挤掉的如果是一条抬键，那颗键就再也抬不起来了：记下来，等通道有戏时补一次全抬
                if (isReleaseCmd(dropped.text)) pendingReleaseAll = true
            }
        }
        queue.offer(Cmd(command, System.currentTimeMillis()))
        ensureWorker(ctx)
    }

    /** 抬键类命令（`u <keyCode>` / `R`）：任何情况下都不能像普通按键那样当过期丢掉 */
    private fun isReleaseCmd(text: String): Boolean = text == "R" || text.startsWith("u ")

    private fun ensureWorker(context: Context?) {
        if (context != null) appContext = context.applicationContext
        if (workerStarted) return
        synchronized(this) {
            if (workerStarted) return
            if (appContext == null) return
            workerStarted = true

            // 状态心跳，方便从日志页看出到底卡在哪一环
            Thread {
                while (true) {
                    try {
                        Thread.sleep(3000)
                    } catch (e: InterruptedException) {
                        break
                    }
                    record("STAT q=${queue.size} ready=$ready ch=${channel.ifEmpty { "-" }}")
                }
            }.apply { isDaemon = true }.start()

            Thread {
                while (true) {
                    val cmd = try {
                        queue.take()
                    } catch (e: InterruptedException) {
                        break
                    }
                    val ctx = appContext ?: continue
                    val waited = System.currentTimeMillis() - cmd.at
                    if (waited > STALE_MS && !isReleaseCmd(cmd.text)) {
                        // 通道不在 / 卡住时攒下来的命令，宁可丢掉也不要事后一次性倒灌
                        record("DROP-STALE ${waited}ms [${cmd.text}]")
                        continue
                    }
                    if (waited > STALE_MS) {
                        // 抬键例外：丢一条 u 等于把那颗键永久按在下面，宁可晚发也要发出去
                        record("LATE-RELEASE ${waited}ms [${cmd.text}]")
                    }
                    if (waited > 120) record("SLOW-Q ${waited}ms [${cmd.text}]")

                    if (cmd.text == "w") {
                        startDaemon(ctx)
                        continue
                    }

                    if (!isReady()) {
                        val t0 = System.currentTimeMillis()
                        if (!startDaemon(ctx)) {
                            // 起不来就不硬发：丢弃这条，避免通道恢复时形成“泄洪”。
                            // 但抬键不能就这么算了：记账，等通道回来先补一次全抬。
                            if (isReleaseCmd(cmd.text)) pendingReleaseAll = true
                            record("DROP-NOCH [${cmd.text}] ${lastError}")
                            continue
                        }
                        record("SLOW-START ${System.currentTimeMillis() - t0}ms")
                    }

                    val t1 = System.currentTimeMillis()
                    if (pendingReleaseAll) {
                        // 上次有抬键没发出去：先补一条全抬，再放行新命令
                        pendingReleaseAll = false
                        write("R")
                        record("RECOVER-R")
                    }
                    write(cmd.text)
                    val spent = System.currentTimeMillis() - t1
                    if (spent > 60) record("SLOW-W ${spent}ms [${cmd.text}]")
                }
            }.apply {
                name = "keyskin-inject"
                isDaemon = true
            }.start()
        }
    }

    private fun record(line: String) {
        synchronized(diagnostics) {
            if (diagnostics.length > 2000) diagnostics.setLength(0)
            diagnostics.append(line).append('\n')
        }
        if (line.startsWith("ERR") && !line.contains("inject-")) {
            lastError = line.removePrefix("ERR").trim()
            logEvent("E", line.removePrefix("ERR").trim())
        } else if (line.startsWith("OK")) {
            logEvent("I", line)
        }
    }

    // ---------------- 启动 ----------------

    @Synchronized
    private fun startDaemon(context: Context): Boolean {
        if (isReady()) return true
        shutdown()

        val ctx = context.applicationContext
        appContext = ctx

        // 主通道：系统注入（KeyMapper 同路）
        if (launchJava(ctx)) return true
        record("ERR 系统注入通道不可用（$lastError），退回内核虚拟键盘")

        // 备用通道：内核 uinput（只有 root 能碰 /dev/uinput，Shizuku 模式下跳过）
        if (Shell.activeMode() == "root") {
            val bin = prepareNative(ctx)
            if (bin != null && launchNative(bin)) return true
        }

        if (lastError.isBlank()) lastError = "注入进程起不来（多半是没给 root 授权）"
        return false
    }

    @Synchronized
    /** 退出时把注入进程收掉，别留个孤儿在后台 */
    fun stop() {
        runCatching { shutdown() }
    }

    private fun shutdown() {
        ready = false
        // 进程要被收掉了：如果还有键按着，重连之后必须补一次全抬，不能让它留在按下态
        pendingReleaseAll = true
        runCatching { writer?.close() }
        runCatching { process?.destroy() }
        writer = null
        reader = null
        process = null
        channel = ""
    }

    private fun launchJava(context: Context): Boolean {
        channel = ""
        return try {
            val jar = File(context.filesDir, JAR_NAME)
            val asset = context.assets.open(JAR_ASSET)
            val fresh = asset.use { input ->
                val tmp = File(context.filesDir, "$JAR_NAME.tmp")
                tmp.outputStream().use { out -> input.copyTo(out, 8192) }
                tmp
            }
            if (!jar.exists() || jar.length() != fresh.length()) {
                fresh.copyTo(jar, overwrite = true)
            }
            fresh.delete()

            // Shizuku 模式：shell 读不到应用私有目录，jar 必须先推到 /data/local/tmp
            val jarPath = if (Shell.activeMode() == "root") {
                jar.absolutePath
            } else {
                if (!Shell.pushAssetToTmp(context, JAR_ASSET, Shell.TMP_JAR)) {
                    lastError = "jar 推送到 /data/local/tmp 失败（Shizuku 通道异常）"
                    return false
                }
                Shell.TMP_JAR
            }
            val cmd = "exec app_process -Djava.class.path=$jarPath " +
                "/system/bin --nice-name=$PROC_NAME $MAIN_CLASS"
            val p = Shell.spawn(cmd)
                ?: run {
                    lastError = "没有可用的高权限通道（root / Shizuku 都没打开）"
                    return false
                }
            val out = OutputStreamWriter(p.outputStream)
            val r = BufferedReader(InputStreamReader(p.inputStream))

            val deadline = System.currentTimeMillis() + 6000
            var line: String? = readLineWithDeadline(r, deadline)
            var sawAny = false
            var fatal: String? = null
            while (line != null) {
                sawAny = true
                record(line)
                if (line.contains("OK ready")) {
                    writer = out
                    reader = r
                    process = p
                    ready = true
                    channel = "iim/" + Shell.activeMode()
                    startReader(p, r)
                    record("注入通道就绪：系统注入（injectInputEvent，deviceId=-1，身份=${Shell.activeMode()}）")
                    return true
                }
                // 只有这几种才是真的起不来，cgroup 之类的“非致命 ERR”不能当成失败
                if (line.startsWith("ERR inject-denied") ||
                    line.startsWith("ERR no-channel") ||
                    line.startsWith("ERR channel-") ||
                    line.startsWith("ERR loop")
                ) {
                    fatal = line
                    break
                }
                line = readLineWithDeadline(r, deadline)
            }
            lastError = fatal?.removePrefix("ERR")?.trim()
                ?: if (sawAny) "注入进程没有走到就绪状态（看上面最后一行）" else "注入进程没有任何输出"
            runCatching { p.destroy() }
            false
        } catch (e: Throwable) {
            lastError = e.message ?: e.javaClass.simpleName
            false
        }
    }

    private fun launchNative(bin: String): Boolean {
        channel = ""
        record("→ 备用通道: $bin")
        return try {
            val p = ProcessBuilder(suBinary() ?: return false, "-c", bin).redirectErrorStream(true).start()
            val out = OutputStreamWriter(p.outputStream)
            val r = BufferedReader(InputStreamReader(p.inputStream))
            val deadline = System.currentTimeMillis() + 6000
            var line: String? = readLineWithDeadline(r, deadline)
            var sawAny = false
            while (line != null) {
                sawAny = true
                record(line)
                if (line.contains("OK ready")) {
                    writer = out
                    reader = r
                    process = p
                    ready = true
                    channel = "uinput/root"
                    startReader(p, r)
                    return true
                }
                if (line.startsWith("ERR")) break
                line = readLineWithDeadline(r, deadline)
            }
            if (!sawAny) lastError = "原生程序没有任何输出（多半是 exec 被拒）"
            runCatching { p.destroy() }
            false
        } catch (e: Throwable) {
            lastError = "native " + (e.message ?: e.javaClass.simpleName)
            false
        }
    }

    private fun startReader(p: Process, r: BufferedReader) {
        Thread {
            runCatching {
                while (true) {
                    val l = r.readLine() ?: break
                    record(l)
                    if (l.contains("auto-up")) runCatching { onAutoRelease?.invoke() }
                }
            }
            // 进程没了：立刻作废通道，下一次按键会重新拉起，而不是往死通道里塞
            ready = false
            channel = ""
        }.apply { isDaemon = true }.start()
    }

    /** 把 assets 里的原生守护程序落到可执行位置，返回绝对路径 */
    private fun prepareNative(context: Context): String? {
        return runCatching {
            val bin = File(context.filesDir, BIN_ASSET)
            val asset = context.assets.open(BIN_ASSET)
            val fresh = asset.use { input ->
                val tmp = File(context.filesDir, "$BIN_ASSET.tmp")
                tmp.outputStream().use { out -> input.copyTo(out, 8192) }
                tmp
            }
            if (!bin.exists() || bin.length() != fresh.length()) {
                fresh.copyTo(bin, overwrite = true)
                bin.setExecutable(true, false)
            }
            fresh.delete()

            val tmpPath = "/data/local/tmp/keyskin_key"
            runCatching {
                val p = ProcessBuilder(
                    suBinary(), "-c",
                    "cp '${bin.absolutePath}' $tmpPath && chmod 755 $tmpPath"
                ).redirectErrorStream(true).start()
                p.inputStream.bufferedReader().readText()
                p.waitFor()
            }
            if (File(tmpPath).exists()) tmpPath else bin.absolutePath
        }.getOrNull()
    }

    // ---------------- 写入 ----------------

    private fun write(command: String) {
        try {
            val w = writer ?: throw IllegalStateException("no writer")
            w.write(command)
            w.write("\n")
            w.flush()
            record("> $command")
        } catch (e: Throwable) {
            lastError = e.message ?: e.javaClass.simpleName
            record("ERR 写入失败 $lastError，通道作废")
            ready = false
            channel = ""
            runCatching { writer?.close() }
            runCatching { process?.destroy() }
            writer = null
            reader = null
            process = null
            // 通道已经废了，队列里剩下的都是过期命令：直接清空，避免下次恢复时集中倒灌。
            // 但清空前记一笔“还欠一次全抬”：被清掉的里面可能有抬键，恢复后必须先松开。
            pendingReleaseAll = true
            if (!queue.isEmpty()) {
                record("DROP-BACKLOG ${queue.size}")
                queue.clear()
            }
        }
    }

    private fun suBinary(): String {
        suPath?.let { return it }

        val candidates = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/debug_ramdisk/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/magisk/su",
            "/data/adb/ap/bin/su",
            "/system/bin/ksu",
            "/data/adb/ksu/bin/ksu",
        )
        for (path in candidates) {
            val file = File(path)
            if (file.exists() && file.canExecute()) {
                suPath = path
                return path
            }
        }

        runCatching {
            val probe = ProcessBuilder("/system/bin/sh", "-c", "command -v su")
                .redirectErrorStream(true)
                .start()
            val out = probe.inputStream.bufferedReader().readText().trim()
            probe.waitFor()
            if (out.isNotBlank() && File(out).canExecute()) {
                suPath = out
                return out
            }
        }

        suPath = "su"
        return "su"
    }

    fun suBinaryPublic(): String = suBinary()

    private fun readLineWithDeadline(reader: BufferedReader, deadline: Long): String? {
        var line: String? = null
        val t = Thread { runCatching { line = reader.readLine() } }
        t.isDaemon = true
        t.start()
        while (System.currentTimeMillis() < deadline) {
            if (!t.isAlive) break
            Thread.sleep(20)
        }
        return line
    }
}
