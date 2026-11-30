package com.keyskin.app.ui

import com.keyskin.app.data.I18n
import android.app.Activity
import android.graphics.Typeface
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.keyskin.app.R

/**
 * 二级页面统一顶栏：一个「←」箭头 + 紧跟其后的当前页标题。
 *
 * 标题文字仍由布局里那颗 `tvPageTitle` 提供（代码里会随时改文案，比如「映射操作 1/1」）。
 * 这里把它隐藏起来、把内容镜像到顶栏，并挂 TextWatcher：页面改标题时顶栏同步，
 * 不会出现两处文字不一致。
 */
fun Activity.installBackBar(
    label: String? = null,
    onBack: (() -> Unit)? = null,
    onHelp: (() -> Unit)? = null,
) {
    val content = findViewById<ViewGroup>(android.R.id.content) ?: return
    val root = content.getChildAt(0) ?: return
    if (root.tag == "backbar_wrapped") return

    val density = resources.displayMetrics.density
    val titleView = findViewById<TextView?>(R.id.tvPageTitle)

    // 预测性返回：没有自定义返回逻辑的页面交给系统默认，保留返回手势的整页预览动画
    PredictiveBack.install(this)

    // 横屏纵向空间紧：顶栏整体贴上去，箭头和标题都小一号
    val landscape = resources.configuration.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val bar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(
            (8 * density).toInt(),
            ((if (landscape) 2 else 10) * density).toInt(),
            (16 * density).toInt(),
            ((if (landscape) 2 else 4) * density).toInt(),
        )
    }

    // 向左箭头图标（照 KernelSU kit 的返回键：矢量图标 + 大方触控区），点它返回
    val arrow = android.widget.FrameLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ((if (landscape) 34 else 40) * density).toInt(),
            ((if (landscape) 34 else 40) * density).toInt(),
        )
        setOnClickListener { onBack?.invoke() ?: onBackPressed() }
        attachPressScale()
    }
    arrow.addView(android.widget.ImageView(this).apply {
        setImageResource(R.drawable.ic_arrow_back)
        // 代码建的图标没有布局里的 tint，而矢量图自己带的 @color/ink_hint 是写死的蓝灰：
        // 换配色后箭头会停在那支蓝灰上。这里跟标题用同一个颜色（text_primary），
        // 两者同源，AccentTint 换主题时也会走同一条映射，不会一个变一个不变。
        imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.text_primary))
        scaleType = android.widget.ImageView.ScaleType.CENTER
        layoutParams = android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
        )
        contentDescription = I18n.t("返回")
    })
    bar.addView(arrow)

    // 标题紧跟在箭头后面
    val title = TextView(this).apply {
        text = label ?: titleView?.text?.toString().orEmpty()
        textSize = if (landscape) 21f else 24f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(getColor(R.color.text_primary))
        letterSpacing = 0.02f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    bar.addView(
        title,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ),
    )

    titleView?.let { tv ->
        tv.visibility = View.GONE
        tv.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (label == null) title.text = s?.toString().orEmpty()
            }
        })
    }

    // 右侧帮助入口：标题后面撑开再把图标贴到最右
    if (onHelp != null) {
        bar.addView(
            View(this),
            LinearLayout.LayoutParams(0, 1, 1f),
        )
        val helpBox = android.widget.FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ((if (landscape) 34 else 40) * density).toInt(),
                ((if (landscape) 34 else 40) * density).toInt(),
            )
            setOnClickListener { onHelp() }
            // 带 oval mask 的圆形水波纹：只在这颗图标自己的 40dip 圆里扩散，不溢出顶栏
            setBackgroundResource(R.drawable.ripple_icon_circle)
        }
        helpBox.addView(
            android.widget.ImageView(this).apply {
                setImageResource(R.drawable.ic_help_circle)
                // 代码建的图标没有 layout 的 tint，这里补上，换配色才会跟着变
                imageTintList = android.content.res.ColorStateList.valueOf(
                    com.keyskin.app.data.Palette.ink(context),
                )
                scaleType = android.widget.ImageView.ScaleType.CENTER
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    ((if (landscape) 18 else 20) * density).toInt(),
                    ((if (landscape) 18 else 20) * density).toInt(),
                    Gravity.CENTER,
                )
                contentDescription = I18n.t("帮助")
            },
        )
        bar.addView(helpBox)
        // 按文字基线做视觉居中，否则圆圈问号会看着比标题低一截
        alignIconToText(helpBox, title)
    }

    content.removeAllViews()
    val wrapper = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        tag = "backbar_wrapped"
    }
    wrapper.addView(
        bar,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ),
    )
    wrapper.addView(
        root,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f,
        ),
    )
    content.addView(wrapper)
}
