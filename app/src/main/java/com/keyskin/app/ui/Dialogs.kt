package com.keyskin.app.ui

import com.keyskin.app.data.Palette
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 把对话框调成卡片：宽度固定屏幕 93%，高度按内容自动量。
 *
 * 必须在 show() 之前调用：窗口第一次出现就是最终宽度和位置，
 * 不会先按默认宽度铺开、再被改窄，看起来"往下瞬移"一下。
 * 高度交给 WRAP_CONTENT 自己量（这里不要自己 measure，显示前量出来是 0，
 * 一旦写死高度整个对话框就只剩一条）。
 */
fun AlertDialog.fitCard(context: Context, widthRatio: Float = 0.93f) {
    val metrics = context.resources.displayMetrics
    val density = metrics.density
    val width = (metrics.widthPixels * widthRatio).toInt()

    window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)

    val decor = window?.decorView as? ViewGroup ?: return
    if (decor.childCount == 0) return
    val content = decor.getChildAt(0)
    // 文案少的时候卡片会显得扁：上加 8dp、下加 22dp 留白
    content.setPadding(
        content.paddingLeft + (10 * density).toInt(),
        content.paddingTop + (8 * density).toInt(),
        content.paddingRight + (10 * density).toInt(),
        content.paddingBottom + (22 * density).toInt(),
    )
}

/**
 * 宽卡片弹窗的统一尺寸：带栅格/长列表的弹窗（素材库、选择键码）共用，
 * 改这里两边一起变，不会再出现一个 72% 一个 96% 这种对不上的情况。
 */
const val WIDE_CARD_RATIO = 0.96f

/** 宽卡片弹窗里列表区占屏高的比例，同样是两边共用 */
const val WIDE_CARD_LIST_RATIO = 0.70f

/**
 * 长列表弹窗里列表区的高度（像素），三个宽弹窗共用。
 *
 * 竖屏按屏高 70% 算。横屏屏幕本来就矮，70% 再加上标题、两条 hairline、按钮行就超过屏幕：
 * 窗口被顶到底边，列表下面的那条分割线（以及一点按钮行）就落到屏幕外看不见了。
 * 所以横屏改成「屏高减去其余部分」，上下各留 12dp，整块卡片必定落在屏内。
 */
fun cardListHeight(context: Context): Int {
    val dm = context.resources.displayMetrics
    val base = (dm.heightPixels * WIDE_CARD_LIST_RATIO).toInt()
    if (context.resources.configuration.orientation !=
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    ) {
        return base
    }
    // 标题 + 两条 hairline + 按钮行 + 弹窗自身的上下内边距，横屏下合计约 150dp
    val chrome = (150f * dm.density).toInt()
    val gap = (12f * dm.density).toInt()
    val fit = dm.heightPixels - chrome - gap
    return fit.coerceIn((110f * dm.density).toInt(), base)
}

/**
 * 把 [content] 的左内边距设成「标题文字左边缘」那一条竖线。
 *
 * 标题有它自己的内边距，各版本各机型还不一样，写死 24dp 必然对不准（上一版就整体偏左约 10dp）；
 * 也不能在现有内边距上往上叠——重开一次弹窗就再往右推一次。
 * 这里在显示之后量一次标题和容器的窗口坐标，差多少就直接设成多少：
 * 赋值语义，重开、转屏、切语言都幂等，不会漂。
 */
fun AlertDialog.alignListToTitle(title: String, content: View) {
    content.post {
        val decor = window?.decorView ?: return@post
        val tv = findTitleView(decor, title) ?: return@post
        val t = IntArray(2).also { tv.getLocationInWindow(it) }
        val c = IntArray(2).also { content.getLocationInWindow(it) }
        val left = t[0] - c[0]
        if (left <= 0 || content.paddingLeft == left) return@post
        // 左右都要设：只改左边的话右内边距还是旧值，行自带的底线会一边内缩一边顶到卡片边
        content.setPadding(left, content.paddingTop, left, content.paddingBottom)
    }
}

/** 先按系统标题的 id 找，找不到再退回按文字找（个别机型的标题是自定义布局） */
private fun findTitleView(v: View, title: String): TextView? {
    if (v is TextView && v.id == android.R.id.title) return v
    if (v is TextView && v.text?.toString() == title) return v
    if (v is ViewGroup) {
        for (i in 0 until v.childCount) findTitleView(v.getChildAt(i), title)?.let { return it }
    }
    return null
}

/**
 * 长列表类对话框（系统原生列表）：宽度 72%，高度固定为屏幕的 [ratio]，
 * 内容装不下就在列表内部滚动，不会一路撑到屏幕底。
 */
fun AlertDialog.fitCardList(context: Context, ratio: Float = 0.44f) {
    // 长列表弹窗在 show() 前设尺寸会被系统的默认高度覆盖（会一直顶到屏幕底），
    // 改到 onShow 阶段设：窗口已挂上但还没布局，尺寸能生效且看不到跳动。
    if (!isShowing) {
        setOnShowListener { applyListSize(context, ratio) }
        return
    }
    applyListSize(context, ratio)
}

fun AlertDialog.applyListSize(context: Context, ratio: Float) {
    val metrics = context.resources.displayMetrics
    val width = (metrics.widthPixels * 0.72f).toInt()
    val height = (metrics.heightPixels * ratio).toInt()
    window?.setLayout(width, height)
    val decor = window?.decorView as? ViewGroup ?: return
    if (decor.childCount == 0) return
    val density = metrics.density
    val content = decor.getChildAt(0)
    content.setPadding(
        content.paddingLeft + (10 * density).toInt(),
        content.paddingTop + (4 * density).toInt(),
        content.paddingRight + (10 * density).toInt(),
        content.paddingBottom + (4 * density).toInt(),
    )
}

// ---------------- 弹窗按钮统一样式 ----------------

/**
 * 全 App 弹窗按钮统一成「胶囊 + 细描边」：
 * - 次要按钮（取消 / 以后再说 / 关闭 / 跳过…）：透明底 + 墨色描边 + 墨色字
 * - 主要按钮（确定 / 保存 / 重试 / 忽略…）：主色填充 + 深一档描边 + 白字
 * - 危险按钮（删除 / 退出 / 清空…）：红色填充 + 深红描边 + 白字
 *
 * 系统的 AlertDialog 按钮是 MaterialButton，背景会被主题 tint 覆盖，
 * 所以先把 backgroundTintList 置空再自绘，否则描边会被染成主色。
 */
/**
 * 胶囊背景（带按下水波纹）。直接把 GradientDrawable 塞给按钮会丢掉点击反馈，
 * 这里包一层 RippleDrawable：描边胶囊做内容层，白色胶囊做遮罩层，
 * 按下时只有胶囊范围变色，不会把整个按钮框染成方块。
 * 实心按钮用浅色波纹，描边按钮用淡淡的墨色波纹。
 */
fun pillRippleBackground(
    density: Float,
    fill: Int,
    stroke: Int,
    rippleColor: Int? = null,
    strokeWidthDp: Float = 1.2f,
): Drawable {
    val content = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 100f * density
        setColor(fill)
        setStroke((strokeWidthDp * density).toInt(), stroke)
    }
    val mask = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 100f * density
        setColor(Color.WHITE)
    }
    // 透明底胶囊按主色发光（0x3312314F 与 @color/ripple_ink 同值：这个函数是纯工具函数，拿不到 Context）
    val ripple = rippleColor ?: if (fill == Color.TRANSPARENT) 0x3312314F else 0x44FFFFFF
    return RippleDrawable(ColorStateList.valueOf(ripple), content, mask)
}

/**
 * 弹窗按钮统一胶囊化。
 *
 * 危险按钮以前只靠中文/英/繁/日词表去猜文案，加一门语言或换一句说法就会悄悄退回墨色描边；
 * 现在可以用 [dangerButtons] 显式指定哪一颗是危险按钮，词表只当兜底。
 */
fun AlertDialog.applyPillButtonStyle(dangerButtons: Set<Int> = emptySet()) {
    val ctx = context
    val density = ctx.resources.displayMetrics.density
    val primary = Palette.primary(ctx)
    val primaryBorder = Palette.primaryBorder(ctx)
    val ink = com.keyskin.app.data.Palette.ink(ctx)
    val onPrimary = Palette.onPrimary(ctx)
    val danger = ctx.getColor(com.keyskin.app.R.color.danger)

    fun label(which: Int): String = runCatching { getButton(which)?.text?.toString() }.getOrNull().orEmpty()

    fun style(which: Int, isPrimary: Boolean) {
        val btn: Button = getButton(which) ?: return
        val text = label(which)
        // 三语都认：英文 / 繁中的危险按钮同样要红字红边框，不能因为文案换了语言就变回墨色描边
        // 四语都认：日语（削除 / 破棄 / クリア / リセット / 初期化 / 終了 / アンインストール）
        // 也得跟中英繁一样走红色描边，不能因为文案换成了日语就退回墨色描边。
        // 注意别把「選択を解除」这类“取消全选”收进来，解除本身不是危险操作
        val dangerWords = listOf(
            "删除", "刪除", "删除选中", "刪除選中",
            "放弃", "放棄", "退出", "清空", "重置", "重設", "移除",
            "Delete", "Remove", "Discard", "Exit", "Quit", "Clear", "Reset",
            "離開", "离开", "結束", "结束", "Uninstall", "卸载", "卸載",
            "削除", "破棄", "クリア", "リセット", "初期化", "終了", "アンインストール",
        )
        // 显式指定的优先，词表兜底
        val isDanger = which in dangerButtons || dangerWords.any { text.contains(it, ignoreCase = true) }
        // 警告按钮（忽略 / Ignore / 無視）：和其它语言的「忽略」一致，黄框 + 黄字
        val warnWords = listOf("忽略", "無視", "Ignore")
        val isWarn = !isDanger && warnWords.any { text.contains(it, ignoreCase = true) }
        val warn = ctx.getColor(com.keyskin.app.R.color.warn)
        val fill: Int
        val stroke: Int
        val textColor: Int
        when {
            isDanger -> {
                // 危险操作不再红底实心：改成红色描边 + 红字，压在浅色卡片上更克制
                fill = Color.TRANSPARENT
                stroke = danger
                textColor = danger
            }
            isWarn -> {
                fill = Color.TRANSPARENT
                stroke = warn
                textColor = warn
            }
            isPrimary -> {
                fill = primary
                stroke = primaryBorder
                textColor = onPrimary
            }
            else -> {
                fill = Color.TRANSPARENT
                stroke = ink
                textColor = ink
            }
        }
        btn.background = pillRippleBackground(
            density,
            fill,
            stroke,
            when {
                isDanger -> (danger and 0x00FFFFFF) or 0x33000000
                isWarn -> (warn and 0x00FFFFFF) or 0x33000000
                else -> null
            },
            // 危险 / 警告按钮的描边比普通胶囊略粗一档（1.6dp），框更实但不过分抢眼
            if (isDanger || isWarn) 1.6f else 1.2f,
        )
        btn.backgroundTintList = null
        btn.setTextColor(textColor)
        // 文字粗细统一走「同色微描边」：0.25dp 只让笔画厚一点点，和「忽略」按钮同一档。
        // 系统 Button 没法直接给文字描边，用同色、无偏移、极小模糊半径的阴影近似外扩，
        // 字重本身保持常规，不会像 fake bold 那样整段发胖
        btn.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.NORMAL)
        btn.paint.isFakeBoldText = false
        if (isDanger || isWarn) {
            btn.setShadowLayer(0.25f * density, 0f, 0f, textColor)
        } else {
            btn.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        // 完全按自定义胶囊的尺寸来：上下 7dp，靠文字撑高；系统按钮的 minWidth/minHeight
        // 和 48dp 触摸区会被撑成一个大圆圈，这里全部清掉
        btn.setPadding(
            (18 * density).toInt(), (7 * density).toInt(),
            (18 * density).toInt(), (7 * density).toInt(),
        )
        // 英文 / 日文文案更长：三颗按钮并排时要压到 13sp 才排得进一行（保持单行不折）
        val longText = com.keyskin.app.data.LocaleManager.current(ctx).let {
            it == com.keyskin.app.data.LocaleManager.EN || it == com.keyskin.app.data.LocaleManager.JA
        }
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (longText) 13f else 15f)
        // 胶囊按钮固定单行：文案长一点也只会变宽，不会折成两行把按钮撑成方块
        btn.isSingleLine = true
        btn.maxLines = 1
        btn.ellipsize = android.text.TextUtils.TruncateAt.END
        btn.minWidth = 0
        btn.minimumWidth = 0
        btn.minHeight = 0
        btn.minimumHeight = 0
        btn.isAllCaps = false
        // 和设置页 / 权限卡片里的按钮同一套按压缩放动画（按下 0.93，松手 overshoot 弹回），
        // 背景是 RippleDrawable，所以水波纹和缩放两种反馈同时在
        btn.stateListAnimator =
            android.animation.AnimatorInflater.loadStateListAnimator(
                ctx,
                com.keyskin.app.R.animator.btn_press_scale,
            )
        btn.gravity = Gravity.CENTER
        // 尺寸交给文字撑开。这里必须保留系统给的 LayoutParams 类型：按钮栏是
        // ButtonBarLayout（LinearLayout 的子类），measureHorizontal 会把它强转成
        // LinearLayout.LayoutParams，换成通用 MarginLayoutParams 会直接抛
        // ClassCastException 闪退。
        val params = btn.layoutParams
        if (params is LinearLayout.LayoutParams) {
            // 系统给按钮的是 weight=1 的平分参数，不清零两颗胶囊会被拉开到卡片两端
            params.width = ViewGroup.MarginLayoutParams.WRAP_CONTENT
            params.height = ViewGroup.MarginLayoutParams.WRAP_CONTENT
            params.weight = 0f
            btn.layoutParams = params
        } else if (params is ViewGroup.MarginLayoutParams) {
            params.width = ViewGroup.MarginLayoutParams.WRAP_CONTENT
            params.height = ViewGroup.MarginLayoutParams.WRAP_CONTENT
            btn.layoutParams = params
        } else if (btn.parent is LinearLayout) {
            btn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.MarginLayoutParams.WRAP_CONTENT,
                ViewGroup.MarginLayoutParams.WRAP_CONTENT,
            )
        }
    }

    style(DialogInterface.BUTTON_POSITIVE, isPrimary = true)
    style(DialogInterface.BUTTON_NEGATIVE, isPrimary = false)
    style(DialogInterface.BUTTON_NEUTRAL, isPrimary = false)

    // 系统弹窗的按钮外面还包着一层容器，外面那层的 weight=1 会把三颗按钮平分到卡片的
    // 不同位置（一颗贴左、一颗居中、一颗靠右），而且每颗的可用宽度被压缩，长文案会被
    // ellipsize 成空、只剩一个没字的色块。所以不能只清按钮自己：从每颗按钮往上找真正的
    // 按钮栏，把所有中间层的 weight 一并清零，三颗按钮改成按内容宽度紧挨着排到行尾。
    fun buttonBarOf(btn: View): LinearLayout? {
        var parent: android.view.ViewParent? = btn.parent
        repeat(3) {
            val bar = parent as? LinearLayout ?: return null
            var siblingButton = false
            for (i in 0 until bar.childCount) {
                val c = bar.getChildAt(i)
                if (c !== btn && c is android.widget.Button) siblingButton = true
            }
            if (siblingButton) return bar
            parent = bar.parent
        }
        return null
    }

    val bars = mutableListOf<LinearLayout>()
    for (which in intArrayOf(
        DialogInterface.BUTTON_POSITIVE,
        DialogInterface.BUTTON_NEGATIVE,
        DialogInterface.BUTTON_NEUTRAL,
    )) {
        val btn = runCatching { getButton(which) }.getOrNull() ?: continue
        val bar = buttonBarOf(btn) ?: continue
        if (bars.none { it === bar }) bars.add(bar)
    }
    // 兜底：结构认不出来时退回「按钮的父容器」，至少保证描边、间距还在
    if (bars.isEmpty()) {
        for (which in intArrayOf(
            DialogInterface.BUTTON_POSITIVE,
            DialogInterface.BUTTON_NEGATIVE,
            DialogInterface.BUTTON_NEUTRAL,
        )) {
            val parent = runCatching { getButton(which)?.parent as? LinearLayout }.getOrNull() ?: continue
            if (bars.none { it === parent }) bars.add(parent)
        }
    }

    for (bar in bars) {
        bar.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        // 右侧补 12dp 跟标题、输入框同一条右边线；上方 12dp、下方 6dp，按钮之间 8dp
        bar.setPadding(
            bar.paddingLeft,
            bar.paddingTop + (12 * density).toInt(),
            bar.paddingRight + (12 * density).toInt(),
            bar.paddingBottom + (6 * density).toInt(),
        )
        val gap = (8 * density).toInt()

        fun holdsButton(v: android.view.View): Boolean {
            if (v is android.widget.Button) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) if (holdsButton(v.getChildAt(i))) return true
            }
            return false
        }

        // 系统按钮栏里有时还夹着占位块（spacer），它会把按钮往两边推、把间距撑得一宽一窄：
        // 只留装着按钮的子节点，其它可见的空壳一律收掉
        for (i in 0 until bar.childCount) {
            val child = bar.getChildAt(i)
            if (child.visibility != android.view.View.GONE && !holdsButton(child)) {
                child.visibility = android.view.View.GONE
            }
        }

        // 最后一颗「可见」按钮不带右边距，否则整行会往左偏半个间距
        var lastVisible = -1
        for (i in 0 until bar.childCount) {
            if (bar.getChildAt(i).visibility != android.view.View.GONE) lastVisible = i
        }
        for (i in 0 until bar.childCount) {
            val child = bar.getChildAt(i)
            val lp = child.layoutParams
            if (lp is LinearLayout.LayoutParams) {
                lp.weight = 0f
                lp.width = ViewGroup.LayoutParams.WRAP_CONTENT
                lp.marginStart = 0
                lp.marginEnd = if (i == lastVisible) 0 else gap
                child.layoutParams = lp
            }
            // 中间那层包裹（系统的 FrameLayout）也要收紧：壳自带的 padding 会把某一颗
            // 额外推开，三颗之间的间距就一宽一窄；清掉后间距只由上面的 marginEnd 决定
            if (child is ViewGroup) {
                if (child is LinearLayout) child.gravity = Gravity.CENTER
                child.setPadding(0, 0, 0, 0)
                for (j in 0 until child.childCount) {
                    val inner = child.getChildAt(j)
                    val ilp = inner.layoutParams
                    if (ilp is android.widget.FrameLayout.LayoutParams) {
                        ilp.gravity = Gravity.CENTER
                        inner.layoutParams = ilp
                    } else if (ilp is ViewGroup.MarginLayoutParams) {
                        ilp.marginStart = 0
                        ilp.marginEnd = 0
                        inner.layoutParams = ilp
                    }
                }
            }
        }
    }
}

/**
 * 统一按钮样式的入口：show 之前调用，按钮出现的那一帧就套上样式，看不到跳变。
 * [afterShow] 用来接原来挂在 onShow 上的逻辑。
 */
fun AlertDialog.pillButtons(afterShow: ((DialogInterface) -> Unit)? = null) {
    setOnShowListener { dialogInterface ->
        applyPillButtonStyle()
        afterShow?.invoke(dialogInterface)
    }
}

// ---------------- 列表类弹窗的共用件 ----------------

/**
 * 分组胶囊条：跟主页顶部的分组条同一套样式，横向可滑。
 * 「全部分组」排第一并用 -1 回传，后面按分组顺序；选中那枚实心主色 + 粗体。
 */
fun groupChipBar(
    ctx: Context,
    groupNames: List<String>,
    selected: Int,
    onPick: (Int) -> Unit,
): HorizontalScrollView {
    val density = ctx.resources.displayMetrics.density
    val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
    }

    fun addChip(label: String, index: Int) {
        val chip = TextView(ctx).apply {
            text = label
            textSize = 12.5f
            maxLines = 1
            gravity = Gravity.CENTER
            // 跟主页的组名胶囊一样的扁胶囊：上下 5dp、左右 12dp
            setPadding((12 * density).toInt(), (5 * density).toInt(), (12 * density).toInt(), (5 * density).toInt())
            isClickable = true
            isFocusable = true
            // 跟主页、跟按钮同一档按下缩小 + Q 弹回弹
            attachPressScale(0.93f)
            if (index == selected) {
                setTextColor(Palette.onPrimary(ctx))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = AccentDrawables.primaryPill(ctx)
            } else {
                setTextColor(com.keyskin.app.data.Palette.ink(ctx))
                setTypeface(typeface, android.graphics.Typeface.NORMAL)
                setBackgroundResource(com.keyskin.app.R.drawable.bg_btn_outline)
            }
            setOnClickListener { onPick(index) }
        }
        box.addView(
            chip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = (8 * density).toInt() },
        )
    }

    addChip(com.keyskin.app.data.I18n.t("全部分组"), -1)
    groupNames.forEachIndexed { index, name ->
        addChip(com.keyskin.app.data.KeyStore.displayGroupName(name), index)
    }

    return HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        addView(box)
    }
}
