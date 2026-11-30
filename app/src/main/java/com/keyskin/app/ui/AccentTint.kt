package com.keyskin.app.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.keyskin.app.R
import com.keyskin.app.data.Palette

/**
 * 配色切换的最后一公里。
 *
 * 布局 XML 里的颜色是编译期定死的（@color/primary 那一套天空蓝），换配色没法让资源重新解析，
 * 只能在页面建好之后把这些颜色就地重刷一遍。
 *
 * 关键在「旧色从哪来」——之前吃过亏：旧色如果是按比例现算出来的派生值，
 * 和 XML 里真实存着的十六进制会差几阶，拿它去 HashMap 里精确查，一条都命中不了，
 * 最后只有走「无条件重建」分支的实心按钮变颜色，纸色/卡片/胶囊全不动。
 *
 * 现在分两个来源：
 * 1) 页面刚 inflate（画面上还是资源常量）：旧色直接问资源要，
 *    ctx.getColor(R.color.paper) 读出来就是当前深/浅模式下 XML 真正用的值，一位不差；
 * 2) 已经刷过一轮之后再换色：旧色是「上一轮真正刷上去的那套值」。
 *    只有整轮都成功才记快照，中途失败就不记，下次仍按资源值兜底重来，
 *    不会出现「明明没刷上却当成刷过了」的永久残留。
 *
 * 换色那一轮还会清掉复选框的已刷标记、并让所有自绘控件重画，避免缓存把旧色钉死。
 */
object AccentTint {

    /** 一套配色在当前深浅模式下的全部色值：主色一支 + 纸色一支 */
    private data class TintSet(
        val primary: Int,
        val border: Int,
        val primaryDark: Int,
        val soft: Int,
        val container: Int,
        val secondary: Int,
        val chip: Int,
        val tabPill: Int,
        val trackOff: Int,
        val sliderTrack: Int,
        val paper: Int,
        val paperAlt: Int,
        val card: Int,
        val ink: Int,
        val ink2: Int,
        val hint: Int,
        val hairline: Int,
    )

    /** 当前配色应该长什么样 */
    private fun currentSet(ctx: Context): TintSet = TintSet(
        primary = Palette.primary(ctx),
        border = Palette.primaryBorder(ctx),
        primaryDark = Palette.primaryDark(ctx),
        soft = Palette.softSurface(ctx),
        container = Palette.container(ctx),
        secondary = Palette.secondaryContainer(ctx),
        chip = Palette.chipBg(ctx),
        tabPill = Palette.tabPill(ctx),
        trackOff = Palette.trackOff(ctx),
        sliderTrack = Palette.sliderTrack(ctx),
        paper = Palette.paperBg(ctx),
        paperAlt = Palette.paperAlt(ctx),
        card = Palette.cardBg(ctx),
        ink = Palette.ink(ctx),
        ink2 = Palette.inkSecondary(ctx),
        hint = Palette.inkHint(ctx),
        hairline = Palette.hairline(ctx),
    )

    /** XML 里写死的那套值：直接问资源要，随深/浅模式自动换，绝不现算 */
    private fun xmlSet(ctx: Context): TintSet = TintSet(
        primary = ctx.getColor(R.color.primary),
        border = ctx.getColor(R.color.primary_border),
        primaryDark = ctx.getColor(R.color.primary_dark),
        soft = ctx.getColor(R.color.primary_soft),
        container = ctx.getColor(R.color.primary_container),
        secondary = ctx.getColor(R.color.secondary_container),
        chip = ctx.getColor(R.color.chip_bg),
        tabPill = ctx.getColor(R.color.tab_pill),
        trackOff = ctx.getColor(R.color.switch_track_off),
        sliderTrack = ctx.getColor(R.color.slider_track),
        paper = ctx.getColor(R.color.paper),
        paperAlt = ctx.getColor(R.color.paper_alt),
        card = ctx.getColor(R.color.surface_container_lowest),
        ink = ctx.getColor(R.color.ink),
        ink2 = ctx.getColor(R.color.text_secondary),
        hint = ctx.getColor(R.color.text_hint),
        hairline = ctx.getColor(R.color.hairline),
    )

    /** 每个窗口最后「刷成功」的那套值：下一轮换色它才是真正的旧色 */
    private val lastSets = java.util.WeakHashMap<View, TintSet>()

    /** 记住每个窗口最后刷上的底色，避免每次重刷都新建一个 drawable */
    private val lastWindowColor = java.util.WeakHashMap<android.view.Window, Int>()

    /**
     * 打了这个 tag 的 View 不参与刷色。
     * 典型用途：配色方案弹窗里那 8 个色卡圆点 —— 它们的颜色本身就是「各套配色自己的主色」，
     * 刷色会把「天空蓝」那个圆点也刷成当前主题色，看起来像选错了。
     */
    const val TAG_NO_TINT = "keyskin_no_tint"

    /**
     * 打了 R.id.tag_no_stroke 的透明胶囊不补描边。
     * 典型用途：关于页作者卡片里的 Bilibili 链接 —— 它就是一颗只有水波纹、没有边框的胶囊。
     */
    // tag 用资源 id，避免和业务代码的单参数 setTag 撞车

    /** 已经换成主题色框的复选框 / 单选框 */
    private val tintedChecks = java.util.WeakHashMap<View, Boolean>()

    /** 每个窗口上次写诊断的时间：限频，别把日志刷爆 */
    private val lastDiag = java.util.WeakHashMap<View, Long>()

    private fun hex(c: Int) = String.format("#%08X", c)

    /** 刷 Activity 自己那一页 */
    fun apply(activity: Activity, root: View) {
        paintPageBase(activity)
        applyInternal(activity, activity, root)
    }

    /**
     * 页面底单独按语义刷：content 下直接挂着的那层（铺满全屏）就是「纸」。
     *
     * 不能只靠色值映射 —— 反复切主题 / 反复切深浅色之后，界面上的实际色和映射表
     * 记的旧值会对不上，根布局就被跳过，表现成「卡片变了、整页底还是上一套的淡绿」，
     * 必须重启才恢复。纸色这件事只有一种正确答案，就是当前这套算出来的 paperBg，
     * 所以这里直接给它。
     */
    private fun paintPageBase(activity: Activity) {
        runCatching {
            val ctx: android.content.Context = activity
            val content = activity.findViewById<android.view.ViewGroup>(android.R.id.content) ?: return
            val paper = Palette.paperBg(ctx)
            for (i in 0 until content.childCount) {
                val v = content.getChildAt(i) ?: continue
                when (val bg = v.background) {
                    is GradientDrawable -> {
                        // 下拉面板 / 卡片那种带圆角的不动，只认铺满的页面底
                        val r = runCatching { bg.cornerRadius }.getOrDefault(0f)
                        if (r <= 1f || isGroupCard(v.context, bg)) {
                            if (r <= 1f) bg.setColor(paper)
                        }
                    }
                    is ColorDrawable -> bg.color = paper
                    else -> Unit
                }
            }
        }
    }

    /**
     * 刷「不属于 Activity 视图树」的窗口：AlertDialog、PopupWindow、下拉菜单。
     * 这些窗口的 decorView 是独立的，遍历 Activity 时根本走不到，
     * 所以弹窗里的单选圈、卡片底、输入框换配色后一直是原色。
     */
    fun applyToWindow(context: Context, root: View) = applyInternal(null, context, root)

    /** 每个窗口上次刷色时的模式代际 */
    private val lastGen = java.util.WeakHashMap<View, Int>()

    private fun applyInternal(activity: Activity?, ctx: Context, root: View) {
        val now = currentSet(ctx)
        val xml = xmlSet(ctx)
        val prev = lastSets[root] ?: xml
        // 切深浅色的那一拍，界面上的字和底常常还是「另一套模式」的资源值（重建前后那段），
        // 只认当前模式的资源色就会漏掉它们，文字停在旧色 —— 深底上的深墨几乎看不见。
        // 把反方向那套资源值也认进来，两套资源色都能被刷成当前配色。
        val other = runCatching {
            val cfg = android.content.res.Configuration(ctx.resources.configuration)
            val nightMask = android.content.res.Configuration.UI_MODE_NIGHT_MASK
            val night = if ((cfg.uiMode and nightMask) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            ) {
                android.content.res.Configuration.UI_MODE_NIGHT_NO
            } else {
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            }
            cfg.uiMode = (cfg.uiMode and nightMask.inv()) or night
            xmlSet(ctx.createConfigurationContext(cfg))
        }.getOrNull()
        val changed = prev != now

        // 刚切完深浅色的这一拍：这棵树还是上一套模式建出来的，用新模式的派生色去刷它
        // 只会把字刷成暗底暗字、亮底亮字。先只处理窗口底，控件等页面重建后再说。
        // 判据只看「这棵树资源里的深浅」和「新配色纸色的深浅」对不对得上：
        // 对得上就该刷（换主题色永远属于这种）；对不上说明树还是另一套模式建的，
        // 这一拍用新模式的派生色去刷它只会刷出暗底暗字，先放过，等页面重建。
        val rootNight = (root.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val paperDark = (android.graphics.Color.red(now.paper) +
            android.graphics.Color.green(now.paper) +
            android.graphics.Color.blue(now.paper)) / 3 < 128
        val staleTree = rootNight != paperDark

        runCatching {
            val ms = android.os.SystemClock.uptimeMillis()
            if ((lastDiag[root] ?: 0L) < ms - 500) {
                lastDiag[root] = ms
                val actName = activity?.javaClass?.simpleName ?: "window"
                val ctxNight = (ctx.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                val wantDark = com.keyskin.app.data.ThemeMode.isDark(ctx)
                com.keyskin.app.data.AppLog.i(
                    "Tint",
                    "diag $actName ctxNight=$ctxNight wantDark=$wantDark " +
                        "rootNight=$rootNight paper=${hex(now.paper)} ink=${hex(now.ink)} " +
                        "xmlInk=${hex(xml.ink)} stale=$staleTree",
                )
            }
        }

        if (staleTree) {
            // 连窗口底都不铺：树还是上一套模式，铺了新纸色反而会露出不协调的底
            com.keyskin.app.data.AppLog.i("Tint", "跳过反模式的旧视图树")
            return
        }

        // 窗口底（edge-to-edge 之后，系统栏后面那块也是它）
        runCatching {
            val w = activity?.window
            if (w != null && lastWindowColor[w] != now.paper) {
                lastWindowColor[w] = now.paper
                w.setBackgroundDrawable(ColorDrawable(now.paper))
            }
        }

        val map = HashMap<Int, Int>()

        // 同一个旧色可能对应多个槽位（primary_soft 和 chip_bg 就是同值），先到先得
        fun put(old: Int, new: Int) {
            if (old == 0 || old == new || map.containsKey(old)) return
            map[old] = new
        }

        fun link(from: TintSet, to: TintSet) {
            put(from.primary, to.primary)
            put(from.border, to.border)
            put(from.primaryDark, to.primaryDark)
            put(from.soft, to.soft)
            put(from.container, to.container)
            put(from.secondary, to.secondary)
            put(from.chip, to.chip)
            put(from.tabPill, to.tabPill)
            put(from.trackOff, to.trackOff)
            put(from.sliderTrack, to.sliderTrack)
            put(from.paper, to.paper)
            put(from.paperAlt, to.paperAlt)
            put(from.card, to.card)
            put(from.hairline, to.hairline)
        }

        link(prev, now)
        // 画面上可能还留着没刷干净的原始蓝（后台页刚重建、或上一轮漏了）：
        // 资源值 → 当前配色 这条兜底关系一直挂着，代价只是几个哈希项
        if (prev != xml) link(xml, now)
        if (other != null) link(other, now)

        // 资源别名：同一个槽位在 colors.xml 里有好几个名字
        put(ctx.getColor(R.color.surface), now.paperAlt)
        put(ctx.getColor(R.color.window_bg), now.paper)
        put(ctx.getColor(R.color.status_bar), now.paper)
        put(ctx.getColor(R.color.surface_container_low), now.paperAlt)
        put(ctx.getColor(R.color.surface_container_lowest), now.card)
        put(ctx.getColor(R.color.surface_container_high), now.secondary)
        put(ctx.getColor(R.color.surface_container_highest), now.container)
        put(ctx.getColor(R.color.card_bg), now.card)

        // 文字 / 图标只跟强调色这一支走，别把纸色套到字上
        val fg = HashMap<Int, Int>()
        fun putFg(old: Int, new: Int) {
            if (old == 0 || old == new || fg.containsKey(old)) return
            fg[old] = new
        }
        listOfNotNull(prev, xml, other).forEach {
            putFg(it.primary, now.primary)
            putFg(it.border, now.border)
            putFg(it.primaryDark, now.primaryDark)
            putFg(it.soft, now.soft)
            putFg(it.chip, now.chip)
            putFg(it.ink, now.ink)
            putFg(it.ink2, now.ink2)
            putFg(it.hint, now.hint)
        }

        // 填充是主色的实心胶囊要整块重建：描边才会跟着一起换
        val pillOld = map.filterValues { it == now.primary }.keys
        val needPill = pillOld.isNotEmpty()

        if (changed) tintedChecks.clear()

        var failed = false
        val misses = LinkedHashSet<String>()
        walk(root) { v ->
            // 色卡这类「本色样本」不刷：它们的颜色就是要展示各套配色自己的主色
            if (v.tag == TAG_NO_TINT) return@walk
            // 按 id 打的「免刷」标记：状态胶囊上的字色是写死的（橙底深字 / 绿红底白字），
            // 只让这几颗字跳过，不碰其它任何文字
            if (v.getTag(com.keyskin.app.R.id.tag_no_tint) != null) return@walk
            try {
                // 底栏：不参与查表 / 归位，直接给它的专用底色（深色下比页面底更深一档）。
                // 否则它会被当成「纸二档」归位，深色下反而比页面亮一截。
                if (v.id == com.keyskin.app.R.id.navBar) {
                    runCatching { v.setBackgroundColor(com.keyskin.app.data.Palette.barBg(ctx)) }
                    if (changed) v.invalidate()
                    return@walk
                }
                val newBg = retint(ctx, v.background, map, pillOld, needPill, now)
                if (newBg != null) v.background = newBg

                // 前景（可点击卡片的水波纹层）也是一层 drawable，不能漏
                val newFg = retint(ctx, v.foreground, map, pillOld, needPill, now)
                if (newFg != null) v.foreground = newFg

                // 诊断：浅色背景却没被映射的，连 view id 一起记下来
                val g = v.background as? GradientDrawable
                val c = g?.color?.defaultColor
                // 已经是当前配色的目标值就别报了：上一版把「已刷对」也当成 miss，看着像没刷上
                val isTarget = c != null && (
                    c == now.paper || c == now.paperAlt || c == now.card ||
                        c == now.primary || c == now.border || c == now.soft ||
                        c == now.container || c == now.secondary || c == now.chip ||
                        c == now.tabPill
                    )
                if (c != null && !map.containsKey(c) && !isTarget) {
                    val r = android.graphics.Color.red(c)
                    val gg = android.graphics.Color.green(c)
                    val b = android.graphics.Color.blue(c)
                    val bright = r > 190 && gg > 190 && b > 190
                    if (bright && misses.size < 8) {
                        val id = if (v.id != View.NO_ID) {
                            runCatching { v.resources.getResourceEntryName(v.id) }.getOrDefault("?")
                        } else "no-id"
                        misses.add("$id:${hex(c)}")
                    }
                }

                // 复选框 / 单选框：保留系统原来的形状，只把着色换成当前配色。
                // 这两类控件的颜色来自主题的 colorAccent（一个写死的资源色），
                // 不 tint 的话在弹窗里永远是原来的蓝。
                // 复选框（方形）/ 单选框（圆形）：用自绘的主题色框，勾和白点都在
                if ((v is android.widget.CheckBox || v is android.widget.RadioButton) &&
                    !tintedChecks.containsKey(v)
                ) {
                    tintedChecks[v] = true
                    val drawable = if (v is android.widget.RadioButton) {
                        AccentDrawables.radioButton(ctx)
                    } else {
                        AccentDrawables.checkBox(ctx)
                    }
                    (v as android.widget.CompoundButton).setButtonDrawable(drawable)
                }

                // 描边按钮 / 描边胶囊 / 未激活输入框（透明底 + 一圈线）：
                // 底色是透明的，描边色写死在 bg_btn_outline / bg_pill_outline / bg_input 里，
                // 换配色时那圈线还是原来的资源色（深色下就是纯白、浅色下就是纯黑）。
                // GradientDrawable 没有 stroke getter，判据只能从形状来：
                // 透明底 + 任意圆角 = 描边控件，线色一律取这颗控件自己的字色。
                // 以前只认「圆角 >= 20dp 的胶囊」，输入框（2dp）和弹窗里那批按钮全漏在外面。
                runCatching {
                    if (v.getTag(R.id.tag_no_stroke) != null) throw IllegalStateException("skip")
                    // 按钮不一定就是 TextView：工程里「关于」「重新查看新手导览」「导入配置包」
                    // 「编辑」「Shizuku 模式：关」这些全是 LinearLayout 套图标 + 文字，
                    // 字色要从子 View 里取，不能按控件类型过滤
                    val txt = textColorOf(v)
                    if (android.graphics.Color.alpha(txt) < 0x10) throw IllegalStateException("skip")
                    // 描边块跑在字色刷新之前：子/自身文字可能还是上一套资源色，
                    // 这里先按映射表 + 就近归位把字色折算成当前这套，线色才不会用旧值。
                    // 灰白 / 灰黑这种查不到映射的，直接落到当前主题墨（Palette.ink）；
                    // 彩色（危险红、主色）原样保留。
                    val ink = map[txt] ?: snapInk(txt, now) ?: run {
                        val r = android.graphics.Color.red(txt)
                        val g = android.graphics.Color.green(txt)
                        val b = android.graphics.Color.blue(txt)
                        if (maxOf(r, g, b) - minOf(r, g, b) <= 24) Palette.ink(ctx) else txt
                    }
                    val den = v.resources.displayMetrics.density
                    val strokeW = (1.2f * den).toInt().coerceAtLeast(1)
                    var touched = false
                    val shapes = ArrayList<android.graphics.drawable.GradientDrawable>()
                    collectOutlineShapes(v.background, shapes)
                    for (gd in shapes) {
                        // getColor() 返回的是 ColorStateList（API 24+），取默认色再看透明度
                        val solid = gd.color?.defaultColor
                        val clear = solid == null || android.graphics.Color.alpha(solid) == 0
                        val corner = runCatching { gd.cornerRadius }.getOrDefault(0f)
                        if (clear && corner > 0f) {
                            // mutate 一下：资源 drawable 的 state 是多个按钮共享的，
                            // 直接 setStroke 会把别人的线一起改掉
                            runCatching { gd.mutate() }
                            gd.setStroke(strokeW, ink)
                            touched = true
                        }
                    }
                    // 系统 Button 样式自带 backgroundTint，会把整圈线连同底色一起染白，
                    // 必须摘掉，否则怎么设 stroke 看到的都是纯白
                    if (touched) v.backgroundTintList = null
                }

                if (v is TextView) {
                    val c = v.currentTextColor
                    val hit = fg[c]
                    if (hit != null) {
                        v.setTextColor(hit)
                    } else if (android.graphics.Color.alpha(c) > 200) {
                        // 兜底：这一色既不在映射表里，又与当前纸色的明暗方向相反
                        // （深纸上给深墨、浅纸上给亮字），那就是反模式的旧字，直接拉回主墨色。
                        // 只碰低饱和的墨色/近白，白色（按钮上的白字）和彩色（主色、危险红）都不动。
                        val cr = android.graphics.Color.red(c)
                        val cg = android.graphics.Color.green(c)
                        val cb = android.graphics.Color.blue(c)
                        val dull = maxOf(cr, cg, cb) - minOf(cr, cg, cb) <= 24
                        val pureWhite = cr > 245 && cg > 245 && cb > 245
                        val lumC = 0.299 * cr + 0.587 * cg + 0.114 * cb
                        val lumP = 0.299 * android.graphics.Color.red(now.paper) +
                            0.587 * android.graphics.Color.green(now.paper) +
                            0.114 * android.graphics.Color.blue(now.paper)
                        val wrong = if (lumP < 128f) lumC < lumP - 100f else lumC > lumP + 100f
                        if (dull && !pureWhite && wrong) {
                            v.setTextColor(now.ink)
                        } else if (dull && !pureWhite) {
                            // 明暗方向没问题，但这一色不在表里 —— 多半是上一轮主题算出来的墨
                            // （比如「未启用」那种淡灰字），按亮度就近拉回当前这一档
                            snapInk(c, now)?.let { v.setTextColor(it) }
                        }
                    }
                }
                if (v is TextView && v.hint != null) {
                    // 输入框空着时显示的提示文字走的是 hintTextColors，不在 currentTextColor 里。
                    // 以前只刷了正文色，占位文字就一直停在资源里那支写死的蓝灰（@color/text_hint）。
                    val hc = runCatching { v.hintTextColors?.defaultColor }.getOrNull()
                    if (hc != null) {
                        val mapped = fg[hc]
                        if (mapped != null) {
                            v.setHintTextColor(mapped)
                        } else {
                            snapInk(hc, now)?.let { v.setHintTextColor(it) }
                        }
                    }
                }
                if (v is ImageView) {
                    val t = v.imageTintList
                    if (t != null) {
                        val mapped = fg[t.defaultColor]
                        if (mapped != null) {
                            v.imageTintList = ColorStateList.valueOf(mapped)
                        } else {
                            // 反复切主题 / 切深浅色之后，图标上的旧墨值可能已经不在映射表里，
                            // 图标就会停在上一套。中性墨按亮度直接归到当前三档，彩色的不动。
                            snapInk(t.defaultColor, now)?.let { v.imageTintList = ColorStateList.valueOf(it) }
                        }
                    }
                }

                // 自绘控件（开关、滑条…）的颜色在 onDraw 里现取，换色后必须重画一遍
                if (changed) v.invalidate()
            } catch (t: Throwable) {
                failed = true
                com.keyskin.app.data.AppLog.i("Tint", "刷色失败：$t")
            }
        }

        // 只有整轮都刷成功才记「上一套」；失败就保留旧记录，下次仍从资源值重来
        if (!failed) lastSets[root] = now

        // 配色诊断：浅色背景没刷上的会列在这里（设置 → APP运行日志 可见）
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (nowMs - (lastDiag[root] ?: 0L) > 3000) {
            lastDiag[root] = nowMs
            com.keyskin.app.data.AppLog.i(
                "Tint",
                "apply ${activity?.javaClass?.simpleName ?: "window"} " +
                    "map=${map.size} paperAlt ${hex(xml.paperAlt)}→${hex(now.paperAlt)} " +
                    "paper ${hex(xml.paper)}→${hex(now.paper)} card ${hex(xml.card)}→${hex(now.card)} " +
                    (if (misses.isEmpty()) "misses=无" else "misses=${misses.joinToString(",")}"),
            )
        }
    }

    /**
     * 这颗「按钮」的字色：自己是 TextView 就用自己，
     * 否则往里翻（最多三层）找第一个有字的 TextView —— 图标 + 文字的 LinearLayout 按钮全靠这条。
     */
    private fun textColorOf(v: View, depth: Int = 0): Int {
        if (v is TextView) return v.currentTextColor
        if (depth >= 3 || v !is ViewGroup) return 0
        for (i in 0 until v.childCount) {
            val c = textColorOf(v.getChildAt(i), depth + 1)
            if (android.graphics.Color.alpha(c) >= 0x10) return c
        }
        return 0
    }

    /**
     * 把背景里所有能画的 GradientDrawable 摊平：ripple / layer / inset / 状态列表（取当前态）。
     * 描边按钮的背景写法五花八门，只认 ripple 一层会漏掉一大半。
     */
    private fun collectOutlineShapes(
        d: Drawable?,
        out: MutableList<android.graphics.drawable.GradientDrawable>,
    ) {
        when (d) {
            null -> Unit
            is android.graphics.drawable.GradientDrawable -> out.add(d)
            is android.graphics.drawable.RippleDrawable ->
                for (i in 0 until d.numberOfLayers) collectOutlineShapes(d.getDrawable(i), out)
            is android.graphics.drawable.LayerDrawable ->
                for (i in 0 until d.numberOfLayers) collectOutlineShapes(d.getDrawable(i), out)
            is android.graphics.drawable.DrawableWrapper ->
                collectOutlineShapes(d.drawable, out)
            is android.graphics.drawable.DrawableContainer ->
                collectOutlineShapes(runCatching { d.current }.getOrNull(), out)
            else -> Unit
        }
    }

    /**
     * 返回新的背景（需要整块换掉时）；返回 null 表示已经就地改完色。
     */
    private fun retint(
        ctx: Context,
        d: Drawable?,
        map: Map<Int, Int>,
        pillOld: Set<Int>,
        needPill: Boolean,
        now: TintSet,
    ): Drawable? {
        when (d) {
            is ColorDrawable -> {
                // 纸系底色（底栏、分隔条、卡片）优先按槽位归位：反复切换后查表可能命中错槽，
                // 结果就是「底栏停在上一套的淡粉」。判据只看亮度 + 低饱和，彩色一律不动。
                val snapped = snapPaper(d.color, now)
                if (snapped != null) {
                    d.color = snapped
                } else {
                    map[d.color]?.let { d.color = it }
                }
            }

            is RippleDrawable -> {
                // 实心主按钮：填充就是旧主色 → 整块重建成当前配色的胶囊，描边一起换
                if (needPill) {
                    for (i in 0 until d.numberOfLayers) {
                        val layer = d.getDrawable(i) as? GradientDrawable ?: continue
                        val c = layer.color?.defaultColor ?: continue
                        if (c in pillOld) return AccentDrawables.primaryPill(ctx)
                    }
                }
                for (i in 0 until d.numberOfLayers) {
                    d.getDrawable(i)?.let { retintLayer(ctx, it, map, now) }
                }
            }

            is LayerDrawable -> {
                for (i in 0 until d.numberOfLayers) {
                    d.getDrawable(i)?.let { retintLayer(ctx, it, map, now) }
                }
            }

            is GradientDrawable -> {
                // 分组卡片（18dp 大圆角 + 1dp 细描边，也就是 bg_setting_card 这套）：
                // 不再靠色值匹配，直接按语义刷成当前配色的次级纸色。
                // 为什么：卡片底色来自 XML 的 paper_alt，一旦这一档色值在映射表里
                // 被别的槽位抢占 / 没命中，卡片就会停在原来的淡蓝，
                // 表现为「同一张设置页里有的卡变了、有的没变」。
                if (isGroupCard(ctx, d)) {
                    d.setColor(Palette.paperAlt(ctx))
                } else {
                    tintGradient(d, map)
                }
            }
        }
        return null
    }

    /**
     * 18dp 圆角 = 分组卡片（工程里只有 bg_setting_card 用这个圆角）；
     * 其它圆角（按钮胶囊、输入框 2dp、弹窗 20dp）都不走这条。
     */
    private fun isGroupCard(ctx: Context, d: GradientDrawable): Boolean {
        val den = ctx.resources.displayMetrics.density
        val r = runCatching { d.cornerRadius }.getOrDefault(0f)
        return r > 0f && kotlin.math.abs(r - 18f * den) < 2f * den
    }

    private fun retintLayer(ctx: Context, layer: Drawable, map: Map<Int, Int>, now: TintSet) {
        when (layer) {
            is GradientDrawable -> tintGradient(layer, map)
            is ColorDrawable -> map[layer.color]?.let { layer.color = it }
            is RippleDrawable -> {
                for (i in 0 until layer.numberOfLayers) {
                    layer.getDrawable(i)?.let { retintLayer(ctx, it, map, now) }
                }
            }
            is LayerDrawable -> {
                for (i in 0 until layer.numberOfLayers) {
                    layer.getDrawable(i)?.let { retintLayer(ctx, it, map, now) }
                }
            }
            else -> Unit
        }
    }

    /** 实心色 + 渐变都要跟着换 */
    private fun tintGradient(d: GradientDrawable, map: Map<Int, Int>) {
        d.color?.defaultColor?.let { c -> map[c]?.let { d.setColor(it) } }
        val cols = d.colors
        if (cols != null && cols.isNotEmpty()) {
            val mapped = IntArray(cols.size) { i -> map[cols[i]] ?: cols[i] }
            if (!mapped.contentEquals(cols)) d.colors = mapped
        }
    }

    /**
     * 中性墨色按亮度就近归到当前三档墨（ink / ink2 / hint）。
     * 只在「低饱和」时动手：主色、危险色、品牌色一律不碰；近白（勾、点）也放过。
     */
    private fun snapInk(c: Int, now: TintSet): Int? {
        if (android.graphics.Color.alpha(c) < 0x30) return null
        val r = android.graphics.Color.red(c)
        val g = android.graphics.Color.green(c)
        val b = android.graphics.Color.blue(c)
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        val sat = if (mx == 0) 0f else (mx - mn) / mx.toFloat()
        if (sat > 0.22f) return null
        val lum = 0.299f * r + 0.587f * g + 0.114f * b
        if (lum > 244f) return null
        val cands = intArrayOf(now.ink, now.ink2, now.hint)
        var best = cands[0]
        var dist = Float.MAX_VALUE
        for (k in cands) {
            val d = kotlin.math.abs(0.299f * android.graphics.Color.red(k) +
                0.587f * android.graphics.Color.green(k) +
                0.114f * android.graphics.Color.blue(k) - lum)
            if (d < dist) {
                dist = d
                best = k
            }
        }
        return if (dist > 6f) best else null
    }

    /**
     * 纸系底色（纸 / 纸二档 / 卡片）按亮度就近归位。
     * 只有「接近白」或「很深」的低饱和色会进这条，彩色不动 —— 这样底栏、分隔条
     * 换个来回之后也不会停在上一套。
     */
    private fun snapPaper(c: Int, now: TintSet): Int? {
        // 半透明的一律不动：分隔线（hairline 是 0x29 / 0x33 的细线）被归到不透明的纸色，
        // 就会和底栏糊成一片、看起来「分割线不见了」
        if (android.graphics.Color.alpha(c) < 0xE0) return null
        val r = android.graphics.Color.red(c)
        val g = android.graphics.Color.green(c)
        val b = android.graphics.Color.blue(c)
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        val sat = if (mx == 0) 0f else (mx - mn) / mx.toFloat()
        val lum = 0.299f * r + 0.587f * g + 0.114f * b
        // 只认「很浅」或「很深」的低饱和底色，中间调（主色、危险色）不动
        if (sat > 0.18f) return null
        if (lum < 200f && lum > 60f) return null
        val cands = intArrayOf(now.paper, now.paperAlt, now.card)
        var best = cands[0]
        var dist = Float.MAX_VALUE
        for (k in cands) {
            val d = kotlin.math.abs(0.299f * android.graphics.Color.red(k) +
                0.587f * android.graphics.Color.green(k) +
                0.114f * android.graphics.Color.blue(k) - lum)
            if (d < dist) {
                dist = d
                best = k
            }
        }
        // 已经在正确档位（差得很小）就不动，避免自己跟自己来回改
        return if (dist > 4f) best else null
    }

    private fun walk(v: View, fn: (View) -> Unit) {
        fn(v)
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) walk(v.getChildAt(i), fn)
        }
    }
}
