package com.keyskin.app.data

/**
 * 编辑页「改了但没保存就返回」时的暂存草稿。
 * 返回主页后由主页弹窗决定：放弃就丢掉，继续编辑就带着草稿重新打开编辑页。
 */
object PendingEdit {

    private var uid: String? = null
    private var draft: KeyItem? = null

    fun hold(item: KeyItem) {
        uid = item.uid
        draft = item
    }

    fun peek(): KeyItem? = draft

    /** 取出草稿（不销毁，重新打开编辑页时还会用一次） */
    fun get(uid: String): KeyItem? = if (this.uid == uid) draft else null

    fun clear() {
        uid = null
        draft = null
    }
}
