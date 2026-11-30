package com.keyskin.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.keyskin.app.overlay.OverlayService
import java.io.File
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * 兜底：任何未捕获异常先写一份到 files/crash_last.txt，
 * 之后再交给系统处理（该崩还是崩，但至少能拿到原因）。
 */
class App : Application() {

    /** 当前还活着的页面（弱引用，避免泄漏） */
    private val liveActivities = java.util.Collections.newSetFromMap(
        java.util.WeakHashMap<android.app.Activity, Boolean>(),
    )

    /**
     * 主题切换后，把不在前台的其他页面当场按新主题重建一遍。
     * 它们都处于 paused/stopped，用户看不见重建过程；等他点返回时，
     * 那一页早已是新主题的成品，不会先闪一下旧配色再切。
     */
    fun recreateStoppedActivities(except: android.app.Activity?) {
        // 同一时刻只有一个页面处于 resumed，就是发起切换的这一页；
        // 其余都在 paused/stopped，重建用户看不见
        liveActivities.toList().forEach { act ->
            if (act === except || act.isFinishing || act.isDestroyed) return@forEach
            runCatching { act.recreate() }
        }
    }

    /**
     * 换配色时立刻把还活着的每一页就地刷一遍。
     *
     * 不能等页面自己重建后再刷：处于后台的页面被 recreate 之后并不会真的绘制，
     * 挂在首帧上的那一次刷色根本不会被调用，用户回到那一页时看到的就是旧底色。
     * 这里直接对现有 View 树改色，跟绘制时机无关。
     */
    fun retintAll() {
        liveActivities.toList().forEach { act ->
            if (act.isFinishing || act.isDestroyed) return@forEach
            val decor = act.window?.decorView ?: return@forEach
            runCatching { com.keyskin.app.ui.AccentTint.apply(act, decor) }
                .onFailure { com.keyskin.app.data.AppLog.i("Tint", "retintAll 失败：$it") }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // 语言切换：不能在 attachBaseContext 里做——那时 applicationContext 还是 null，
        // LocaleManager 读配置会 NPE，而且崩在崩溃捕获模块装好之前，连日志都没有。
        // 这里放在 onCreate、并包一层兜底：即使配置坏了也只回退「跟随系统」，不闪退。
        runCatching {
            com.keyskin.app.data.LocaleManager.applyDefault(this)
        }
        // 系统「应用语言」（Android 13+）或系统语言被改：先刷新全局语言缓存，
        // 页面本身由系统按新的 Configuration 重建，重建后 I18n 就用上新语言了
        registerComponentCallbacks(object : android.content.ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
                runCatching { com.keyskin.app.data.LocaleManager.applyDefault(this@App) }
            }

            override fun onLowMemory() = Unit
        })
        com.keyskin.app.data.AppLog.init(this)
        com.keyskin.app.data.AppLog.i("App", "启动，进程 ${android.os.Process.myPid()}")

        // 统计云键自己有几个界面还“活着”：任何一页在前台，就算在 App 内，
        // 勾了「在云键内不显示按键」时浮层就收起来（只靠 MainActivity 会漏掉编辑页等二级页）
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0

            override fun onActivityStarted(activity: Activity) {
                started++
                if (started == 1) OverlayService.appForeground(true)
            }

            override fun onActivityStopped(activity: Activity) {
                started--
                if (started <= 0) {
                    started = 0
                    OverlayService.appForeground(false)
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                liveActivities.add(activity)
                applyEdgeToEdge(activity)
                // 配色：页面一建好就刷（post 不等绘制，后台被重建的页面也能跑到），
                // 不再只依赖首帧那一下
                activity.window?.decorView?.let { decor ->
                    decor.post {
                        runCatching { com.keyskin.app.ui.AccentTint.apply(activity, decor) }
                    }
                }
                // 换语言时盖了截图遮罩：这一页画出第一帧后把遮罩淡出，不会先闪一下黑
                if (com.keyskin.app.ui.TransitionVeil.isActive()) {
                    activity.window?.decorView?.let { decor ->
                        decor.viewTreeObserver.addOnPreDrawListener(
                            object : android.view.ViewTreeObserver.OnPreDrawListener {
                                override fun onPreDraw(): Boolean {
                                    decor.viewTreeObserver.removeOnPreDrawListener(this)
                                    decor.postDelayed({ com.keyskin.app.ui.TransitionVeil.dismiss() }, 60)
                                    return true
                                }
                            },
                        )
                    }
                }
                // 全 App 按钮统一按下动画：等这一页首次绘制完（尺寸都量好了）再扫一遍，
                // 这样高度判断才准，自绘按钮也能补上缩放反馈
                activity.window?.decorView?.let { decor ->
                    decor.viewTreeObserver.addOnPreDrawListener(
                        object : android.view.ViewTreeObserver.OnPreDrawListener {
                            override fun onPreDraw(): Boolean {
                                decor.viewTreeObserver.removeOnPreDrawListener(this)
                                // 配色优先：XML 里写死的默认蓝（主按钮、底部胶囊、整页纸色）
                                // 在首帧画出来之前先按当前配色重刷一遍
                                runCatching { com.keyskin.app.ui.AccentTint.apply(activity, decor) }
                                    .onFailure { com.keyskin.app.data.AppLog.i("Tint", "首帧刷色失败：$it") }
                                com.keyskin.app.ui.applyButtonPressScale(decor)
                                // 列表、卡片往往是之后才填进来的：每次全局布局再扫一遍，
                                // 晚到的视图也能立刻按当前配色上色，不用重启 App
                                decor.viewTreeObserver.addOnGlobalLayoutListener(
                                    object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                                        private var last = 0L
                                        private val trailing = Runnable {
                                            runCatching { com.keyskin.app.ui.AccentTint.apply(activity, decor) }
                                        }
                                        override fun onGlobalLayout() {
                                            val now = android.os.SystemClock.uptimeMillis()
                                            if (now - last < 250) {
                                                // 被节流丢掉的是「最后一次布局」：补一次延迟刷，
                                                // 否则晚进来的卡片会一直停在原色
                                                decor.removeCallbacks(trailing)
                                                decor.postDelayed(trailing, 260)
                                                return
                                            }
                                            last = now
                                            runCatching { com.keyskin.app.ui.AccentTint.apply(activity, decor) }
                                        }
                                    },
                                )
                                return true
                            }
                        },
                    )
                }
            }
            override fun onActivityResumed(activity: Activity) {
                // 从「安装未知应用」设置页授权回来：把那次没走完的安装接着做完
                com.keyskin.app.ui.ApkInstall.onActivityResumed(activity)
                // 回到前台这一页补一次配色：切换配色后返回，页面可能还没走完重建
                runCatching {
                    activity.window?.decorView?.let { com.keyskin.app.ui.AccentTint.apply(activity, it) }
                }
            }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) {
                liveActivities.remove(activity)
            }
        })
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val trace = throwable.stackTraceToString()
                File(filesDir, "crash_last.txt").writeText(trace)
                // Java 层的未捕获异常也进 App 运行日志，不用连电脑抓 logcat 也能看到
                com.keyskin.app.data.AppLog.i("Crash", trace.take(2000))
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /**
     * 全面屏 + 刘海适配（照 KernelSU UI Kit 的做法）：
     * 1) 关掉系统给窗口留的白边（decorFitsSystemWindows=false），窗口铺满整块屏幕，
     *    包括横屏时的挖孔区，系统就没法在左边塞一条黑边；
     * 2) 状态栏、导航栏都透明，页面自己的底色一路铺到屏幕边；
     * 3) 内容按「状态栏 + 导航栏 + 挖孔安全区」的内边距往里收，
     *    视觉上等于系统里的「显示顶部区域」，挖孔那条显示的是页面底色。
     */
    private fun applyEdgeToEdge(activity: Activity) {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
        }

        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        // 页面自己写死的内边距要保留，安全区是叠加在它上面的，不能直接覆盖
        var base: IntArray? = null
        ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val root = (v as ViewGroup).getChildAt(0)
            if (root != null) {
                val b = base ?: intArrayOf(
                    root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom
                ).also { base = it }
                val l = b[0] + bars.left
                val t = b[1] + bars.top
                val r = b[2] + bars.right
                val bt = b[3] + bars.bottom
                if (root.paddingLeft != l || root.paddingTop != t ||
                    root.paddingRight != r || root.paddingBottom != bt
                ) root.setPadding(l, t, r, bt)
            }
            insets
        }
        ViewCompat.requestApplyInsets(content)
    }
}
