package com.keyskin.app.data

import java.util.UUID

/**
 * 一个“按键”：一串映射操作 + 两张图 + 位置大小 + 振动。
 *
 * 可选功能是三态：-1 = 跟随主页总控，0 = 这一键强制关，1 = 这一键强制开。
 */
data class KeyItem(
    var uid: String = UUID.randomUUID().toString(),
    var name: String = "",
    /** 这个按键要执行的映射操作，按列表顺序依次执行 */
    var actions: MutableList<MappingAction> = mutableListOf(),
    var normalPath: String? = null,
    var pressedPath: String? = null,
    /** 屏幕横向位置，0..1 的比例 */
    var xFraction: Float = 0.5f,
    /** 屏幕纵向位置，0..1 的比例 */
    var yFraction: Float = 0.5f,
    var sizeDp: Int = 80,
    /** 不透明度 0.05..1.0 */
    var opacity: Float = 1f,
    var locked: Boolean = true,
    /** 启用：不启用则这个按键完全不上浮层（不画、不接管触摸） */
    var enabled: Boolean = true,
    /** 属于哪一组按键（0 = 默认组）；浮层只显示当前组这一套 */
    var groupIndex: Int = 0,
    /** 隐藏：浮层上按 100% 透明渲染，看不见但仍然能点、仍然出效果；不改动自身透明度 */
    var hidden: Boolean = false,
    /** 像素风：这个键的图片不做平滑缩放 */
    var pixelStyleMode: Int = FOLLOW_GLOBAL,
    /** 按下时振动反馈 */
    var vibrateMode: Int = FOLLOW_GLOBAL,

    /** 振动模式，见 VIB_* */
    var vibRepeatMode: Int = VIB_ONCE,
    /** 振多少毫秒；-1 = 跟随主页设置 */
    var vibDurationMs: Int = -1,
    /** 按下后等多少毫秒才开始振 */
    var vibStartDelayMs: Int = 0,
    /** 固定次数振时，一共振几次 */
    var vibRepeatCount: Int = 3,
    /** 两次振动之间隔多少毫秒 */
    var vibIntervalMs: Int = 50,

    /** 高级版：按住时在正常图/按下图之间自动来回闪 */
    var blinkOnHold: Boolean = false,
    /** 闪烁延迟（毫秒）：每隔这么久换一张图 */
    var blinkIntervalMs: Int = 120,

    /** 透明度是否跟随主页的整体透明度；关掉就只用这个键自己的透明度 */
    var opacityFollowGlobal: Boolean = true,

    /** 按钮展示改为切换：按下后保持“按着”的样子，再点一下才恢复 */
    var visualToggle: Boolean = false,

    /** 切换按钮当前停在哪个态（true = 按下的样子）。存盘，停服务/重启后仍然保持 */
    var visualToggled: Boolean = false,

    /** 高级版：状态绑定开关 */
    var bindEnabled: Boolean = false,
    /** 绑定的其它按键 uid（可多个），空 = 没选 */
    var bindUids: MutableList<String> = mutableListOf(),
) {
    companion object {
        const val FOLLOW_GLOBAL = -1
        const val OFF = 0
        const val ON = 1

        /** 打一下（按下立刻松开） */
        const val REPEAT_NONE = 0
        /** 重复固定次数 */
        const val REPEAT_FIXED = 1
        /** 手指按着期间一直重复 */
        const val REPEAT_WHILE_HELD = 2

        /** 打一下就走，不保持按下 */
        const val HOLD_NONE = 0
        /** 按住直到手指松开 */
        const val HOLD_UNTIL_RELEASE = 1
        /** 第一次点按下、再点一次抬起（开关式） */
        const val HOLD_TOGGLE = 2

        /** 按住期间连发（备用方案：不依赖真键盘通道，任何时候都不会冻住触摸） */
        const val HOLD_SAFE = 3

        /** 只振一下（默认） */
        const val VIB_ONCE = 0
        /** 振固定次数 */
        const val VIB_FIXED = 1
        /** 手指按着期间一直振 */
        const val VIB_WHILE_HELD = 2
        /** 再按一次才停（开关式） */
        const val VIB_TOGGLE = 3

        fun resolve(mode: Int, global: Boolean): Boolean = when (mode) {
            ON -> true
            OFF -> false
            else -> global
        }

        /** 有没有至少一条能真正输出的映射操作 */
        fun hasOutput(actions: List<MappingAction>): Boolean =
            actions.any { it.keyCode > 0 || it.kind == MappingAction.KIND_FUNC }

        /**
         * 列表 / 选择弹窗里显示的按键名称。
         * 名字没填的就退回键码摘要（比如「1」「esc」），别一律显示「未命名」，
         * 否则选择弹窗里一堆按键看起来都同名。
         */
        fun displayName(item: KeyItem): String {
            val raw = item.name.trim()
            if (raw.isNotEmpty()) return raw
            // 用结构判断（有没有操作）代替对中文串的比较，翻译后逻辑也不会断
            if (item.actions.isEmpty()) return I18n.t("未命名按键")
            val summary = actionsSummary(item.actions)
            return if (summary.isBlank()) I18n.t("未命名按键") else summary
        }

        /** 主页 / 浮层上用来显示的一行摘要 */
        fun actionsSummary(actions: List<MappingAction>): String {
            if (actions.isEmpty()) return I18n.t("未设置映射操作")
            if (actions.size == 1) {
                val only = actions[0]
                if (only.kind == MappingAction.KIND_FUNC) {
                    return when (only.funcType) {
                        MappingAction.FUNC_DISABLE_BUTTONS -> I18n.t("功能 · 停用按键")
                        MappingAction.FUNC_ENABLE_BUTTONS -> I18n.t("功能 · 启用按键")
                        MappingAction.FUNC_HIDE_BUTTONS -> I18n.t("功能 · 隐身")
                        MappingAction.FUNC_SHOW_BUTTONS -> I18n.t("功能 · 取消隐身")
                        else -> I18n.t("功能操作")
                    }
                }
                return KeyNames.of(only.keyCode)
            }
            val first = KeyNames.of(actions[0].keyCode)
            return I18n.t("{0} 等 {1} 项", first, actions.size)
        }
    }
}
