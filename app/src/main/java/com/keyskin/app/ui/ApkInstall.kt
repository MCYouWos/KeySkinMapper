package com.keyskin.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.keyskin.app.Toasts
import com.keyskin.app.data.I18n
import java.io.File

/**
 * 装包这一环。下载在 ApkDownloader 里自己做，落地就已经是 .apk，
 * 这里只负责问一句「现在安装吗」，然后交给系统安装器（用 FileProvider 授权）。
 *
 * 放在私有目录（cache/install）而不是公共「下载」目录：一是免得动用户自己的文件，
 * 二是 Android 10 起公共目录的文件只能经 content:// 读，系统安装器不认那种 URI。
 */
object ApkInstall {

    private const val MIME_APK = "application/vnd.android.package-archive"

    /** 用户已经点过「安装」、但被「安装未知应用」权限挡下来的那个包 */
    private var pending: File? = null
    private var pendingOwner: java.lang.ref.WeakReference<Activity>? = null

    /**
     * 从系统「安装未知应用」设置页回来时接着往下走。
     *
     * 点「安装」这个按钮本身就带 dismiss（确认弹窗会关掉），接着弹出的权限提示弹窗也会在
     * 跳设置时关掉，用户授权完回来一个弹窗都没有，之前那次「安装」的意图就丢了，
     * 只能自己再点一遍下载。这里记住那个包，回来的第一帧 resume 时如果权限已经给了就直接装。
     */
    fun onActivityResumed(act: Activity) {
        val apk = pending ?: return
        if (!apk.exists()) {
            clearPending()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !act.packageManager.canRequestPackageInstalls()
        ) {
            // 还没授权（可能只是在设置页转了一圈就回来了），继续等下一次 resume
            return
        }
        // 只在发起安装的那一页恢复；那一页已经不在了，就用当前这一页
        val owner = pendingOwner?.get()
        if (owner != null && owner !== act && !owner.isFinishing && !owner.isDestroyed) return
        clearPending()
        startInstall(act, apk)
    }

    private fun clearPending() {
        pending = null
        pendingOwner = null
    }

    /** 安装前的确认：不静默弹系统安装器，先问一句 */
    fun askInstall(act: Activity, apk: File) {
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(act)
            .setTitle(I18n.t("下载完成"))
            .setMessage(I18n.t("{0}\n已经下载好了，现在安装吗？", apk.name))
            .setNegativeButton(I18n.t("取消"), null)
            .setPositiveButton(I18n.t("安装")) { _, _ ->
                // 先记下来：万一接下来被权限挡到系统设置里，回来还能接着装
                pending = apk
                pendingOwner = java.lang.ref.WeakReference(act)
                startInstall(act, apk)
            }
            .create()
        // 下载/安装这一串弹窗都只能按按钮走：点外面、按返回键都不关
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        DialogKeeper.track(act, dialog, "apk.install") { a -> askInstall(a, apk) }
        dialog.fitCard(act)
        dialog.show()
        dialog.applyPillButtonStyle()
    }

    /** 交给系统安装器；Android 8 起还要先拿到「安装未知应用」这一项权限 */
    private fun startInstall(act: Activity, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !act.packageManager.canRequestPackageInstalls()
        ) {
            askInstallPermission(act)
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(act, act.packageName + ".files", apk)
            act.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, MIME_APK)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
            )
        }.onFailure { Toasts.show(act, I18n.t("安装失败")) }
    }

    private fun askInstallPermission(act: Activity) {
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(act)
            .setTitle(I18n.t("需要允许云键安装应用"))
            .setMessage(I18n.t("在系统设置的「安装未知应用」里给云键放行，再回来点安装"))
            .setNegativeButton(I18n.t("取消"), null)
            .setPositiveButton(I18n.t("去设置")) { _, _ ->
                runCatching {
                    act.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + act.packageName),
                        ),
                    )
                }.onFailure { Toasts.show(act, I18n.t("安装失败")) }
            }
            .create()
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        DialogKeeper.track(act, dialog, "apk.permission") { a -> askInstallPermission(a) }
        dialog.fitCard(act)
        dialog.show()
        dialog.applyPillButtonStyle()
    }
}
