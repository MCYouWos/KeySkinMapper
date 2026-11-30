package com.keyskin.app.data

import com.keyskin.app.data.I18n
import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 配置包导入导出。
 *
 * 包结构（.zip）：
 *   manifest.json   schema / 包名 / 版本 / 导出时间 / 条目数
 *   config.json     全局设置
 *   items.json      按键列表（图片路径已换成包内相对路径）
 *   images/<uid>/normal.png、pressed.png
 */
object BackupManager {

    const val SCHEMA = 1

    /** 导入落点：并进当前分组，还是照包里的分组新建 */
    enum class ImportPlace { CURRENT_GROUP, NEW_GROUP }

    /** 撤销一次导入需要的快照 */
    data class Undo(
        val addedUids: List<String>,
        val addedImages: List<String>,
        val groupNames: List<String>,
        val activeGroup: Int,
        val groupEnabled: List<Boolean> = emptyList(),
    )

    data class Result(val ok: Boolean, val message: String, val undo: Undo? = null)

    private const val MAX_ENTRIES = 300
    private const val MAX_TOTAL_BYTES = 32L * 1024 * 1024
    private const val MAX_SINGLE_BYTES = 8L * 1024 * 1024

    // ---------------- 导出 ----------------

    fun export(context: Context, uri: Uri, groupIndices: List<Int>? = null): Result {
        val store = KeyStore(context)
        val names = store.groupNames()
        // groupIndices 为 null 表示整份导出；否则只带选中的那几组，
        // 组号在包里重新排成 0..n-1（导入端就是按包里的组号落位的）
        val picked = groupIndices?.filter { it in names.indices } ?: names.indices.toList()
        val remap = picked.associateWith { picked.indexOf(it) }
        val items = store.loadItems().filter { remap.containsKey(it.groupIndex) }
        items.forEach { it.groupIndex = remap.getValue(it.groupIndex) }
        val pkgActiveGroup = remap[store.activeGroup] ?: 0
        return runCatching {
            val out = context.contentResolver.openOutputStream(uri)
                ?: return Result(false, I18n.t("无法写入目标文件"))
            ZipOutputStream(BufferedOutputStream(out)).use { zip ->
                val manifest = JSONObject().apply {
                    put("schema", SCHEMA)
                    put("package", context.packageName)
                    put("versionName", versionName(context))
                    put("versionCode", versionCode(context))
                    put("exportedAt", now())
                    put("itemCount", items.size)
                    put("groupCount", picked.size)
                }
                writeEntry(zip, "manifest.json", manifest.toString().toByteArray())

                // config.json 只带分组信息：组名列表 + 导出时选中的组。
                // 全局参数（缩放 / 不透明度 / 像素风 / 振动 / 布局锁 / 暂停）不再进包。
                val config = JSONObject().apply {
                    put("groups", JSONArray(picked.map { names[it] }))
                    put("activeGroup", pkgActiveGroup)
                    // 每组是否「在使用」也跟着走，导入后浮层显示哪几组保持一致
                    put("groupEnabled", JSONArray(picked.map { store.isGroupEnabled(it) }))
                }
                writeEntry(zip, "config.json", config.toString().toByteArray())

                val itemsJson = store.itemsToJson(items) { item, path ->
                    when {
                        path == null -> ""
                        path == item.normalPath -> "images/${item.uid}/normal.png"
                        path == item.pressedPath -> "images/${item.uid}/pressed.png"
                        else -> ""
                    }
                }
                writeEntry(zip, "items.json", itemsJson.toByteArray())

                var imageCount = 0
                items.forEach { item ->
                    listOfNotNull(
                        item.normalPath?.let { "images/${item.uid}/normal.png" to it },
                        item.pressedPath?.let { "images/${item.uid}/pressed.png" to it },
                    ).forEach { (entryName, filePath) ->
                        val file = File(filePath)
                        if (file.isFile && file.length() in 1..MAX_SINGLE_BYTES) {
                            writeEntry(zip, entryName, file.readBytes())
                            imageCount++
                        }
                    }
                }
                Result(true, I18n.t("已导出 {0} 个按键、{1} 张图片", items.size, imageCount))
            }
        }.getOrElse { Result(false, I18n.t("导出失败：{0}", it.message)) }
    }

    // ---------------- 导入 ----------------

    /**
     * 导入配置包。一律追加，不删任何现有按键。
     * @param place 并进当前分组（CURRENT_GROUP），还是照包里的分组新建（NEW_GROUP）
     * @param targetGroup 当前选中的分组，只在 CURRENT_GROUP 下有意义
     */
    fun import(context: Context, uri: Uri, place: ImportPlace, targetGroup: Int = -1): Result {
        val tempDir = File(context.cacheDir, "import_tmp").apply {
            deleteRecursively()
            mkdirs()
        }
        val extracted = try {
            extractZip(context, uri, tempDir)
        } catch (e: Throwable) {
            tempDir.deleteRecursively()
            return Result(false, I18n.t("读取压缩包失败：{0}", e.message))
        }

        val itemsFile = File(extracted, "items.json")
        if (!itemsFile.isFile) {
            tempDir.deleteRecursively()
            return Result(false, I18n.t("包里没有 items.json，不是云键的配置包"))
        }

        val store = KeyStore(context)
        // 包里的分组信息：config.json 的 groups / activeGroup，items.json 每条的 group 号
        // （必须在下面换新 uid 之前读出来，换完就对不上号了）
        val pkgConfig = runCatching {
            val f = File(extracted, "config.json")
            if (f.isFile) JSONObject(f.readText()) else null
        }.getOrNull()
        val pkgGroupNames = runCatching {
            val arr = pkgConfig?.optJSONArray("groups") ?: return@runCatching emptyList<String>()
            (0 until arr.length()).map { arr.optString(it, "").trim() }
        }.getOrDefault(emptyList())
        // 旧包里没有 groupEnabled：整份都按「在用」处理
        val pkgGroupEnabled = runCatching {
            val arr = pkgConfig?.optJSONArray("groupEnabled") ?: return@runCatching emptyList<Boolean>()
            (0 until arr.length()).map { arr.optBoolean(it, true) }
        }.getOrDefault(emptyList())
        val rawGroups = runCatching {
            val arr = JSONArray(itemsFile.readText())
            val map = mutableMapOf<String, Int>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                map[o.optString("uid")] = o.optInt("group", 0)
            }
            map
        }.getOrDefault(emptyMap())

        val imported = try {
            parseImportedItems(store, itemsFile.readText())
        } catch (e: Throwable) {
            tempDir.deleteRecursively()
            return Result(false, I18n.t("配置解析失败：{0}", e.message))
        }
        if (imported.isEmpty()) {
            tempDir.deleteRecursively()
            return Result(false, I18n.t("包里没有可导入的按键"))
        }

        // 导入前先留一份备份，出问题能找回
        runCatching { backupCurrent(context, store) }
        val oldNames = store.groupNames().toList()
        val oldActive = store.activeGroup
        val oldEnabled = store.enabledGroups().toList()

        val imageDir = File(context.filesDir, "images").apply { if (!exists()) mkdirs() }
        val newItems = mutableListOf<KeyItem>()
        // 导入时每个按键会换新 uid，所以“状态绑定”和“功能操作选中的按键”里存的旧 uid 必须一起改写，
        // 否则导入完绑定关系和功能操作的目标全都会指向不存在的按键。
        val uidMap = mutableMapOf<String, String>()
        val pkgGroupOf = mutableListOf<Int>()
        for (raw in imported) {
            val oldUid = raw.uid
            pkgGroupOf.add(rawGroups[oldUid] ?: raw.groupIndex)
            val newUid = UUID.randomUUID().toString()
            val normalFile = copyImage(File(extracted, "images/$oldUid/normal.png"), imageDir, "${newUid}_normal.png")
            val pressedFile = copyImage(File(extracted, "images/$oldUid/pressed.png"), imageDir, "${newUid}_pressed.png")
            if (oldUid.isNotBlank()) uidMap[oldUid] = newUid
            raw.uid = newUid
            raw.normalPath = normalFile?.absolutePath
            raw.pressedPath = pressedFile?.absolutePath
            newItems.add(raw)
        }
        newItems.forEach { item ->
            if (item.bindUids.isNotEmpty()) {
                // 每个绑定目标都换成新 uid；包外的（找不到的）直接剔除，全空就关掉开关
                item.bindUids = item.bindUids.mapNotNull { uidMap[it] }.toMutableList()
                if (item.bindUids.isEmpty()) item.bindEnabled = false
            }
            item.actions.forEach { action ->
                if (action.funcTargets.isNotEmpty()) {
                    val mapped = action.funcTargets.mapNotNull { uidMap[it] }
                    action.funcTargets = mapped.toMutableList()
                }
            }
        }

        // ---------- 分组落点 ----------
        val working = store.groupNames().toMutableList()
        val target = targetGroup.coerceIn(0, (working.size - 1).coerceAtLeast(0))
        // 包里组名为空的自动补名：第 0 组叫默认分组，其余叫分组2、分组3…
        val pkgGroups = pkgGroupNames.mapIndexed { i, raw ->
            raw.ifBlank { if (i == 0) I18n.t("默认分组") else I18n.t("分组{0}", i + 1) }
        }
        val hasPkgGroups = pkgGroups.isNotEmpty()
        val pkgActive = (pkgConfig?.optInt("activeGroup", 0) ?: 0)
            .coerceIn(0, (pkgGroups.size - 1).coerceAtLeast(0))
        val mapping = IntArray(pkgGroups.size) { -1 }
        var fallback = target
        var activeAfter = target

        if (!hasPkgGroups) {
            // 旧包 / 内置配置：没有分组清单
            if (place == ImportPlace.NEW_GROUP) {
                working.add(KeyStore.uniqueGroupName(I18n.t("导入的分组"), working))
                fallback = working.size - 1
            }
            activeAfter = fallback
        } else if (place == ImportPlace.NEW_GROUP) {
            // 照包里的分组新建，当前分组一点不碰
            pkgGroups.forEachIndexed { i, name ->
                working.add(KeyStore.uniqueGroupName(name, working))
                mapping[i] = working.size - 1
            }
            activeAfter = mapping[pkgActive].coerceAtLeast(0)
        } else {
            // 并进当前分组：包里导出时选中的那组认领当前分组，名字跟着改（默认分组不改名）
            pkgGroups.forEachIndexed { i, name ->
                if (i == pkgActive) {
                    mapping[i] = target
                    if (!KeyStore.isDefaultGroupName(name)) {
                        working[target] = KeyStore.uniqueGroupName(name, working, skipIndex = target)
                    }
                } else {
                    working.add(KeyStore.uniqueGroupName(name, working))
                    mapping[i] = working.size - 1
                }
            }
            activeAfter = target
        }

        newItems.forEachIndexed { i, item ->
            val pkgGroup = pkgGroupOf.getOrNull(i) ?: -1
            item.groupIndex = if (pkgGroup in mapping.indices && mapping[pkgGroup] >= 0) {
                mapping[pkgGroup]
            } else if (hasPkgGroups && place == ImportPlace.NEW_GROUP) {
                mapping.firstOrNull { it >= 0 } ?: 0
            } else {
                fallback
            }
        }

        store.saveGroupNames(working)
        // 在用表：原组保留原状态，新加的组默认在用；包里带 groupEnabled 就按组号落位
        val flags = store.enabledGroups().toMutableList()
        while (flags.size < working.size) flags.add(true)
        if (pkgGroupEnabled.isNotEmpty()) {
            pkgGroupEnabled.forEachIndexed { i, inUse ->
                val dest = mapping.getOrNull(i) ?: -1
                if (dest in flags.indices) flags[dest] = inUse
            }
        }
        store.saveEnabledGroups(flags.toBooleanArray())
        // 只加不删：原有按键原样留着
        store.saveItems((store.loadItems() + newItems).toMutableList())
        store.activeGroup = activeAfter
        tempDir.deleteRecursively()

        return Result(
            true,
            I18n.t("导入完成：{0} 个按键", newItems.size),
            Undo(
                addedUids = newItems.map { it.uid },
                addedImages = newItems.flatMap { listOfNotNull(it.normalPath, it.pressedPath) },
                groupNames = oldNames,
                activeGroup = oldActive,
                groupEnabled = oldEnabled,
            ),
        )
    }

    /** 导入内置配置：asset 里的包先落到缓存再走同一套导入逻辑 */
    fun importFromAsset(context: Context, assetPath: String, place: ImportPlace, targetGroup: Int = -1): Result {
        val temp = File(context.cacheDir, "preset_import.zip")
        return try {
            context.assets.open(assetPath).use { input ->
                temp.outputStream().use { out -> input.copyTo(out) }
            }
            import(context, Uri.fromFile(temp), place, targetGroup)
        } catch (e: Throwable) {
            Result(false, I18n.t("内置配置读取失败：{0}", e.message))
        } finally {
            runCatching { temp.delete() }
        }
    }

    data class Preset(val name: String, val assetPath: String)

    /** 读 assets/presets/index.json，列表里一行一个内置配置 */
    fun loadPresets(context: Context): List<Preset> = runCatching {
        val text = context.assets.open("presets/index.json").bufferedReader().use { it.readText() }
        val arr = JSONArray(text)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").ifBlank { return@mapNotNull null }
            val asset = o.optString("asset").ifBlank { return@mapNotNull null }
            // 名字按当前语言翻译；index.json 里存中文原串，翻不到就原样显示
            Preset(I18n.t(name), asset)
        }
    }.getOrDefault(emptyList())

    // ---------------- 内部 ----------------

    private fun parseImportedItems(store: KeyStore, raw: String): MutableList<KeyItem> {
        val items = store.itemsFromJson(raw)
        // 路径一律不信包里的，后面按 images/<uid>/ 重新绑定
        items.forEach {
            it.normalPath = null
            it.pressedPath = null
        }
        return items
    }

    private fun copyImage(src: File, dir: File, name: String): File? {
        if (!src.isFile || src.length() <= 0) return null
        val target = File(dir, name)
        return try {
            src.inputStream().use { input -> target.outputStream().use { input.copyTo(it) } }
            target
        } catch (e: Throwable) {
            null
        }
    }

    /** 覆盖前的当前状态快照，放在私有目录里，不进用户可见空间 */
    private fun backupCurrent(context: Context, store: KeyStore) {
        val file = File(context.filesDir, "before_import_backup.zip")
        ZipOutputStream(BufferedOutputStream(FileOutputStream(file))).use { zip ->
            val items = store.loadItems()
            writeEntry(
                zip,
                "items.json",
                store.itemsToJson(items) { item, path ->
                    when {
                        path == null -> ""
                        path == item.normalPath -> "images/${item.uid}/normal.png"
                        path == item.pressedPath -> "images/${item.uid}/pressed.png"
                        else -> ""
                    }
                }.toByteArray(),
            )
            items.forEach { item ->
                listOfNotNull(
                    item.normalPath?.let { "images/${item.uid}/normal.png" to it },
                    item.pressedPath?.let { "images/${item.uid}/pressed.png" to it },
                ).forEach { (entryName, filePath) ->
                    val f = File(filePath)
                    if (f.isFile) writeEntry(zip, entryName, f.readBytes())
                }
            }
        }
    }

    private fun extractZip(context: Context, uri: Uri, targetDir: File): File {
        val input = context.contentResolver.openInputStream(uri)
            ?: error(I18n.t("无法读取文件"))
        var entries = 0
        var total = 0L
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\', '/')
                // 防 Zip Slip / 绝对路径
                if (name.startsWith("/") || name.contains("..") || name.contains(":")) {
                    zip.closeEntry()
                    continue
                }
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                if (name !in ALLOWED_NAMES && !name.startsWith("images/")) {
                    zip.closeEntry()
                    continue
                }
                if (++entries > MAX_ENTRIES) error(I18n.t("压缩包条目过多"))
                val target = File(targetDir, name)
                if (!target.canonicalPath.startsWith(targetDir.canonicalPath + File.separator)) {
                    zip.closeEntry()
                    continue
                }
                target.parentFile?.mkdirs()
                var size = 0L
                target.outputStream().use { out ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read <= 0) break
                        size += read
                        total += read
                        if (size > MAX_SINGLE_BYTES || total > MAX_TOTAL_BYTES) {
                            error(I18n.t("压缩包内容过大"))
                        }
                        out.write(buffer, 0, read)
                    }
                }
                zip.closeEntry()
            }
        }
        return targetDir
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun versionName(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    }.getOrDefault("")

    @Suppress("DEPRECATION")
    private fun versionCode(context: Context): Int = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode
    }.getOrDefault(0)

    private fun now(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())

    fun suggestedFileName(): String =
        "keyskin-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA).format(Date()) + ".zip"

    private val ALLOWED_NAMES = setOf("manifest.json", "config.json", "items.json")
}
