package com.keyskin.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 用 SharedPreferences + JSON 存所有按键配置，不依赖数据库。
 */
class KeyStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("keyskin", Context.MODE_PRIVATE)

    var globalScale: Float
        get() = prefs.getFloat(KEY_SCALE, 1f)
        set(value) {
            prefs.edit().putFloat(KEY_SCALE, value).apply()
        }

    /** 整体透明度：和每个键自己的透明度相乘，0.1..1.0 */
    var globalOpacity: Float
        get() = prefs.getFloat(KEY_GLOBAL_OPACITY, 0.5f).coerceIn(0.1f, 1f)
        set(value) {
            prefs.edit().putFloat(KEY_GLOBAL_OPACITY, value.coerceIn(0.1f, 1f)).apply()
        }

    /** 高级版：解锁连发/重复等进阶功能（口令解锁，存在本机） */
    var proUnlocked: Boolean
        get() = prefs.getBoolean("pro_unlocked", false)
        set(value) {
            prefs.edit().putBoolean("pro_unlocked", value).apply()
        }

    /** 按下时振动（触感反馈） */
    var vibrate: Boolean
        get() = prefs.getBoolean(KEY_VIBRATE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_VIBRATE, value).apply()
        }

    /** 振动时长，毫秒 */
    var vibrateMs: Int
        get() = prefs.getInt(KEY_VIBRATE_MS, 20).coerceIn(5, 200)
        set(value) {
            prefs.edit().putInt(KEY_VIBRATE_MS, value.coerceIn(5, 200)).apply()
        }

    /** 锁定布局：开启后所有按键都不能拖动，只能使用 */
    var layoutLocked: Boolean
        get() = prefs.getBoolean(KEY_LAYOUT_LOCKED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LAYOUT_LOCKED, value).apply()
        }

    /** 竖屏时自动暂停服务（横屏游戏时不挡视野） */
    var pauseInPortrait: Boolean
        get() = prefs.getBoolean(KEY_PAUSE_PORTRAIT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PAUSE_PORTRAIT, value).apply()
        }

    /** 打字时自动暂停服务（输入法收回后自动恢复；不影响竖屏暂停） */
    var pauseOnTyping: Boolean
        get() = prefs.getBoolean(KEY_PAUSE_TYPING, true)
        set(value) {
            prefs.edit().putBoolean(KEY_PAUSE_TYPING, value).apply()
        }

    /** 在云键自己的界面里不显示悬浮按键（回到桌面 / 别的 App 才显示） */
    var hideInApp: Boolean
        get() = prefs.getBoolean(KEY_HIDE_IN_APP, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HIDE_IN_APP, value).apply()
        }

    /** 配色方案（PaletteId 的 key），只影响强调色那一层 */
    var themePalette: String
        get() = prefs.getString("theme_palette", "sky") ?: "sky"
        set(value) {
            prefs.edit().putString("theme_palette", value).apply()
        }

    /** 首次启动的导览是否已经走完（走完就不再弹） */
    var onboardingDone: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()
        }

    /** root 工作模式 */
    var useRootMode: Boolean
        get() = prefs.getBoolean(KEY_USE_ROOT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_USE_ROOT, value).apply()
        }

    /** Shizuku 工作模式（两条通道可同时打开，注入优先 root） */
    var useShizukuMode: Boolean
        get() = prefs.getBoolean(KEY_USE_SHIZUKU, false)
        set(value) {
            prefs.edit().putBoolean(KEY_USE_SHIZUKU, value).apply()
        }

    /** 像素风：缩放图片时不做平滑插值，低清像素图放大后保持硬边 */
    var pixelStyle: Boolean
        get() = prefs.getBoolean(KEY_PIXEL_STYLE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_PIXEL_STYLE, value).apply()
        }

    /** 当前生效的分组（浮层只显示这一组）。分组名列表见 [groupNames] */
    var activeGroup: Int
        get() = prefs.getInt(KEY_ACTIVE_GROUP, 0).coerceAtLeast(0)
        set(value) {
            prefs.edit().putInt(KEY_ACTIVE_GROUP, value.coerceAtLeast(0)).apply()
        }

    /** 分组名列表（按索引对应 KeyItem.groupIndex）；没有记录时兜底一个默认组 */
    fun groupNames(): MutableList<String> {
        val raw = prefs.getString(KEY_GROUP_NAMES, null)
        val fallback = I18n.t("默认分组")
        val list = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.optString(it, "").ifBlank { fallback } }
        }.getOrNull()?.toMutableList()
        return if (list.isNullOrEmpty()) mutableListOf(fallback) else list
    }

    fun saveGroupNames(names: List<String>) {
        prefs.edit().putString(KEY_GROUP_NAMES, JSONArray(names).toString()).apply()
    }

    /**
     * 每个分组是否「在用」（在用中的组会一起显示在浮层上，可多组同时使用）。
     * 长度按当前分组数补齐：缺省 / 越界一律视为在用，旧配置不用迁移。
     */
    fun enabledGroups(): BooleanArray {
        val count = groupNames().size
        val raw = prefs.getString(KEY_GROUP_ENABLED, null)
        val parsed = runCatching {
            val arr = JSONArray(raw)
            BooleanArray(arr.length()) { arr.optBoolean(it, true) }
        }.getOrNull()
        return BooleanArray(count) { i -> parsed?.getOrNull(i) ?: true }
    }

    fun isGroupEnabled(index: Int): Boolean = enabledGroups().getOrElse(index) { true }

    fun setGroupEnabled(index: Int, enabled: Boolean) {
        if (index !in groupNames().indices) return
        val flags = enabledGroups()
        flags[index] = enabled
        saveEnabledGroups(flags)
    }

    fun saveEnabledGroups(flags: BooleanArray) {
        prefs.edit().putString(KEY_GROUP_ENABLED, JSONArray(flags.toList()).toString()).apply()
    }

    fun loadItems(): MutableList<KeyItem> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return mutableListOf()
        return itemsFromJson(raw)
    }

    /** 从 JSON 字符串还原按键列表（备份导入也走这里，保证只有一套解析逻辑） */
    fun itemsFromJson(raw: String): MutableList<KeyItem> {
        val result = mutableListOf<KeyItem>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                result.add(
                    KeyItem(
                        uid = o.optString("uid"),
                        name = o.optString("name", ""),
                        actions = parseActions(o),
                        normalPath = o.optString("normalPath", "").ifBlank { null },
                        pressedPath = o.optString("pressedPath", "").ifBlank { null },
                        xFraction = o.optDouble("x", 0.5).toFloat(),
                        yFraction = o.optDouble("y", 0.5).toFloat(),
                        sizeDp = o.optInt("sizeDp", 80),
                        opacity = o.optDouble("opacity", 1.0).toFloat().coerceIn(0.05f, 1f),
                        locked = o.optBoolean("locked", true),
                        enabled = o.optBoolean("enabled", true),
                        hidden = o.optBoolean("hidden", false),
                        // 分组索引超出当前分组数（比如导入的包带分组号）就兜到最后一组
                        groupIndex = o.optInt("group", 0).coerceIn(0, groupNames().size - 1),
                        pixelStyleMode = o.optInt("pixelStyleMode", KeyItem.FOLLOW_GLOBAL),
                        vibrateMode = o.optInt("vibrateMode", KeyItem.FOLLOW_GLOBAL),
                        vibRepeatMode = o.optInt("vibRepeatMode", KeyItem.VIB_ONCE),
                        vibDurationMs = o.optInt("vibDurationMs", -1),
                        vibStartDelayMs = o.optInt("vibStartDelayMs", 0),
                        vibRepeatCount = o.optInt("vibRepeatCount", 3).coerceAtLeast(1),
                        vibIntervalMs = o.optInt("vibIntervalMs", 50).coerceAtLeast(10),
                        blinkOnHold = o.optBoolean("blinkOnHold", false),
                        blinkIntervalMs = o.optInt("blinkIntervalMs", 120).coerceIn(20, 2000),
                        opacityFollowGlobal = o.optBoolean("opacityFollowGlobal", true),
                        visualToggle = o.optBoolean("visualToggle", false),
                        visualToggled = o.optBoolean("visualToggled", false),
                        bindEnabled = o.optBoolean("bindEnabled", false),
                        // 新格式是一串 bindUids；旧配置只有单个 bindUid，读的时候并进列表
                        bindUids = run {
                            val list = mutableListOf<String>()
                            val arr = o.optJSONArray("bindUids")
                            if (arr != null) {
                                for (k in 0 until arr.length()) {
                                    val v = arr.optString(k, "")
                                    if (v.isNotBlank() && !list.contains(v)) list.add(v)
                                }
                            }
                            if (list.isEmpty()) {
                                val legacy = o.optString("bindUid", "")
                                if (legacy.isNotBlank()) list.add(legacy)
                            }
                            list
                        },
                    ),
                )
            }
        } catch (e: Throwable) {
            // 配置损坏就当空的，不让 App 崩
        }
        return result
    }

    fun saveItems(items: List<KeyItem>) {
        prefs.edit().putString(KEY_ITEMS, itemsToJson(items)).apply()
    }

    /**
     * 按键列表转 JSON。备份导出时可以传入 [mapPath] 把私有目录的绝对路径换成包内相对路径。
     */
    fun itemsToJson(
        items: List<KeyItem>,
        mapPath: (KeyItem, String?) -> String = { _, path -> path ?: "" },
    ): String {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("uid", item.uid)
                    put("name", item.name)
                    put("actions", actionsToJson(item.actions))
                    put("normalPath", mapPath(item, item.normalPath))
                    put("pressedPath", mapPath(item, item.pressedPath))
                    put("x", item.xFraction.toDouble())
                    put("y", item.yFraction.toDouble())
                    put("sizeDp", item.sizeDp)
                    put("opacity", item.opacity.toDouble())
                    put("locked", item.locked)
                    put("enabled", item.enabled)
                    put("hidden", item.hidden)
                    put("group", item.groupIndex)
                    put("pixelStyleMode", item.pixelStyleMode)
                    put("vibrateMode", item.vibrateMode)
                    put("vibRepeatMode", item.vibRepeatMode)
                    put("vibDurationMs", item.vibDurationMs)
                    put("vibStartDelayMs", item.vibStartDelayMs)
                    put("vibRepeatCount", item.vibRepeatCount)
                    put("vibIntervalMs", item.vibIntervalMs)
                    put("blinkOnHold", item.blinkOnHold)
                    put("blinkIntervalMs", item.blinkIntervalMs)
                    put("opacityFollowGlobal", item.opacityFollowGlobal)
                    put("visualToggle", item.visualToggle)
                    put("visualToggled", item.visualToggled)
                    put("bindEnabled", item.bindEnabled)
                    put("bindUids", JSONArray(item.bindUids))
                    // 老字段不再写；迁移逻辑在 parseActions 里
                },
            )
        }
        return array.toString()
    }

    /** 只改某个键“切换后的态”并立刻存盘（浮层按下时用，不整份重写也行，这里图简单） */
    fun setVisualToggled(uid: String, toggled: Boolean) {
        val items = loadItems()
        val target = items.firstOrNull { it.uid == uid } ?: return
        if (target.visualToggled == toggled) return
        target.visualToggled = toggled
        saveItems(items)
    }

    fun upsert(item: KeyItem) {
        val items = loadItems()
        val index = items.indexOfFirst { it.uid == item.uid }
        if (index >= 0) items[index] = item else items.add(item)
        saveItems(items)
    }

    fun delete(uid: String) {
        saveItems(loadItems().filterNot { it.uid == uid })
    }


    /**
     * 读映射操作列表。
     * 新格式：[{id,keyCode,delay,repeatMode,repeatCount,repeatInterval,holdMode}, ...]
     * 老格式：单条 keyCode + startDelayMs/repeatMode/... —— 自动迁移成第一条操作，行为不变。
     */
    private fun parseActions(o: JSONObject): MutableList<MappingAction> {
        val result = mutableListOf<MappingAction>()
        val array = o.optJSONArray("actions")
        if (array != null) {
            for (i in 0 until array.length()) {
                val a = array.optJSONObject(i) ?: continue
                val parsed = MappingAction(
                        id = a.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                        keyCode = a.optInt("keyCode", 0).coerceAtLeast(0),
                        startDelayMs = a.optInt("startDelayMs", 0).coerceAtLeast(0),
                        repeatMode = a.optInt("repeatMode", KeyItem.REPEAT_NONE),
                        repeatCount = a.optInt("repeatCount", 3).coerceAtLeast(1),
                        repeatIntervalMs = a.optInt("repeatIntervalMs", 100).coerceAtLeast(10),
                        holdMode = a.optInt("holdMode", KeyItem.HOLD_NONE),
                        kind = a.optInt("kind", MappingAction.KIND_KEY),
                        funcType = a.optInt("funcType", 0),
                        funcRestoreOnSecondPress = a.optBoolean("funcRestoreOnSecondPress", false),
                        // 老配置里没有 name：缺省空串，不写回去
                        name = a.optString("name", ""),
                        funcTargets = run {
                            val list = mutableListOf<String>()
                            val arr = a.optJSONArray("funcTargets")
                            if (arr != null) {
                                for (k in 0 until arr.length()) list.add(arr.optString(k, ""))
                            }
                            list.filter { it.isNotBlank() }.toMutableList()
                        },
                    )
                // 兼容：早期版本把「停用按键」的 funcType 存成 0，导致更新后功能操作失效、
                // 必须重新保存一次才恢复。这里在读取时统一纠正成 1。
                if (parsed.kind == MappingAction.KIND_FUNC && parsed.funcType == 0) {
                    parsed.funcType = MappingAction.FUNC_DISABLE_BUTTONS
                }
                result.add(parsed)
            }
            return result
        }

        // 老配置：一个键只有一个键码
        val legacyCode = o.optInt("keyCode", 0).coerceAtLeast(0)
        if (legacyCode > 0) {
            result.add(
                MappingAction(
                    keyCode = legacyCode,
                    startDelayMs = o.optInt("startDelayMs", 0).coerceAtLeast(0),
                    repeatMode = o.optInt("repeatMode", KeyItem.REPEAT_NONE),
                    repeatCount = o.optInt("repeatCount", 3).coerceAtLeast(1),
                    repeatIntervalMs = o.optInt("repeatIntervalMs", 100).coerceAtLeast(10),
                    holdMode = o.optInt("holdMode", KeyItem.HOLD_NONE),
                ),
            )
        }
        return result
    }

    private fun actionsToJson(actions: List<MappingAction>): JSONArray {
        val array = JSONArray()
        actions.forEach { a ->
            array.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("keyCode", a.keyCode)
                    put("startDelayMs", a.startDelayMs)
                    put("repeatMode", a.repeatMode)
                    put("repeatCount", a.repeatCount)
                    put("repeatIntervalMs", a.repeatIntervalMs)
                    put("holdMode", a.holdMode)
                    put("kind", a.kind)
                    put("funcType", a.funcType)
                    put("funcTargets", JSONArray(a.funcTargets))
                    put("funcRestoreOnSecondPress", a.funcRestoreOnSecondPress)
                    if (a.name.isNotBlank()) put("name", a.name)
                },
            )
        }
        return array
    }

    companion object {
        /** 默认分组名：三语的默认名都认（存盘里可能是任意一语的旧文案） */
        private val DEFAULT_GROUP_NAMES = listOf("默认分组", "Default", "預設分組", "デフォルトグループ")
        private val AUTO_SUFFIX = Regex("^(.+)\\((\\d+)\\)$")

        /**
         * 分组名的显示值：还是默认名（用户没真正改过）就按当前语言翻；
         * 用户改过名就原样显示，不再翻译。
         */
        fun displayGroupName(name: String): String {
            // 只有「默认分组」跟语言走（含带 (2) 的写法）；用户或导入新建的组名一律原样显示，
            // 不因为后来切换语言再翻一次
            val trimmed = name.trim()
            val m = AUTO_SUFFIX.matchEntire(trimmed)
            val base = if (m != null) m.groupValues[1].trim() else trimmed
            val suffix = if (m != null) m.groupValues[2] else ""
            if (base !in DEFAULT_GROUP_NAMES) return name
            return I18n.t("默认分组") + suffix
        }

        /** 这个组名是不是「默认分组」（四语默认名都算） */
        fun isDefaultGroupName(name: String): Boolean = name.trim() in DEFAULT_GROUP_NAMES

        /**
         * 取一个没被占用的组名：没冲突原样用，冲突就依次试「名字(2)」「名字(3)」…
         * @param skipIndex 改名的那个组自己不算冲突（-1 表示不做例外）
         */
        fun uniqueGroupName(base: String, names: List<String>, skipIndex: Int = -1): String {
            val clean = base.trim()
            fun taken(candidate: String) = names.indices.any { i ->
                i != skipIndex && sameGroupName(names[i], candidate)
            }
            if (!taken(clean)) return clean
            var n = 2
            while (taken("$clean($n)")) n++
            return "$clean($n)"
        }

        /** 同一个组名的不同写法（默认分组、自动名的四语）折成同一个串，用来查重 */
        private fun canonicalGroupName(name: String): String {
            val trimmed = name.trim()
            val m = AUTO_SUFFIX.matchEntire(trimmed)
            val base = if (m != null) m.groupValues[1].trim() else trimmed
            val suffix = if (m != null) m.groupValues[2] else ""
            if (base !in DEFAULT_GROUP_NAMES) return trimmed
            val canonicalBase = "默认分组"
            return canonicalBase + suffix
        }

        private fun sameGroupName(a: String, b: String): Boolean =
            canonicalGroupName(a) == canonicalGroupName(b)

        private const val KEY_ITEMS = "items"
        private const val KEY_SCALE = "global_scale"
        private const val KEY_GLOBAL_OPACITY = "global_opacity"
        private const val KEY_PIXEL_STYLE = "pixel_style"
        private const val KEY_GROUP_NAMES = "group_names"
        private const val KEY_ACTIVE_GROUP = "active_group"
        private const val KEY_GROUP_ENABLED = "group_enabled"
        private const val KEY_VIBRATE = "vibrate"
        private const val KEY_VIBRATE_MS = "vibrate_ms"
        private const val KEY_LAYOUT_LOCKED = "layout_locked"
        private const val KEY_PAUSE_PORTRAIT = "pause_portrait"
        private const val KEY_PAUSE_TYPING = "pause_typing"
        private const val KEY_HIDE_IN_APP = "hide_in_app"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_USE_ROOT = "use_root_mode"
        private const val KEY_USE_SHIZUKU = "use_shizuku_mode"
    }
}
