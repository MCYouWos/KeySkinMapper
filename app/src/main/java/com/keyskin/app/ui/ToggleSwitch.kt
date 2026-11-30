package com.keyskin.app.ui

import com.keyskin.app.data.Palette
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.CompoundButton
import com.keyskin.app.R

/**
 * M3 / KernelSU 风格的开关：52×32dp 胶囊轨道 + 20dp 圆滑块，滑块里有图标（开=勾，关=叉）。
 * 只带 CheckBox 最常用的那套 API（isChecked / setOnCheckedChangeListener）。
 */
class ToggleSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    // 描边规则与 bg_btn_outline 一致：1.2dp、墨色（ink）
    private val trackStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * resources.displayMetrics.density
        color = com.keyskin.app.data.Palette.ink(context)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()
    private val iconPath = Path()
    private var animFraction = 0f

    private val dp: Float get() = resources.displayMetrics.density
    private val trackW = 52f * dp
    private val trackH = 32f * dp
    private val thumbSize = 24f * dp
    private val inset = 4f * dp
    private val iconArm = 4.8f * dp
    /** 给描边留的余量：线宽的一半再多一点，免得外扩部分被 View 边界裁掉 */
    private val guard = 1.4f * dp

    // 颜色全部现取、不缓存：换配色后只要重画一次，用的就是新色
    // （以前这里是 lazy，控件一建好颜色就被钉死，换配色后开关永远不动）
    private val onColor get() = Palette.primary(context)
    // 开启态的描边用主色的深一档（primary_border），和主按钮 / 滑条的描边完全同一套；
    // 关闭态还是墨色，不然深色模式下暗色轨道配深蓝描边就整圈看不见了
    private val onStrokeColor get() = Palette.primaryBorder(context)
    private val offStrokeColor get() = com.keyskin.app.data.Palette.ink(context)
    private val offTrack get() = Palette.trackOff(context)
    private val thumbOn get() = context.getColor(R.color.switch_thumb)
    private val thumbOff get() = context.getColor(R.color.switch_thumb_off)
    // 关态滑块里叉的颜色：浅色模式灰圆 + 白叉，深色模式浅圆 + 深叉（随主题取色）
    private val offIconColor get() = context.getColor(R.color.switch_icon_off)
    // 开态对勾：浅色模式主色，深色模式纯黑（随主题取色，不写死）
    private val onIconColor get() = Palette.switchIconOn(context)

    private var listener: CompoundButton.OnCheckedChangeListener? = null

    /**
     * 颜色过渡的进度，跟滑块位置分开走。
     * 位置是手感，220ms 刚好；颜色要慢一些（340ms），才不会在整页还没换色的时候先跳完，
     * 看起来「开关比页面快」。
     */
    private var colorFraction = 0f

    companion object {
        @Volatile private var slowUntil = 0L

        /**
         * 切深浅色 / 换主题色时调一下：接下来 1 秒内的开关拨动都会把颜色过渡放慢，
         * 好跟整页重建的节奏同步。平时（用户自己点开关）保持 220ms 的跟手感。
         */
        fun slowColorForSwitch() {
            slowUntil = android.os.SystemClock.uptimeMillis() + 1000L
        }
    }

    /** 只有手指真的点在开关上才播动画；代码里赋值（初始绑定、跟随时同步）直接跳到位 */
    private var fromUser = false

    /**
     * 拨动动画期间把「随主题取」的颜色冻结成拨动前那一套。
     *
     * 切深浅色时 prefs 已经是新值，但整页要等 220ms 后重建才换色；
     * 开关的 onDraw 每帧都现取色，动画一开始就先跳成新色 —— 看起来就是「开关比纸色换得快」。
     * 冻结后动画全程用旧色，等页面重建时新实例自然取新色，两边同时变。取色顺序见 [pinColors]。
     */
    private var pinned: IntArray? = null

    private fun pinColors() {
        pinned = intArrayOf(onColor, onStrokeColor, offStrokeColor, offTrack, onIconColor)
    }

    private fun unpinColors() {
        if (pinned == null) return
        pinned = null
        invalidate()
    }

    var isChecked: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (fromUser && isAttachedToWindow) {
                pinColors()
                animateThumb()
                // 位置 220 + 颜色 440 都走完再解冻，整页重建在这之后接手
                postDelayed({ unpinColors() }, 640)
            } else {
                // 代码赋值：界面上直接跳到目标状态，不播动画
                animFraction = if (value) 1f else 0f
                colorFraction = animFraction
                invalidate()
            }
            listener?.onCheckedChanged(null, value)
        }

    /** 和 CheckBox 一样用；这里没有真实 CompoundButton，第一个参数恒为 null */
    fun setOnCheckedChangeListener(l: CompoundButton.OnCheckedChangeListener?) {
        listener = l
    }

    init {
        iconPaint.strokeWidth = 1.9f * dp
        isClickable = true
        isFocusable = true
    }

    private fun animateThumb() {
        val target = if (isChecked) 1f else 0f
        // 只有切深浅色 / 换主题色的那一两秒内才放慢颜色，平时拨动跟手
        val slow = android.os.SystemClock.uptimeMillis() < slowUntil
        // 滑块位置：手感优先，稍快
        ValueAnimator.ofFloat(animFraction, target).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                animFraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        // 轨道 / 描边 / 图标的颜色：切模式时慢一档，跟整页换色的节奏对上
        ValueAnimator.ofFloat(colorFraction, target).apply {
            duration = if (slow) 440 else 220
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                colorFraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize((trackW + guard * 2 + paddingLeft + paddingRight).toInt(), widthMeasureSpec),
            resolveSize((trackH + guard * 2 + paddingTop + paddingBottom).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val left = paddingLeft + (width - paddingLeft - paddingRight - trackW) / 2f
        val top = paddingTop + (height - paddingTop - paddingBottom - trackH) / 2f
        rect.set(left, top, left + trackW, top + trackH)
        val r = trackH / 2f
        val f = animFraction
        // 颜色用更慢的那条进度，避免整页还没变色、开关自己先跳到新色
        val cf = colorFraction

        // 拨动动画期间用冻结色，避免开关比整页纸色先跳
        val pin = pinned
        val cOn = pin?.get(0) ?: onColor
        val cOnStroke = pin?.get(1) ?: onStrokeColor
        val cOffStroke = pin?.get(2) ?: offStrokeColor
        val cOffTrack = pin?.get(3) ?: offTrack
        val cOnIcon = pin?.get(4) ?: onIconColor

        // 轨道：关=中性浅灰，开=主色，过程中混色过渡
        trackPaint.color = blend(cOffTrack, cOn, cf)
        canvas.drawRoundRect(rect, r, r, trackPaint)

        // 滑块：位置随进度滑动
        val travel = trackW - thumbSize - inset * 2
        val cx = left + inset + thumbSize / 2f + travel * f
        val cy = top + trackH / 2f
        val radius = thumbSize / 2f
        thumbPaint.color = blend(thumbOff, thumbOn, cf)
        canvas.drawCircle(cx, cy, radius, thumbPaint)

        // 滑块里的图标：开启是勾（主色），关闭是叉（提示色）。
        // 不做交叉淡入 —— 两个同时半透明就会叠成一团（勾和叉摞在一起）。
        // 动画过半直接换成另一个，全程只出现一个。
        val arm = iconArm
        iconPaint.strokeWidth = 1.9f * dp
        iconPaint.alpha = 255

        iconPath.reset()
        if (f >= 0.5f) {
            iconPath.moveTo(cx - arm * 0.95f, cy + arm * 0.05f)
            iconPath.lineTo(cx - arm * 0.15f, cy + arm * 0.85f)
            iconPath.lineTo(cx + arm * 1.0f, cy - arm * 0.85f)
            iconPaint.color = cOnIcon
        } else {
            iconPath.moveTo(cx - arm * 0.7f, cy - arm * 0.7f)
            iconPath.lineTo(cx + arm * 0.7f, cy + arm * 0.7f)
            iconPath.moveTo(cx + arm * 0.7f, cy - arm * 0.7f)
            iconPath.lineTo(cx - arm * 0.7f, cy + arm * 0.7f)
            iconPaint.color = offIconColor
        }
        canvas.drawPath(iconPath, iconPaint)

        // 描边最后画，压住轨道与滑块的边缘，保证整圈是连续的胶囊。
        // 开启态用 primary_border，跟主按钮 / 滑条的描边一致；关闭态回墨色
        trackStrokePaint.color = blend(cOffStroke, cOnStroke, cf)
        canvas.drawRoundRect(rect, r, r, trackStrokePaint)
    }

    private fun blend(from: Int, to: Int, t: Float): Int {
        fun mix(a: Int, b: Int) = (a + (b - a) * t).toInt().coerceIn(0, 255)
        return android.graphics.Color.argb(
            mix(android.graphics.Color.alpha(from), android.graphics.Color.alpha(to)),
            mix(android.graphics.Color.red(from), android.graphics.Color.red(to)),
            mix(android.graphics.Color.green(from), android.graphics.Color.green(to)),
            mix(android.graphics.Color.blue(from), android.graphics.Color.blue(to)),
        )
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                return true
            }
            android.view.MotionEvent.ACTION_UP -> {
                animate().scaleX(1f).scaleY(1f).setDuration(180).start()
                if (event.x >= 0 && event.x <= width && event.y >= 0 && event.y <= height) performClick()
                return true
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                animate().scaleX(1f).scaleY(1f).setDuration(180).start()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        fromUser = true
        isChecked = !isChecked
        fromUser = false
        return super.performClick()
    }
}
