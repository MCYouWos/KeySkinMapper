package com.keyskin.app.overlay

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * 按键触感反馈：按下时按每个键自己的振动设置执行
 * （开始延迟 / 振多久 / 重复次数 / 重复间隔 / 按住期间一直振 / 再按一次才停）。
 */
object Haptics {

    private val handler = Handler(Looper.getMainLooper())

    /** 每个键当前的振动令牌，换了令牌旧的那次循环就自动失效 */
    private val running = HashMap<String, Int>()

    private var seq = 0

    /** 单独振一下（主页预览、诊断用） */
    fun buzz(context: Context, durationMs: Int) {
        val vibrator = vibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        val ms = durationMs.coerceIn(1, 1000).toLong()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(
                    VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE),
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(ms)
            }
        } catch (e: Throwable) {
            // 没权限或被系统限制时静默失败
        }
    }

    /**
     * 按这个键自己的振动设置开始振。
     *
     * @param repeatMode 0 只振一下 / 1 固定次数 / 2 按住期间一直振 / 3 再按一次才停
     */
    fun play(
        uid: String,
        context: Context,
        durationMs: Int,
        startDelayMs: Int,
        repeatMode: Int,
        repeatCount: Int,
        intervalMs: Int,
    ) {
        // 开关式：正在振的时候再按一次就停
        if (repeatMode == 3 && running.containsKey(uid)) {
            stop(uid)
            return
        }

        val token = ++seq
        running[uid] = token
        val ctx = context.applicationContext
        val duration = durationMs.coerceIn(1, 1000)
        val interval = intervalMs.coerceAtLeast(10).toLong()
        val count = repeatCount.coerceAtLeast(1)

        fun fire(index: Int) {
            if (running[uid] != token) return

            buzz(ctx, duration)

            val again = when (repeatMode) {
                1 -> index + 1 < count
                2, 3 -> true
                else -> false
            }
            if (again) {
                handler.postDelayed({ fire(index + 1) }, interval)
            } else {
                running.remove(uid)
            }
        }

        handler.postDelayed({ fire(0) }, startDelayMs.coerceAtLeast(0).toLong())
    }

    fun isRunning(uid: String): Boolean = running.containsKey(uid)

    fun stop(uid: String) {
        running.remove(uid)
    }

    fun stopAll() {
        running.clear()
    }

    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(VibratorManager::class.java)
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
}
