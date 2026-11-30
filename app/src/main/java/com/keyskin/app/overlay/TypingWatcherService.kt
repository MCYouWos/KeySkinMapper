package com.keyskin.app.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.keyskin.app.data.AppLog
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 输入法（软键盘）显示状态的全局观察器。
 *
 * 由 [TypingWatcherService] 通过无障碍服务事件驱动更新，不需要轮询，
 * 变化时回调给 [OverlayService] 决定暂停 / 恢复浮层。
 */
object TypingState {

    @Volatile
    var imeVisible: Boolean = false
        private set

    /** 无障碍服务是否已经连上（用于判断权限到底有没有真的开起来） */
    @Volatile
    var serviceConnected: Boolean = false

    private val handler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun addListener(listener: (Boolean) -> Unit) {
        if (!listeners.contains(listener)) listeners.add(listener)
        listener(imeVisible)
    }

    fun removeListener(listener: (Boolean) -> Unit) {
        listeners.remove(listener)
    }

    fun update(visible: Boolean) {
        if (visible == imeVisible) return
        imeVisible = visible
        handler.post { listeners.forEach { runCatching { it(visible) } } }
    }
}

/**
 * 只干一件事的无障碍服务：盯着窗口变化，判断输入法窗口有没有显示出来。
 */
class TypingWatcherService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        TypingState.serviceConnected = true
        // 只关心窗口状态变化，尽量省电
        serviceInfo = (serviceInfo ?: AccessibilityServiceInfo()).apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOWS_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            notificationTimeout = 50
        }
        AppLog.i("Typing", "无障碍服务已连接，开始监听键盘状态")
        refresh()
        poller.removeCallbacks(pollTask)
        poller.postDelayed(pollTask, POLL_MS)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            -> refresh()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        poller.removeCallbacks(pollTask)
        TypingState.serviceConnected = false
        TypingState.update(false)
        AppLog.i("Typing", "无障碍服务断开")
        super.onDestroy()
    }

    /**
     * 判定「键盘真的还在屏幕上」。
     *
     * 只按「存在输入法窗口」会误判：部分 ROM（ColorOS 等）把键盘收起来之后，
     * 窗口列表里仍留着一条 TYPE_INPUT_METHOD 的隐藏窗口，于是永远当成在打字，
     * 服务就一直卡在暂停里不出来。
     *
     * 所以在「存在」之上再加一层：这个窗口必须真的占着键盘该有的高度、并且贴着屏幕下部。
     * 隐藏的残留窗口高度是 0，直接出局。
     */
    private fun refresh() {
        val probe = runCatching { probeIme() }.getOrNull() ?: return
        if (probe.visible != TypingState.imeVisible) {
            AppLog.i("Typing", "键盘" + (if (probe.visible) "弹出" else "收回") + " · " + probe.detail)
        }
        TypingState.update(probe.visible)
    }

    private class Probe(val visible: Boolean, val detail: String)

    private fun probeIme(): Probe {
        val list = windows ?: return Probe(false, "窗口列表不可用")
        val screenH = resources.displayMetrics.heightPixels
        var seen = 0
        val detail = StringBuilder()
        val rect = android.graphics.Rect()
        for (w in list) {
            if (w.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            seen++
            val ok = runCatching { w.getBoundsInScreen(rect) }.isSuccess
            if (!ok) continue
            val h = rect.height()
            val bottom = rect.bottom
            detail.append(" ime[h=").append(h)
                .append(" y=").append(rect.top).append('-').append(bottom).append(']')
            // 真的键盘：占着像样的高度，而且贴着屏幕下半部分。
            // 隐藏的残留窗口高度是 0（或退回 0,0,0,0），靠这条出局。
            if (h >= screenH / 8 && bottom >= screenH / 2) return Probe(true, detail.toString())
        }
        return Probe(false, if (seen == 0) "无输入法窗口" else detail.toString())
    }

    /** 事件有可能被系统吞掉，加一个便宜的兜底轮询（只看窗口列表，不读内容） */
    private val poller = Handler(Looper.getMainLooper())
    private val pollTask = object : Runnable {
        override fun run() {
            refresh()
            poller.postDelayed(this, POLL_MS)
        }
    }

    private companion object {
        /** 兜底轮询间隔：事件被 ROM 吞掉时靠它把状态拉回来 */
        const val POLL_MS = 600L
    }
}
