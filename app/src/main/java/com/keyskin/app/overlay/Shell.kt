package com.keyskin.app.overlay

import android.content.Context
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.File

/**
 * 统一的高权限命令通道：两种工作模式可同时打开，注入优先走 root，root 不可用时退回 Shizuku。
 *
 * - root 模式：`su -c <cmd>`（uid 0，和以前完全一样）
 * - Shizuku 模式：`Shizuku.newProcess("sh -c <cmd>")`（uid 2000 shell，可执行 app_process、
 *   `settings put secure`、`dumpsys` 等）
 */
object Shell {

    /** Shizuku 13 起包名改成 privileged.api，老版本是 manager，两个都认 */
    val SHIZUKU_PACKAGES = listOf("moe.shizuku.privileged.api", "moe.shizuku.manager")
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val TMP_JAR = "/data/local/tmp/keyskin_rootinject.jar"

    @Volatile
    var useRoot: Boolean = true

    @Volatile
    var useShizuku: Boolean = false

    private var cachedSu: String? = null
    private var suChecked = false

    fun sync(context: Context) {
        val store = com.keyskin.app.data.KeyStore(context)
        useRoot = store.useRootMode
        useShizuku = store.useShizukuMode
    }

    /** 当前这条命令会用哪种身份执行：root / shizuku / 无 */
    fun activeMode(): String = when {
        useRoot && suBinary() != null -> "root"
        useShizuku && shizukuGranted() -> "shizuku"
        else -> ""
    }

    fun suBinary(): String? {
        if (suChecked) return cachedSu
        suChecked = true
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
                cachedSu = path
                return path
            }
        }
        return null
    }

    fun shizukuInstalled(context: Context): Boolean = runCatching {
        // 服务在跑就一定有装（这条不受包可见性影响）
        if (shizukuRunning()) return true
        SHIZUKU_PACKAGES.any { pkg ->
            runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
        }
    }.getOrDefault(false)

    /** 拿到可用的 Shizuku 启动入口（新老包名都试） */
    fun shizukuLaunchIntent(context: Context): android.content.Intent? {
        for (pkg in SHIZUKU_PACKAGES) {
            runCatching {
                context.packageManager.getLaunchIntentForPackage(pkg)?.let { return it }
            }
        }
        return null
    }

    fun shizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun shizukuGranted(): Boolean = runCatching {
        shizukuRunning() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun shizukuStatusText(context: Context): String = when {
        shizukuGranted() -> "已连接"
        shizukuRunning() -> "未授权（点 Shizuku 模式申请）"
        shizukuInstalled(context) -> "未运行（先去打开 Shizuku）"
        else -> "未安装"
    }

    /**
     * 只要设备上还有任何一条可用通道（root 的 su，或已授权的 Shizuku），就用它执行命令，
     * **不看工作模式开关**：退出时清理无障碍这类收尾动作不能因为开关关了就不做。
     * 返回是否真的执行成功。
     */
    fun runPrivileged(command: String): Boolean {
        suBinary()?.let { su ->
            val code = runCatching {
                val p = ProcessBuilder(su, "-c", command).redirectErrorStream(true).start()
                if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                    runCatching { p.destroyForcibly() }
                    -1
                } else p.exitValue()
            }.getOrDefault(-1)
            if (code == 0) return true
        }
        if (shizukuRunning() && shizukuGranted()) {
            val code = runCatching {
                val p = shizukuNewProcess(arrayOf("sh", "-c", command))
                    ?: return@runCatching -1
                if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                    runCatching { p.destroyForcibly() }
                    -1
                } else p.exitValue()
            }.getOrDefault(-1)
            if (code == 0) return true
        }
        return false
    }

    /** 跑一条命令并把标准输出读回来（用于校验改动是否生效）；拿不到通道时返回 null */
    fun runPrivilegedOutput(command: String): String? {
        suBinary()?.let { su ->
            val out = runCatching {
                val p = ProcessBuilder(su, "-c", command).redirectErrorStream(true).start()
                val text = p.inputStream.bufferedReader().use { it.readText() }
                if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                    runCatching { p.destroyForcibly() }
                }
                text
            }.getOrNull()
            if (out != null) return out
        }
        if (shizukuRunning() && shizukuGranted()) {
            val out = runCatching {
                val p = shizukuNewProcess(arrayOf("sh", "-c", command)) ?: return@runCatching null
                val text = p.inputStream.bufferedReader().use { it.readText() }
                p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
                text
            }.getOrNull()
            if (out != null) return out
        }
        return null
    }

    /** 起一个高权限进程；两条通道都没开 / 不可用时返回 null */
    fun spawn(command: String): Process? {
        suBinary()?.takeIf { useRoot }?.let { su ->
            return runCatching {
                ProcessBuilder(su, "-c", command).redirectErrorStream(true).start()
            }.getOrNull()
        }
        if (useShizuku && shizukuGranted()) {
            return shizukuNewProcess(arrayOf("sh", "-c", command))
        }
        return null
    }

    /**
     * Shizuku 的 newProcess 在新版本里被标成了 private，用反射拿；
     * 它返回的是 Process 子类，用法和 ProcessBuilder 起出来的完全一致。
     */
    private fun shizukuNewProcess(cmd: Array<String>): Process? = runCatching {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        method.isAccessible = true
        val direct = runCatching { method.invoke(null, cmd, null, "/") as? Process }.getOrNull()
        if (direct != null) return@runCatching direct
        // 万一不是静态方法：自己造一个实例再调
        val ctor = Shizuku::class.java.getDeclaredConstructor().apply { isAccessible = true }
        val instance = ctor.newInstance()
        method.invoke(instance, cmd, null, "/") as? Process
    }.getOrNull()

    /** 跑一条命令并等它结束，返回 stdout（失败返回空串） */
    fun run(command: String): String {
        if (activeMode().isEmpty()) return ""
        val p = spawn(command) ?: return ""
        return runCatching {
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            out
        }.getOrDefault("")
    }

    /** 把 assets 里的文件推到一个 shell 可读的位置（/data/local/tmp） */
    fun pushAssetToTmp(context: Context, assetName: String, remotePath: String): Boolean {
        val bytes = runCatching { context.assets.open(assetName).use { it.readBytes() } }.getOrNull()
            ?: return false
        if (activeMode().isEmpty()) return false
        val p = spawn("sh -c 'cat > $remotePath && chmod 644 $remotePath'") ?: return false
        return runCatching {
            p.outputStream.use { it.write(bytes); it.flush() }
            p.waitFor() == 0
        }.getOrDefault(false)
    }
}
