package com.example.deskmascot

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.TextView

/** 共用的粉彩風格 UI 工具，讓首頁與設定頁保持一致的質感。 */
internal object UiStyle {

    val BG = Color.parseColor("#FFF8FB")
    val CARD_BG = Color.parseColor("#FFFFFF")
    val CARD_TINT = Color.parseColor("#FFF1F6")
    val BORDER = Color.parseColor("#F5C6D9")
    val PRIMARY = Color.parseColor("#EC6B99")
    val PRIMARY_SOFT = Color.parseColor("#FCE4EC")
    val TEXT_PRIMARY = Color.parseColor("#3E2F3A")
    val TEXT_SECONDARY = Color.parseColor("#7D6B77")
    val TEXT_MUTED = Color.parseColor("#A795A2")
    val OK_BG = Color.parseColor("#E8F5E9")
    val OK_TEXT = Color.parseColor("#2E7D32")
    val WARN_BG = Color.parseColor("#FFF3E0")
    val WARN_TEXT = Color.parseColor("#D86318")
    val NEUTRAL_BG = Color.parseColor("#F3EDF1")

    fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density).toInt()

    fun applyWindowTheme(activity: Activity) {
        val w = activity.window
        w.statusBarColor = BG
        w.navigationBarColor = BG
        val decor = w.decorView
        if (Build.VERSION.SDK_INT >= 30) {
            decor.post {
                w.insetsController?.setSystemBarsAppearance(
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            }
        } else {
            @Suppress("DEPRECATION")
            decor.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    fun roundedBg(
        context: Context,
        fillColor: Int,
        strokeColor: Int? = null,
        radiusDp: Int = 16
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = dp(context, radiusDp).toFloat()
        if (strokeColor != null) setStroke(dp(context, 1), strokeColor)
    }

    fun rippleButton(
        context: Context,
        label: String,
        primary: Boolean = false,
        softAccent: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        stateListAnimator = null
        minHeight = dp(context, 48)
        setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10))

        val fill = when {
            primary -> PRIMARY
            softAccent -> PRIMARY_SOFT
            else -> CARD_BG
        }
        val stroke = if (primary) null else BORDER
        val rippleColor = if (primary) Color.parseColor("#33FFFFFF") else Color.parseColor("#22EC6B99")
        setTextColor(
            when {
                primary -> Color.WHITE
                softAccent -> Color.parseColor("#C2185B")
                else -> TEXT_PRIMARY
            }
        )
        background = RippleDrawable(
            ColorStateList.valueOf(rippleColor),
            roundedBg(context, fill, stroke, radiusDp = 14),
            null
        )
        setOnClickListener { onClick() }
    }

    fun pillBadge(
        context: Context,
        text: String,
        bgColor: Int,
        textColor: Int
    ): TextView = TextView(context).apply {
        this.text = text
        textSize = 12f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(textColor)
        gravity = Gravity.CENTER
        setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4))
        background = roundedBg(context, bgColor, radiusDp = 20)
    }
}
