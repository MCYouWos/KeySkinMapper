package com.keyskin.app.ui

import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.keyskin.app.R
import com.keyskin.app.data.KeyStore
import com.keyskin.app.data.MappingAction
import java.util.UUID

/**
 * 「添加功能操作」：列出所有可用的功能动作，点一项进去配置。
 * 目前只有「停用按键」一项。
 */
class FuncActionsActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    companion object {
        const val EXTRA_UID = "extra_func_uid"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_func_actions)
        installBackBar()

        val uid = intent.getStringExtra(EXTRA_UID)
        if (uid == null) {
            Toasts.show(this, I18n.t("这个按键已经不存在了"))
            finish()
            return
        }

        val container = findViewById<LinearLayout>(R.id.funcContainer)
        addFunctionRow(container, I18n.t("停用按键"), I18n.t("把选中的按键停用")) {
            startActivity(
                Intent(this, FuncDisableActivity::class.java)
                    .putExtra(FuncDisableActivity.EXTRA_UID, uid)
                    .putExtra(FuncDisableActivity.EXTRA_ACTION_ID, "")
                    .putExtra(FuncDisableActivity.EXTRA_FUNC_TYPE, MappingAction.FUNC_DISABLE_BUTTONS)
            )
        }
        addFunctionRow(container, I18n.t("启用按键"), I18n.t("把选中的按键重新启用")) {
            startActivity(
                Intent(this, FuncDisableActivity::class.java)
                    .putExtra(FuncDisableActivity.EXTRA_UID, uid)
                    .putExtra(FuncDisableActivity.EXTRA_ACTION_ID, "")
                    .putExtra(FuncDisableActivity.EXTRA_FUNC_TYPE, MappingAction.FUNC_ENABLE_BUTTONS)
            )
        }
        addFunctionRow(container, I18n.t("隐身"), I18n.t("把选中的按键设成隐身")) {
            startActivity(
                Intent(this, FuncDisableActivity::class.java)
                    .putExtra(FuncDisableActivity.EXTRA_UID, uid)
                    .putExtra(FuncDisableActivity.EXTRA_ACTION_ID, "")
                    .putExtra(FuncDisableActivity.EXTRA_FUNC_TYPE, MappingAction.FUNC_HIDE_BUTTONS)
            )
        }
        addFunctionRow(container, I18n.t("取消隐身"), I18n.t("把选中的按键恢复显示")) {
            startActivity(
                Intent(this, FuncDisableActivity::class.java)
                    .putExtra(FuncDisableActivity.EXTRA_UID, uid)
                    .putExtra(FuncDisableActivity.EXTRA_ACTION_ID, "")
                    .putExtra(FuncDisableActivity.EXTRA_FUNC_TYPE, MappingAction.FUNC_SHOW_BUTTONS)
            )
        }
    }

    private fun addFunctionRow(container: LinearLayout, title: String, note: String, onClick: () -> Unit) {
        val density = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * density).toInt(), (14 * density).toInt(),
                (14 * density).toInt(), (14 * density).toInt())
            isClickable = true
            // 按下反馈只有水波纹（铺满整行宽度），不做按下缩小再回弹
            setBackgroundResource(R.drawable.bg_row_block)
            setOnClickListener { onClick() }
        }
        // 文字区（标题 + 说明）吃掉剩余宽度，箭头贴最右
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(resources.getColor(R.color.ink, theme))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        texts.addView(TextView(this).apply {
            text = note
            textSize = 12.5f
            setTextColor(resources.getColor(R.color.ink_hint, theme))
            setPadding(0, (2 * density).toInt(), 0, 0)
        })
        row.addView(
            texts,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        // 右侧箭头：跟主页列表、设置项同一套（20dp、居中裁切），表示点进去还有一层
        row.addView(
            android.widget.ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron_right)
                // 同上：动态建的箭头也要能跟着换色
                imageTintList = android.content.res.ColorStateList.valueOf(
                    com.keyskin.app.data.Palette.inkSecondary(context),
                )
                scaleType = android.widget.ImageView.ScaleType.CENTER
                contentDescription = null
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams((20 * density).toInt(), (20 * density).toInt()).apply {
                marginStart = (8 * density).toInt()
            },
        )
        container.addView(
            row,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        if (container.childCount < 4) {
            // 行与行之间一条 hairline，最下面一行后面不画
            val divider = View(this).apply {
                setBackgroundColor(resources.getColor(R.color.divider, theme))
            }
            container.addView(
                divider,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    leftMargin = (14 * density).toInt()
                    rightMargin = (14 * density).toInt()
                },
            )
        }
    }
}
