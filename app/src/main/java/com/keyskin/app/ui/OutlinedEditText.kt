package com.keyskin.app.ui

import com.keyskin.app.data.Palette
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.widget.EditText
import com.keyskin.app.R

/**
 * 描边式输入框：标题文字嵌在边框线上（边框在标题处留出缺口），
 * 输入内容在里面，hint 作为框内占位提示。
 */
class OutlinedEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle,
) : EditText(context, attrs, defStyleAttr) {

    private var labelText: String = ""
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boxPath = Path()
    private val boxRect = RectF()
    private val gapPath = Path()
    private val gapRect = RectF()
    private val fillRoundRect = Path()
    private var radius = 12f

    /** 上一次内边距是按哪个基准高度算出来的，没变就不必再算（避免方形时反复 requestLayout） */
    private var paddedForBaseHeight = -1

    private val dp: Float get() = resources.displayMetrics.density

    init {
        val ta = context.obtainStyledAttributes(attrs, R.styleable.OutlinedEditText)
        labelText = ta.getString(R.styleable.OutlinedEditText_fieldLabel) ?: ""
        ta.recycle()

        background = null
        // 输入内容字号与设置页正文一致
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
        radius = 2.5f * dp          // 和下面预览按键图片的框（bg_input 2dp）保持一致的克制圆角
        borderPaint.strokeWidth = 1.3f * dp
        labelPaint.textSize = 11.5f * resources.displayMetrics.scaledDensity
        labelPaint.textAlign = Paint.Align.LEFT

        // 左边和标题对齐（标题起点 = 断口起点 18dp + 侧留白 4dp）
        setPadding(toPx(18) + toPx(4), toPx(24), toPx(14), toPx(12))
        minimumHeight = toPx(58)
    }

    private fun toPx(dpValue: Int): Int = (dpValue * dp).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 关键：垂直居中用的基准高度必须是“不受内边距影响”的固定值。
        // 之前拿 measuredHeight 反推内边距，而 measuredHeight = 内边距 + 文字高，
        // 于是每量一次内边距变大一点、高度再涨一行，每输入一个字符就长高。
        val baseHeight = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.EXACTLY -> MeasureSpec.getSize(heightMeasureSpec)
            else -> minimumHeight          // 单行输入框，wrap_content 时高度就是最小高度
        }
        if (baseHeight > 0 && baseHeight != paddedForBaseHeight) {
            val labelFm = labelPaint.fontMetrics
            val topEdge = (labelFm.descent - labelFm.ascent) / 2f
            val textFm = paint.fontMetrics
            val textHeight = textFm.descent - textFm.ascent
            // 顶边线以下的可视区域
            val region = baseHeight - topEdge - borderPaint.strokeWidth
            val padTop = (topEdge + (region - textHeight) / 2f).toInt().coerceAtLeast(0)
            val padBottom = (baseHeight - padTop - textHeight).toInt().coerceAtLeast(0)
            paddedForBaseHeight = baseHeight
            if (padTop != paddingTop || padBottom != paddingBottom) {
                setPadding(paddingLeft, padTop, paddingRight, padBottom)
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** 界面里换标题（不填就用 xml 里的 fieldLabel） */
    fun setFieldLabel(text: CharSequence?) {
        labelText = text?.toString() ?: ""
        invalidate()
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        drawField(canvas)
        super.onDraw(canvas)
    }

    private fun drawField(canvas: Canvas) {
        val fm = labelPaint.fontMetrics
        val labelHeight = fm.descent - fm.ascent
        val top = labelHeight / 2f            // 顶边线穿过标题的垂直中点
        val inset = borderPaint.strokeWidth / 2f
        val right = width - inset
        val bottom = height - inset
        val r = radius

        // 底色每次重画都按当前配色取：换配色后输入框底不会停在初始化时的颜色
        fillPaint.color = Palette.paperAlt(context)
        boxRect.set(inset, top, right, bottom)
        fillRoundRect.reset()
        fillRoundRect.addRoundRect(boxRect, r, r, Path.Direction.CW)
        canvas.drawPath(fillRoundRect, fillPaint)

        // 聚焦时边框用主色；未聚焦时跟文字同色（用户要求：没激活的输入框边框就是字的颜色）
        borderPaint.color = if (isFocused) Palette.primary(context) else currentTextColor

        // 标题的断口：算出来就不用 Path 减法，断口一定是干净的竖切口
        val textWidth = if (labelText.isEmpty()) 0f else labelPaint.measureText(labelText)
        val sidePad = toPx(4).toFloat()
        val gapLeft = toPx(18).toFloat()
        val gapRight = gapLeft + textWidth + sidePad * 2

        // 顶边：有标题就在标题处断开，剩下的两段画直线
        if (labelText.isEmpty()) {
            canvas.drawLine(inset + r, top, right - r, top, borderPaint)
        } else {
            canvas.drawLine(inset + r, top, gapLeft, top, borderPaint)
            canvas.drawLine(gapRight, top, right - r, top, borderPaint)
        }
        // 底边
        canvas.drawLine(inset + r, bottom, right - r, bottom, borderPaint)
        // 左右竖边
        canvas.drawLine(inset, top + r, inset, bottom - r, borderPaint)
        canvas.drawLine(right, top + r, right, bottom - r, borderPaint)
        // 四个圆角
        canvas.drawArc(RectF(inset, top, inset + r * 2, top + r * 2), 180f, 90f, false, borderPaint)
        canvas.drawArc(RectF(right - r * 2, top, right, top + r * 2), 270f, 90f, false, borderPaint)
        canvas.drawArc(RectF(right - r * 2, bottom - r * 2, right, bottom), 0f, 90f, false, borderPaint)
        canvas.drawArc(RectF(inset, bottom - r * 2, inset + r * 2, bottom), 90f, 90f, false, borderPaint)

        if (labelText.isNotEmpty()) {
            labelPaint.color = if (isFocused) Palette.primary(context) else Palette.inkSecondary(context)
            val baseline = top - (fm.ascent + fm.descent) / 2f
            canvas.drawText(labelText, gapLeft + sidePad, baseline, labelPaint)
        }
    }
}
