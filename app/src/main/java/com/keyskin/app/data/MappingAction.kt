package com.keyskin.app.data

import java.util.UUID

/**
 * 一个「映射操作」：一次要输出的键码 + 它自己的时间 / 重复 / 按住设置。
 *
 * 一个悬浮按钮可以挂多条，按列表顺序执行：
 * 第 1 条的 startDelayMs 相对“手指按下”计时，
 * 之后每一条都相对“上一条开始执行”计时 —— 这就是面板里的“时间”。
 */
data class MappingAction(
    var id: String = UUID.randomUUID().toString(),
    /** Android KeyEvent 数字键码，0 = 不输出 */
    var keyCode: Int = 0,
    /** 距上一条操作开始执行后等多少毫秒再执行这条（第一条相对按下时刻） */
    var startDelayMs: Int = 0,
    /** 重复方式，见 KeyItem.REPEAT_* */
    var repeatMode: Int = KeyItem.REPEAT_NONE,
    var repeatCount: Int = 3,
    var repeatIntervalMs: Int = 100,
    /** 按住方式，见 KeyItem.HOLD_* */
    var holdMode: Int = KeyItem.HOLD_NONE,
    /** 这条是普通键码操作，还是功能操作 */
    var kind: Int = KIND_KEY,
    /** 功能操作的子类型，见 FUNC_* */
    var funcType: Int = 0,
    /** 功能操作要作用的按键 uid（停用按键用） */
    var funcTargets: MutableList<String> = mutableListOf(),
    /** 功能操作：再按一次时把这次被它停用的按键恢复启用（开关式） */
    var funcRestoreOnSecondPress: Boolean = false,
    /** 用户给这条操作起的名字 / 备注，空串表示没起名（列表里退回「操作 N」） */
    var name: String = "",
) {

    /** 列表标题：有备注就用备注，没有就退回「操作 N」 */
    fun titleOr(index: Int): String = name.ifBlank { I18n.t("操作 {0}", index + 1) }

    /** 列表里显示的一行摘要；[nameOf] 用来把按键 uid 换成名字（功能操作需要） */
    fun summary(nameOf: (String) -> String = { "" }): String {
        if (kind == KIND_FUNC) {
            val fn = when (funcType) {
                FUNC_DISABLE_BUTTONS -> I18n.t("停用按键")
                FUNC_ENABLE_BUTTONS -> I18n.t("启用按键")
                FUNC_HIDE_BUTTONS -> I18n.t("隐身")
                FUNC_SHOW_BUTTONS -> I18n.t("取消隐身")
                else -> I18n.t("功能")
            }
            val names = funcTargets.map { nameOf(it) }.filter { it.isNotBlank() }
            val tail = when {
                names.isEmpty() -> I18n.t("（还没选按键）")
                names.size <= 3 -> I18n.t("：") + names.joinToString(I18n.t("、"))
                else -> I18n.t("：") + names.take(3).joinToString(I18n.t("、")) + I18n.t(" 等 {0} 个", names.size)
            }
            val toggleText = when {
                !funcRestoreOnSecondPress -> ""
                funcType == FUNC_ENABLE_BUTTONS -> I18n.t("（再按停用）")
                funcType == FUNC_HIDE_BUTTONS -> I18n.t("（再按显示）")
                funcType == FUNC_SHOW_BUTTONS -> I18n.t("（再按隐身）")
                else -> I18n.t("（再按恢复）")
            }
            return I18n.t("功能 · {0}{1}{2}", fn, tail, toggleText)
        }
        val key = KeyNames.of(keyCode)
        val hold = when (holdMode) {
            KeyItem.HOLD_UNTIL_RELEASE -> I18n.t("按住")
            KeyItem.HOLD_TOGGLE -> I18n.t("开关")
            KeyItem.HOLD_SAFE -> I18n.t("连发")
            else -> ""
        }
        val repeat = when (repeatMode) {
            KeyItem.REPEAT_FIXED -> I18n.t("重复 {0} 次", repeatCount)
            KeyItem.REPEAT_WHILE_HELD -> I18n.t("按住重复")
            else -> ""
        }
        val parts = mutableListOf(key)
        if (hold.isNotBlank()) parts.add(hold)
        if (repeat.isNotBlank()) parts.add(repeat)
        parts.add(I18n.t("延迟 {0}ms", startDelayMs))
        return parts.joinToString(" · ")
    }

    companion object {
        const val KIND_KEY = 0
        const val KIND_FUNC = 1

        /** 功能操作：停用按键（按下就立刻把选中的按键停用） */
        const val FUNC_DISABLE_BUTTONS = 1
        /** 功能操作：启用按键（按下就立刻把选中的按键重新启用） */
        const val FUNC_ENABLE_BUTTONS = 2
        /** 功能操作：隐身（按下就立刻把选中的按键设成隐身） */
        const val FUNC_HIDE_BUTTONS = 3
        /** 功能操作：取消隐身（按下就立刻把选中的按键恢复显示） */
        const val FUNC_SHOW_BUTTONS = 4

        /** 给新加的一条一个合理默认值：点一下输出，无延迟 */
        fun default(): MappingAction = MappingAction()
    }
}
