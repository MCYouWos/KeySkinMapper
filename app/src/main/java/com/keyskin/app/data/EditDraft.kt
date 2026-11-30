package com.keyskin.app.data

import java.io.File

/**
 * 「正在编辑的那一条按键」的内存副本（编辑会话）。
 *
 * 进编辑页时把这一条登记在这里；编辑页本身，以及它下面的映射操作页、单条操作面板、
 * 功能操作页、振动设置页，改的都是这一份内存对象，**谁也不落盘**。
 * 只有点「保存」（编辑页底栏的保存，或主页那个未保存提示里的保存）才写回配置。
 *
 * 所以任何一步没保存就退出去，配置都不会被偷偷改动 —— 以前进二级页前先把整条按键
 * upsert 一遍，导致「什么都没改也建出一条空操作 / 自动保存」，现在这条路被去掉了。
 */
object EditDraft {

    private var item: KeyItem? = null

    /** 进编辑页时登记这一条（新建的键也走这里，磁盘上还没有它） */
    fun hold(item: KeyItem) {
        this.item = item
    }

    fun peek(): KeyItem? = item

    fun find(uid: String): KeyItem? = item?.takeIf { it.uid == uid }

    fun owns(uid: String): Boolean = item?.uid == uid

    /** 子页面改动后调用：只要这一条还在这份草稿里就什么都不写盘（落盘只认「保存」） */
    fun upsert(store: KeyStore, item: KeyItem) {
        if (!owns(item.uid)) store.upsert(item)
    }

    fun clear() {
        item = null
    }

    /** 草稿图 → 正式图：同路径覆盖后再把草稿删掉；不是草稿的路径原样返回 */
    fun commitImages(filesDir: File, item: KeyItem) {
        item.normalPath = commitOne(filesDir, item.uid, "normal", item.normalPath)
        item.pressedPath = commitOne(filesDir, item.uid, "pressed", item.pressedPath)
    }

    private fun commitOne(filesDir: File, uid: String, suffix: String, path: String?): String? {
        if (path == null) return null
        val src = File(path)
        val draft = File(filesDir, "draft_images")
        if (!src.isFile || src.parentFile?.absolutePath != draft.absolutePath) return path
        val dir = File(filesDir, "images").apply { if (!exists()) mkdirs() }
        val target = File(dir, "${uid}_$suffix.png")
        return try {
            runCatching { if (target.exists()) target.delete() }
            src.copyTo(target, overwrite = true)
            src.delete()
            target.absolutePath
        } catch (e: Throwable) {
            path
        }
    }

    /** 放弃这次编辑：内存副本丢掉，草稿目录里这个键的图也一起清掉，不留半截东西 */
    fun discard(filesDir: File, uid: String) {
        item = null
        File(filesDir, "draft_images/${uid}_normal.png").delete()
        File(filesDir, "draft_images/${uid}_pressed.png").delete()
    }
}
