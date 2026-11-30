package com.keyskin.app.ui

import com.keyskin.app.Toasts
import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyskin.app.R

/**
 * 说明书：把云键能干什么、每个权限为什么需要、两种高权限模式的区别、
 * 常见问题都写清楚。文字全部拼在 MANUAL 里，页面只是按小节渲染。
 */
class ManualActivity : Activity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_manual)
        installBackBar()

        val container = findViewById<LinearLayout>(R.id.manualContainer)
        val density = resources.displayMetrics.density
        val pro = com.keyskin.app.data.KeyStore(this).proUnlocked
        val raw = when (com.keyskin.app.data.LocaleManager.current(this)) {
            com.keyskin.app.data.LocaleManager.EN -> com.keyskin.app.data.ManualTextEn.SECTIONS
            com.keyskin.app.data.LocaleManager.JA -> com.keyskin.app.data.ManualTextJa.SECTIONS
            com.keyskin.app.data.LocaleManager.ZH_TW -> com.keyskin.app.data.ManualTextTw.SECTIONS
            else -> SECTIONS
        }
        val sections = if (pro) raw else raw.filter { it.third != PRO_ONLY }
        val manualText = sections.joinToString("\n\n") { (t, b, _) -> "$t\n$b" }

        findViewById<TextView>(R.id.tvManualSubtitle).text =
            com.keyskin.app.data.I18n.t(if (pro) "高级版说明书" else "权限、模式、按键、备份与常见问题")

        var proAnchor: TextView? = null

        sections.forEach { (title, body, marker) ->
            // 每个小节一张卡片，与设置页同一套排版：15sp 墨色小节标题 + 12.5sp 灰色正文
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_setting_card)
                setPadding((12 * density).toInt(), (12 * density).toInt(),
                    (12 * density).toInt(), (12 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (12 * density).toInt() }
            }
            val titleView = TextView(this).apply {
                text = title
                setTextColor(getColor(R.color.text_primary))
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            card.addView(titleView)
            // 高级篇的第一节，跳到说明书时用它的位置当锚点
            if (marker == PRO_ONLY && proAnchor == null) proAnchor = titleView
            card.addView(TextView(this).apply {
                text = body
                setTextColor(getColor(R.color.text_secondary))
                textSize = 12.5f
                setLineSpacing(4f * density, 1f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (4 * density).toInt() }
            })
            container.addView(card)
        }

        // 从“已切换到高级版”的提示窗点「查看说明书」进来的：直接滚到高级篇开头
        if (intent?.getBooleanExtra(EXTRA_JUMP_PRO, false) == true && pro) {
            val scroll = findViewById<android.view.View>(android.R.id.content)?.let { content ->
                (content as? android.view.ViewGroup)?.let { g ->
                    findScrollView(g)
                }
            }
            proAnchor?.let { anchor ->
                scroll?.post {
                    var offset = 0
                    var v: android.view.View? = anchor
                    while (v != null && v !== scroll) {
                        offset += v.top
                        v = v.parent as? android.view.View
                    }
                    scroll.smoothScrollTo(0, offset)
                }
            }
        }

        findViewById<android.widget.Button>(R.id.btnCopyManual).setOnClickListener {
            val clip = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            clip.setPrimaryClip(android.content.ClipData.newPlainText(com.keyskin.app.data.I18n.t("云键说明书"), manualText))
            Toasts.show(this, com.keyskin.app.data.I18n.t("说明书全文已复制"))
        }
    }

    /** 在包裹后的返回条结构里找到真正滚动的那个 ScrollView */
    private fun findScrollView(group: android.view.ViewGroup): android.widget.ScrollView? {
        for (i in 0 until group.childCount) {
            when (val child = group.getChildAt(i)) {
                is android.widget.ScrollView -> return child
                is android.view.ViewGroup -> findScrollView(child)?.let { return it }
            }
        }
        return null
    }

    companion object {
        /** 打开说明书时直接跳到高级篇 */
        const val EXTRA_JUMP_PRO = "jump_pro"

        /** 章节标记：只有解锁高级版才显示这一节 */
        const val PRO_ONLY = 1
        const val BOTH = 0

        val SECTIONS: List<Triple<String, String, Int>> = listOf(
            Triple(
                "一、云键是干什么的",
                "它把一套按键画成半透明图标浮在游戏/应用上面，点图标就等于按下某个键（例如 WASD、Q、E、数字键）。\n" +
                    "适合：手机玩需要键盘操作的模拟器游戏、云游戏、远程串流，以及只想把几个常用键摆到固定位置的场景。\n" +
                    "按键位置、大小、不透明度、图标、按下效果、振动都能自己调，可以拖动排序、隐身、锁定。\n" +
                    "版本：4.4.240（versionCode 761）",
                BOTH,
            ),
            Triple(
                "二、权限说明（每个权限到底为什么需要）",
                "1）悬浮窗权限（显示在其他应用上层）\n" +
                    "   用于把按键浮在别的应用上面。没有它，服务无法启动，主页会提示“未授予”。\n\n" +
                    "2）无障碍权限（AccessibilityService）\n" +
                    "   只用来判断“软键盘现在有没有弹出来”，方法是看当前是否存在输入法类型的窗口。\n" +
                    "   · 它不读取你输入的文字，不记录密码，不抓屏幕内容，不发任何网络请求。\n" +
                    "   · 只有开了「打字时自动暂停服务」才需要它；不开这个功能，可以一直不给这个权限。\n" +
                    "   · 关掉该功能后，无障碍服务实际也就没用了，可以在系统设置里收回。\n" +
                    "   · root 或 Shizuku 在位时，点「无障碍权限」按钮会直接用高权限通道写入系统设置自动开启，不用手动翻设置页；只有通道没通时才会跳到系统无障碍设置。\n\n" +
                    "3）root 或 Shizuku（二选一即可，也可以都开）\n" +
                    "   按键要“真的按下去”，必须由系统权限去注入输入事件，普通应用没有这个能力。\n" +
                    "   · root 模式：用 su 起一个注入进程，最稳。\n" +
                    "   · Shizuku 模式：不用 root，靠 Shizuku 以 shell 身份起同一个注入进程（需要装 Shizuku 并启动、授权云键）。\n" +
                    "   两者同时开时优先 root，root 不可用自动落到 Shizuku。",
                BOTH,
            ),
            Triple(
                "三、第一次使用（三步）",
                "第一步：授悬浮窗权限（设置页「权限」→悬浮窗权限）。\n" +
                    "第二步：选一种高权限通道——手机有 root 就点「root 模式」；没有 root 就安装 Shizuku 并启动它，然后点「Shizuku 模式」，按引导授权。\n" +
                    "   打开云键时会自动检测 root：没有 root 的话，按钮直接显示「root 不可用」；这时点一下会重新检测并申请 su，还是拿不到就继续显示「root 不可用」，此时用 Shizuku 模式即可。\n" +
                    "第三步：主页点「启动服务」，浮层出现，点图标即可输出按键。",
                BOTH,
            ),
            Triple(
                "四、做一个按键",
                "主页「新建按键」→ 进入按键设置页：\n" +
                    "· 名称：可以留空；留空时列表和选择弹窗会直接显示键码摘要（如 1、esc、F5），不会出现一堆「未命名」。\n" +
                    "· 正常态图片 / 按下态图片：透明底 PNG，可分别从相册、文件、素材库选。素材库是内置的 50 张像素风按键图，一行三个、点了即用，选完自动关闭。\n" +
                    "· 尺寸（20~400dp）、不透明度（10%~100%）、闪烁延迟等数值：拖动滑条可调，点上面的数字可以直接用键盘输入。\n" +
                    "· 振动：可选跟随主页 / 按住时振 / 关闭；按住期间的重复振动（振几次、间隔）也能单独设。\n" +
                    "· 锁定位置：打开后正常运行与编辑时都拖不动这个键。\n" +
                    "· 按下后保持按下的样子：打开后点一下按键就一直显示成“按着”的图案，再点一下才恢复，适合做开关类状态提示。\n" +
                    "· 不透明度跟随主页：默认跟首页那个「按键整体不透明度」一起变；关掉后这个键只用它自己那条不透明度滑条，不受整体不透明度影响。\n" +
                    "· 映射操作：一个按键可以挂多条操作（比如 Ctrl 按下 + Q 按下 + Q 抬起）。",
                BOTH,
            ),
            Triple(
                "五、映射操作：单发与长按",
                "一个映射操作 = 一个键码 + 一条按住方式。\n" +
                    "· 不按住（点一下即松开）：按下吐一次键码，最常用的单发。\n" +
                    "· 按住直到松开：真长按，适合跑、跳、搭这类要一直按着的。\n" +
                    "· 按住直到再点一次（开关）：按一下按下，再按一下抬起。\n" +
                    "· 延迟：按下后等多少毫秒再吐键码，配合组合键使用。\n" +
                    "这三种就能覆盖绝大多数用法：单发点按、真长按、开关按一下再按一下。",
                BOTH,
            ),
            Triple(
                "六、功能操作",
                "位置：映射操作页底部「添加功能操作」→ 列表里选一种。进去后：\n" +
                    "· 「选择按键」弹复选框卡片，可多选主页上的按键，确认后回填；\n" +
                    "· 已选的按键会在下方白区逐行列出，每行可单独移除；\n" +
                    "· 底部取消 / 确定，确定后这个功能操作就加到映射操作列表里；已加好的点进去就能改选中的按键。\n\n" +
                    "四种功能：\n" +
                    "· 停用按键：按下就把选中的键停用（取消它们的「启用」）。\n" +
                    "· 启用按键：按下就把选中的键重新启用。\n" +
                    "· 隐身：按下就把选中的键设为隐身（看不见但仍能点、还生效）。\n" +
                    "· 取消隐身：按下就把选中的键恢复显示。\n\n" +
                    "可选项「再次按下时恢复 / 停止启用 / 恢复显示 / 重新隐身」：打开后是开关式，第二次按下把这次动过的按键改回原状态；关闭就是按一下变一次。\n" +
                    "执行时机：按下瞬间就生效，没有延迟；如果其实是想拖动这个按键，拖动开始时会按快照原样撤回，不会留下副作用。\n" +
                    "执行它的那个键自己不会被改（不然第二次就按不到它了）。",
                BOTH,
            ),
            Triple(
                "七、主页按键列表",
                "· 启用：关闭后该键完全不绘制、不接管触摸，等于临时停用但保留配置。\n" +
                    "· 隐身：打开后 100% 透明，看不见但还能点、还有效果；取消隐身会还原它原本的不透明度（按键自己的设置 + 按键整体不透明度）。\n" +
                    "· 锁定：打开后编辑模式下不能拖动/缩放这个键。\n" +
                    "· 排序：长按某一行约 0.45 秒拾起，上下拖动即可换位置，松手保存。\n" +
                    "· 预览：点一下左侧小图，会短暂显示这个键的“按下”效果，不会跳进设置页。\n" +
                    "· 表头（启用 / 隐身 / 锁定）固定不动，列表滚动时一直在。",
                BOTH,
            ),
            Triple(
                "八、暂停与退出",
                "1）竖屏时暂停服务：竖屏时浮层收起，转横屏自动恢复（新装默认关闭）。\n" +
                    "2）打字时自动暂停服务：软键盘弹出就收起浮层，键盘收回自动恢复；需要无障碍权限（新装默认开启）。\n" +
                    "3）主页那一个按钮管三种状态：没启动＝「启动服务」，运行中＝「运行中 · 点击暂停」，暂停中＝「已暂停 · 点击恢复」，点一下就切换，每次都给一句提示。主页不再单独放暂停/恢复按钮。\n" +
                    "4）关闭并退出：主页或通知栏的「关闭并退出」——停悬浮层、收掉注入进程、撤掉通知并退出 App。\n" +
                    "规则是“谁暂停谁恢复”：正被竖屏或打字暂停着的时候，另一个人为操作不会把它硬拉起来。",
                BOTH,
            ),
            Triple(
                "九、配置备份与内置配置",
                "设置页「备份」：\n" +
                    "· 导出配置包：生成一个 zip，里面是分组信息 + 每个按键的图片（不再写全局参数），文件名带时间，可以换机或存档。\n" +
                    "· 导入配置包：先选来源——\n" +
                    "   - 选择文件：从手机里挑一个之前导出的 zip；\n" +
                    "   - 内置配置：弹出卡片列表，一行一个配置（目前内置「内置1」，12 个按键），点了直接导入。\n" +
                    "  选完再选落点（两种都不会删掉你原有的按键）：\n" +
                    "   - 导入到当前分组：包里导出时选中的那一组按键并进当前分组；当前分组顺带改名成那组的名字（那组是默认分组就不改名）；包里的其它分组各自新建。\n" +
                    "   - 新建分组：完全按包里的分组新建，当前分组一点不动；包里的默认分组会建成「默认分组(2)」。\n" +
                    "   - 组名撞车时统一在后面加号：组A → 组A(2) → 组A(3)。只有按键、没有分组的旧包（比如内置配置）选「导入到当前分组」就直接并进当前分组，选「新建分组」则新建一个「导入的分组」。\n" +
                    "   - 导入前会自动备份一份到应用私有目录；导入成功底部会出一条提示，5 秒内点「撤销」可以整份回滚这次导入（新加的按键、图片、分组一起撤掉，分组名和选中的组也回到导入前）。\n" +
                    "包里包含：位置、大小、不透明度、启用、隐身、锁定、像素风、振动设置，以及全部映射操作与功能操作；\n" +
                    "导入时会把功能操作里选中的按键一起改写成新的按键，导入后照样生效。",
                BOTH,
            ),
            Triple(
                "十、外观、默认值与其他",
                "设置页「外观」：\n" +
                    "· 打开「跟随系统深浅色」：完全跟手机系统的深色设置走。\n" +
                    "· 关闭：由「深色模式」自己决定深浅，切换立即生效并记住。\n\n" +
                    "新装默认值：跟随系统、打字暂停、像素风、按下振动都默认开启；竖屏暂停默认关闭；按键整体缩放 100%、按键整体不透明度 50%、振动时长 20ms。\n\n" +
                    "设置页底部：说明书、关于（更新日志也在这里）。",
                BOTH,
            ),
            Triple(
                "十一、常见问题",
                "Q：点了启动服务，浮层不出现？\n" +
                    "A：先看主页顶部「悬浮窗」是不是已授予；再看是不是被竖屏暂停/打字暂停收起了（状态行会写“已暂停”）。\n\n" +
                    "Q：图标能点，但游戏里没反应？\n" +
                    "A：多半是注入通道没就绪。设置页「APP运行日志（排查用）」看最后几行，如果出现 channel 为空或 ERR，说明 root/Shizuku 之一没通；确认 root 模式或 Shizuku 模式是“开”，Shizuku 显示“已连接”。\n\n" +
                    "Q：root 按钮一直显示「root 不可用」？\n" +
                    "A：说明没探测到 su 或授权被拒。点一下按钮可重新检测并申请；没有 root 也不影响使用，改用「Shizuku 模式」即可。\n\n" +
                    "Q：Shizuku 明明在跑，却显示未安装？\n" +
                    "A：已适配 Shizuku 13 的新包名（moe.shizuku.privileged.api）；如果仍异常，先在 Shizuku 里确认云键在授权列表里，再回云键点一次「Shizuku 模式」。\n\n" +
                    "Q：打字暂停没生效？\n" +
                    "A：确认「打字时自动暂停服务」已勾、无障碍状态是“已开启”。部分系统需要在系统设置里手动打开云键的无障碍服务。\n\n" +
                    "Q：怎么彻底关掉？\n" +
                    "A：主页或通知栏的「关闭并退出」——会停掉悬浮服务、收掉注入进程并退出 App。",
                BOTH,
            ),
            Triple(
                "十二、说明",
                "云键是本地工具：不上传任何按键配置、图片或使用记录，所有数据都在本机（SharedPreferences + 应用私有目录）。\n" +
                    "作者：YouWos　｜　由豆包 AI 提供开发支持。",
                BOTH,
            ),
            // ---------------- 以下只有解锁高级版才显示 ----------------
            Triple(
                "高级篇 · 〇、标准版与高级版的区别",
                "两边的按键、映射操作、功能操作、备份、外观这些都是同一套，区别只在下面几处：\n\n" +
                    "· 映射操作的重复方式（固定次数 / 按住期间一直重复）、重复次数、重复间隔：只有高级版显示。\n" +
                    "  标准版里的同一个键只吐一次键码，配置原样保留。\n" +
                    "· 按住方式里的「按住期间连发（备用）」：只有高级版显示。\n" +
                    "· 按键编辑页的「长按自动闪烁」和闪烁延迟滑条：只有高级版显示。\n" +
                    "· 按键编辑页的「状态绑定」：只有高级版显示。\n\n" +
                    "标准版也有、而且一直在的：单发、真长按、开关按住、延迟、每键振动（含重复振动）、\n" +
                    "功能操作（停用 / 启用 / 隐身 / 取消隐身）、隐身与锁定、配置导入导出与内置配置、深色模式。\n" +
                    "退回标准版后，上面四项高级功能只是不显示、不生效，所有配置都还在。",
                PRO_ONLY,
            ),
            Triple(
                "高级篇 · 一、怎么解锁、怎么退回",
                "· 入口：关于页底部的「调试工具」按钮 → 只弹一个输入框 → 填入口令 → 确定。成功后弹窗说明这次新多出来的功能，底部一个「确定」。\n" +
                    "· 口令：9264944243649633744543 —— 公开口令，仓库 README 里也写着，不用申请。\n" +
                    "· 按钮文案一直是「调试工具」，开没开高级版都一样；同一句口令管开也管关：没开就打开，已开就关闭，关掉时提示「已关闭高级版」。\n" +
                    "· 顺带还能输「更新弹窗」四个字，直接看这次的更新说明。\n" +
                    "· 口令只记在本机，换手机、重装、清数据后需要重新输入。\n" +
                    "· 怎么退回标准版：去关于页底部同一个「调试工具」按钮，再输一次同一句口令 → 立刻退出高级版，高级功能全部收起，已有配置一条不删。\n" +
                    "· 解锁后本说明书会自动追加下面几节（两者区别、连发、长按闪烁、状态绑定）；退回标准版后它们会隐藏。\n" +
                    "· 功能操作（停用 / 启用 / 隐身 / 取消隐身）是标准版就能用的，不收在高级版里。",
                PRO_ONLY,
            ),
            Triple(
                "高级篇 · 二、连发与重复",
                "解锁后映射操作页会多出：\n" +
                    "· 重复方式：固定次数 / 按住期间一直重复；\n" +
                    "· 重复次数、重复间隔（毫秒）；\n" +
                    "· 按住方式下拉里的「按住期间连发（备用）」。\n" +
                    "标准版里这些控件是不显示的；同一份配置在标准版只吐一次键码，解锁后自动恢复原来的连点设置，不需要重新调。",
                PRO_ONLY,
            ),
            Triple(
                "高级篇 · 三、长按自动闪烁",
                "按键编辑页「图片」下方可打开「长按自动闪烁」并调闪烁延迟（20~500ms，点数字可直接输入）。\n" +
                    "打开后长按这个键时，图标会在「正常图」和「按下图」之间按这个延迟来回切换，而不是一直停在按下图。\n" +
                    "如果这个键还做了状态绑定，绑定的那个键会跟着同一个节奏一起闪，不会错开。",
                PRO_ONLY,
            ),
            Triple(
                "高级篇 · 四、状态绑定",
                "按键编辑页「按键名称」下方：打开「状态绑定」→ 点「选择按键」→ 选另一个键。\n" +
                    "效果是双向的：按 A，B 也显示按下态；按 B，A 也显示按下态；松手一起恢复。\n" +
                    "只同步画面，不替对方出键码——B 不会因为 A 被按就多吐一次键。\n" +
                    "想取消，在同一个弹窗里选「取消绑定」。",
                PRO_ONLY,
            ),
            Triple(
                "高级篇 · 五、高级版常见问题",
                "Q：没解锁，为什么某个键只吐一次键码？\n" +
                    "A：那个键配了连发/重复。这是标准版的预期行为：配置保留，只是按单发执行；再解锁高级版就能恢复连点。\n\n" +
                    "Q：更新后功能操作要重新保存才生效？\n" +
                    "A：已修。早期版本把「停用按键」的类型存成 0，读取时对不上；现在会自动纠正，更新后原来的功能操作直接可用。\n\n" +
                    "Q：导入配置后绑定/功能操作失效？\n" +
                    "A：已修。导入时会把绑定目标和功能操作目标一起改写成新按键的 uid。",
                PRO_ONLY,
            ),
        )

    }
}


