package com.keyskin.app.data

import android.content.Context
import android.graphics.Color

/**
 * 云键的配色方案（只动「强调色」这一层）：
 * 按钮填充、胶囊选中态、图标/描边、滑条与开关、淡色容器都跟着换，
 * 背景纸色、墨色文字保持不动，所以整体还是那张「云白 + 墨字」的纸。
 *
 * 每套都给了浅色 / 深色两个主色：深色模式下提亮，保证深底上还有足够对比。
 */
enum class PaletteId(
    val key: String,
    private val cn: String,
    private val en: String,
    private val twName: String,
    private val jaName: String,
    val lightPrimary: Int,
    val lightBorder: Int,
    val darkPrimary: Int,
    val darkBorder: Int,
) {
    SKY("sky", "天空蓝", "Sky", "天空藍", "スカイブルー",
        0xFF2F74AC.toInt(), 0xFF20568A.toInt(), 0xFF4A8FCB.toInt(), 0xFF326D9F.toInt()),
    TEAL("teal", "青碧", "Teal", "青碧", "ティール",
        0xFF0F7E86.toInt(), 0xFF0A5D65.toInt(), 0xFF3FBFB7.toInt(), 0xFF2A9A93.toInt()),
    VIOLET("violet", "藤紫", "Violet", "藤紫", "バイオレット",
        0xFF6B4FAE.toInt(), 0xFF513A88.toInt(), 0xFFA78BE8.toInt(), 0xFF8168C0.toInt()),
    FOREST("forest", "苔绿", "Forest", "苔綠", "フォレスト",
        0xFF2E7D32.toInt(), 0xFF1E5A22.toInt(), 0xFF6FBF73.toInt(), 0xFF4F9E54.toInt()),
    AMBER("amber", "赭橙", "Amber", "赭橙", "アンバー",
        0xFFB96A18.toInt(), 0xFF8F4F0C.toInt(), 0xFFE0A050.toInt(), 0xFFB87D33.toInt()),
    ROSE("rose", "玫瑰", "Rose", "玫瑰", "ローズ",
        0xFFB94A6E.toInt(), 0xFF8F3352.toInt(), 0xFFE58BA8.toInt(), 0xFFBC6580.toInt()),
    GRAPHITE("graphite", "石墨", "Graphite", "石墨", "グラファイト",
        0xFF3E4A56.toInt(), 0xFF2C3742.toInt(), 0xFF9EAFBE.toInt(), 0xFF76889A.toInt()),
    CORAL("coral", "珊瑚", "Coral", "珊瑚", "コーラル",
        0xFFC2553E.toInt(), 0xFF963C29.toInt(), 0xFFF09077.toInt(), 0xFFC46A54.toInt());

    fun displayName(locale: String): String = when (locale) {
        LocaleManager.EN -> en
        LocaleManager.ZH_TW -> twName
        LocaleManager.JA -> jaName
        else -> cn
    }

    companion object {
        fun of(key: String?): PaletteId = values().firstOrNull { it.key == key } ?: SKY
    }
}

/**
 * 取当前配色的统一入口。所有「强调色」都不要再去 `R.color.primary`，
 * 而是走这里，这样切换配色才能立刻生效。
 */
object Palette {

    private const val PREFS = "keyskin"
    private const val KEY_PALETTE = "theme_palette"

    private const val WHITE_ON = 0xFFFDFEFF.toInt()
    private const val INK_ON_DARK = 0xFF04101A.toInt()

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun current(ctx: Context): PaletteId =
        PaletteId.of(prefs(ctx).getString(KEY_PALETTE, PaletteId.SKY.key))

    /** 当前配色对应的弹窗主题：系统单选 / 复选的强调色由 colorAccent 决定，
     *  只有换成对应配色的主题，弹窗里那几颗系统控件才会跟着变 */
    fun dialogTheme(ctx: Context): Int = when (current(ctx)) {
        PaletteId.SKY -> com.keyskin.app.R.style.Theme_KeySkin_Dialog_Sky
        PaletteId.TEAL -> com.keyskin.app.R.style.Theme_KeySkin_Dialog_Teal
        PaletteId.VIOLET -> com.keyskin.app.R.style.Theme_KeySkin_Dialog_Violet
        PaletteId.FOREST -> com.keyskin.app.R.style.Theme_KeySkin_Dialog_Forest
        PaletteId.AMBER -> com.keyskin.app.R.style.Theme_KeySkin_Dialog_Amber
        PaletteId.ROSE -> com.keyskin.app.R.style.Theme_KeySkin_Dialog_Rose
        PaletteId.GRAPHITE -> com.keyskin.app.R.style.Theme_KeySkin_Dialog_Graphite
        PaletteId.CORAL -> com.keyskin.app.R.style.Theme_KeySkin_Dialog_Coral
    }

    /** Activity 主题的强调色叠加层（页面里的系统控件用） */
    fun accentOverlay(ctx: Context): Int = when (current(ctx)) {
        PaletteId.SKY -> com.keyskin.app.R.style.Theme_KeySkin_Overlay_Sky
        PaletteId.TEAL -> com.keyskin.app.R.style.Theme_KeySkin_Overlay_Teal
        PaletteId.VIOLET -> com.keyskin.app.R.style.Theme_KeySkin_Overlay_Violet
        PaletteId.FOREST -> com.keyskin.app.R.style.Theme_KeySkin_Overlay_Forest
        PaletteId.AMBER -> com.keyskin.app.R.style.Theme_KeySkin_Overlay_Amber
        PaletteId.ROSE -> com.keyskin.app.R.style.Theme_KeySkin_Overlay_Rose
        PaletteId.GRAPHITE -> com.keyskin.app.R.style.Theme_KeySkin_Overlay_Graphite
        PaletteId.CORAL -> com.keyskin.app.R.style.Theme_KeySkin_Overlay_Coral
    }

    fun select(ctx: Context, id: PaletteId) {
        prefs(ctx).edit().putString(KEY_PALETTE, id.key).apply()
    }

    private fun isDark(ctx: Context): Boolean = ThemeMode.isDark(ctx)

    /** 主色：实心按钮的填充、滑条已选段、开关开态 */
    fun primary(ctx: Context): Int {
        val id = current(ctx)
        return if (isDark(ctx)) id.darkPrimary else id.lightPrimary
    }

    /** 实心按钮的描边：比填充深一档，免得在浅底上糊掉 */
    fun primaryBorder(ctx: Context): Int {
        val id = current(ctx)
        return if (isDark(ctx)) id.darkBorder else id.lightBorder
    }

    /** 按下/深一档的状态色 */
    fun primaryDark(ctx: Context): Int = primaryBorder(ctx)

    /** 主色上的文字与图标：浅色下白字，深色下用近黑（亮填充 + 深字不刺眼） */
    fun onPrimary(ctx: Context): Int = if (isDark(ctx)) INK_ON_DARK else WHITE_ON

    /** 水波纹：主色 20% 透明度 */
    fun ripple(ctx: Context): Int = withAlpha(primary(ctx), 0x33)

    /** 主色的淡色底：下拉卡片里的选中底、分组胶囊未选态等 */
    fun softSurface(ctx: Context): Int =
        blend(primary(ctx), base(ctx), if (isDark(ctx)) 0.16f else 0.10f)

    /** 更明显一档的淡色容器 */
    fun container(ctx: Context): Int =
        blend(primary(ctx), base(ctx), if (isDark(ctx)) 0.20f else 0.13f)

    /** 次一级的淡色容器 */
    fun secondaryContainer(ctx: Context): Int =
        blend(primary(ctx), base(ctx), if (isDark(ctx)) 0.12f else 0.08f)

    /** 胶囊按钮的底色（浅色时接近纸色偏主色） */
    fun chipBg(ctx: Context): Int =
        blend(primary(ctx), base(ctx), if (isDark(ctx)) 0.18f else 0.12f)

    /** 底部导航选中态的淡色胶囊 */
    fun tabPill(ctx: Context): Int =
        blend(primary(ctx), base(ctx), if (isDark(ctx)) 0.20f else 0.14f)

    /** 开关开态滑块里的对勾：浅色用主色，深色用纯黑 */
    fun switchIconOn(ctx: Context): Int = if (isDark(ctx)) 0xFF000000.toInt() else primary(ctx)

    /** 校验输入框聚焦时的边框：比主色再亮一点点，暗色下不至于看不到 */
    fun fieldFocus(ctx: Context): Int = primary(ctx)

    /** 开关关闭态的轨道：主题色的淡版，别跟开启态抢眼 */
    fun trackOff(ctx: Context): Int {
        val dark = isDark(ctx)
        return blend(primary(ctx), base(ctx), if (dark) 0.16f else 0.12f)
    }

    /** 滑条未选段：比开关轨道再淡一点点 */
    fun sliderTrack(ctx: Context): Int {
        val dark = isDark(ctx)
        return blend(primary(ctx), base(ctx), if (dark) 0.18f else 0.13f)
    }

    /**
     * 页面底色：把主色只蘸一点点混进纸色。
     * 默认那套天空蓝看起来几乎没变，换成青碧/玫瑰时整页会跟着泛出对应的淡色，
     * 但仍然是「纸」，不会变成一块彩色背景。
     */
    fun paperBg(ctx: Context): Int {
        val dark = isDark(ctx)
        // 只留一点底味：混多了整页发艳，就不是纸了
        // 深色下主色多渗一点，页面底（纸色）才看得出是哪套配色，又不会整页泛色
        return blend(primary(ctx), base(ctx), if (dark) 0.055f else 0.035f)
    }

    /**
     * 底栏底色。
     * 深色下回到接近 base 的深蓝黑（V1.1 就是这个观感：底栏比页面底更深一档、
     * 又不像整页那样亮），浅色下仍用纸二档。
     */
    fun barBg(ctx: Context): Int {
        val dark = isDark(ctx)
        return blend(primary(ctx), base(ctx), if (dark) 0.03f else 0.07f)
    }

    /** 比页面底再深一档的底：底栏、次级卡片、顶部渐变 */
    fun paperAlt(ctx: Context): Int {
        val dark = isDark(ctx)
        // 深色下次级底比页面底高一档，卡片才浮得起来（页面底压暗后这一档也收一点）
        return blend(primary(ctx), base(ctx), if (dark) 0.095f else 0.07f)
    }

    /**
     * 卡片底：比页面底亮一档，卡片才浮得起来；
     * 同样只蘸一点主色，换配色时卡片跟着泛色，而不是一直偏白。
     */
    fun cardBg(ctx: Context): Int =
        if (isDark(ctx)) {
            blend(primary(ctx), base(ctx), 0.04f)
        } else {
            // 白纸上只蘸一点主色：卡片要比页面底亮，才浮得起来
            blend(primary(ctx), 0xFFFFFFFF.toInt(), 0.05f)
        }

    /** 相对亮度（0~255）：判断纸色深不深、字够不够看得清 */
    private fun lumOf(c: Int): Float =
        0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)

    /**
     * 墨色 / 次级 / 提示 / 细线，全部按「主色的色相 + 纸色的明暗」现算，不再读资源里那两套写死的墨色。
     *
     * 为什么不用资源色：切深浅色时页面重建前后那段，界面上的字可能是另一套模式的资源，
     * 而纸色已经是新的，一深一浅就撞成看不见的字（深底深墨、浅底亮字）。取色器量出来
     * 深色界面上的字是浅色模式的墨、浅色界面上的字是深色模式的墨，就是这么来的。
     * 现在字色的明暗直接由纸色反推：深纸必给亮字、浅纸必给深字，两边永远是同一套，
     * 怎么都不会出现看不见的字；色相则始终跟着当前主色。
     */
    private fun cloudInk(ctx: Context, deepL: Float, brightL: Float, sat: Float, alpha: Int): Int {
        val hsv = FloatArray(3)
        val p = primary(ctx)
        Color.RGBToHSV(Color.red(p), Color.green(p), Color.blue(p), hsv)
        val paperL = lumOf(paperBg(ctx))
        val v = if (paperL < 128f) brightL else deepL
        val c = Color.HSVToColor(floatArrayOf(hsv[0], sat, (v / 255f).coerceIn(0f, 1f)))
        return (alpha shl 24) or (c and 0x00FFFFFF)
    }

    /** 主墨色：正文、图标、次要按钮的文字与描边 */
    fun ink(ctx: Context): Int = cloudInk(ctx, 55f, 228f, 0.16f, 0xFF)

    /** 次级文字：说明、副标题 */
    fun inkSecondary(ctx: Context): Int = cloudInk(ctx, 92f, 200f, 0.13f, 0xFF)

    /** 提示文字：placeholder、未激活说明 */
    fun inkHint(ctx: Context): Int = cloudInk(ctx, 138f, 168f, 0.11f, 0xFF)

    /** 细线：分隔线、卡片描边（浅色 16% 透明、深色 20% 透明，跟原来一个量级） */
    fun hairline(ctx: Context): Int =
        cloudInk(ctx, 55f, 228f, 0.16f, if (lumOf(paperBg(ctx)) < 128f) 0x33 else 0x29)

    /**
     * 纸的基底：色相跟着当前主色走，饱和度压到极低。
     *
     * 以前这里是写死的淡蓝 #F3F7FC / 深蓝黑 #08131F，主色只混进去 4%~8%，
     * 青碧、苔绿这类青绿色系混完还是蓝 —— 卡片、页面底看起来「根本没换色」。
     * 现在基底自己先带上主色的色相，再混主色，纸色才会真的泛出那套配色；
     * 饱和度仍然只有 6% 上下，还是纸，不是彩色背景。
     */
    private fun base(ctx: Context): Int {
        val dark = isDark(ctx)
        // 深色模式固定用原来的深蓝黑底，不跟主色派生：
        // 深色下泛绿/泛紫会把整页染脏，用户明确要旧版的深色观感，主色只出现在按钮、开关和描边
        if (dark) return 0xFF08131F.toInt()
        // 默认那套天空蓝保持原来的纸色，不参与派生：没换配色的人界面一点不动
        if (current(ctx) == PaletteId.SKY) return 0xFFF3F7FC.toInt()
        val hsv = FloatArray(3)
        Color.colorToHSV(primary(ctx), hsv)
        hsv[1] = (hsv[1] * 0.08f).coerceAtMost(0.06f)
        hsv[2] = 0.988f
        return Color.HSVToColor(hsv)
    }

    private fun blend(fg: Int, bg: Int, t: Float): Int {
        val a = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(fg) * a + Color.red(bg) * (1 - a)).toInt(),
            (Color.green(fg) * a + Color.green(bg) * (1 - a)).toInt(),
            (Color.blue(fg) * a + Color.blue(bg) * (1 - a)).toInt(),
        )
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)
}
