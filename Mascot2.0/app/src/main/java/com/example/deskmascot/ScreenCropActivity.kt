package com.example.deskmascot

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** 截圖預覽與框選裁切畫面（支援「看畫面」與「選文字」兩種模式，截圖僅存於記憶體）。 */
class ScreenCropActivity : Activity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_ASK = "ask"
        const val MODE_OCR = "ocr"
    }

    private var mode: String = MODE_ASK
    private var sourceBitmap: Bitmap? = null
    private var busy = false

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var cropView: CropImageView
    private lateinit var statusText: TextView
    private lateinit var cancelBtn: Button
    private lateinit var resetBtn: Button
    private lateinit var confirmBtn: Button

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_ASK
        val bmp = ScreenCaptureHolder.consumePending()
        if (bmp == null) {
            Toast.makeText(this, "找不到暫存截圖，請再試一次。", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        sourceBitmap = bmp

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#18141A"))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        // Header
        val title = if (mode == MODE_OCR) "選文字翻譯（框選文字範圍）" else "看畫面問 AI（框選或直接確認）"
        val hint = if (mode == MODE_OCR) {
            "在截圖上拖曳框選要辨識的文字（支援中、日、英文），只會送出辨識後的文字翻譯"
        } else {
            "可在截圖上拖曳框選裁切範圍，或直接按確認送出"
        }
        root.addView(TextView(this).apply {
            text = title
            textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = hint
            textSize = 12f
            setTextColor(Color.parseColor("#D6CEDB"))
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4); bottomMargin = dp(10) })

        // Crop view
        cropView = CropImageView(this, bmp)
        root.addView(cropView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        // Status / error bar
        statusText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#FFCDD2"))
            visibility = View.GONE
        }
        root.addView(statusText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        // Bottom buttons
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cancelBtn = UiStyle.rippleButton(this, "取消") {
            ScreenCaptureHolder.clear()
            finish()
        }.apply { minHeight = dp(42) }

        resetBtn = UiStyle.rippleButton(this, "重設全圖") {
            cropView.resetSelection()
            statusText.visibility = View.GONE
        }.apply { minHeight = dp(42) }

        val confirmLabel = if (mode == MODE_OCR) "辨識並翻譯" else "確認"
        confirmBtn = UiStyle.rippleButton(this, confirmLabel, primary = true) {
            onConfirm()
        }.apply { minHeight = dp(42) }

        btnRow.addView(cancelBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        btnRow.addView(resetBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        btnRow.addView(confirmBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f))

        root.addView(btnRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        setContentView(root)
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        sourceBitmap = null
        super.onDestroy()
    }

    private fun onConfirm() {
        if (busy) return
        val cropped = cropView.getCroppedBitmap()
        if (cropped == null) {
            showStatus("框選範圍無效，請重新框選。", isError = true)
            return
        }

        if (mode == MODE_ASK) {
            ScreenCaptureHolder.setPending(cropped)
            startActivity(
                Intent(this, ShareAskActivity::class.java)
                    .putExtra(ShareAskActivity.EXTRA_FROM_SCREEN, true)
            )
            finish()
            return
        }

        // MODE_OCR: 裝置端 OCR -> 只送辨識出的文字去翻譯成繁體中文 -> 僅顯示在桌娘對話泡泡
        if (!MuseConfig.isConfigured(this)) {
            showStatus("尚未設定 Muse Core 連線資訊，請先到首頁設定伺服器網址與 MUSE_API_TOKEN。", isError = true)
            return
        }

        setBusy(true, "正在進行裝置端文字辨識…")
        OnDeviceOcr.recognize(cropped) { recognizedText, ocrError ->
            mainHandler.post {
                if (ocrError != null || recognizedText.isNullOrBlank()) {
                    setBusy(false, null)
                    showStatus(ocrError ?: "在選取範圍內辨識不到文字，請重新框選更清楚的區域。", isError = true)
                    return@post
                }

                setBusy(true, "已辨識文字，正在翻譯成繁體中文…")
                val modelOverride = AiConfig.selectedModel(this)
                val prompt = "請將以下文字自然流暢地翻譯成繁體中文（僅輸出翻譯結果，不要加多餘說明）：\n\n$recognizedText"
                ioExecutor.execute {
                    val result = GeminiApiClient.ask(this, prompt, modelOverride, image = null)
                    mainHandler.post {
                        setBusy(false, null)
                        when (result) {
                            is GeminiApiClient.Result.Success -> {
                                if (MascotService.running && !MascotService.hidden) {
                                    startService(
                                        Intent(this, MascotService::class.java)
                                            .setAction(MascotService.ACTION_SHOW_BUBBLE)
                                            .putExtra(MascotService.EXTRA_BUBBLE_TEXT, result.text)
                                    )
                                } else {
                                    Toast.makeText(this, "翻譯完成（桌娘目前未顯示）", Toast.LENGTH_LONG).show()
                                }
                                finish()
                            }
                            is GeminiApiClient.Result.Error -> {
                                showStatus(result.message, isError = true)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun setBusy(isBusy: Boolean, msg: String?) {
        busy = isBusy
        cancelBtn.isEnabled = !isBusy
        resetBtn.isEnabled = !isBusy
        confirmBtn.isEnabled = !isBusy
        if (msg != null) {
            showStatus(msg, isError = false)
        }
    }

    private fun showStatus(msg: String, isError: Boolean) {
        statusText.text = msg
        statusText.setTextColor(if (isError) Color.parseColor("#FF8A80") else Color.parseColor("#F8BBD0"))
        statusText.visibility = View.VISIBLE
    }

    /** 支援拖曳框選矩形範圍的截圖檢視器。 */
    private class CropImageView(context: Context, private val bitmap: Bitmap) : View(context) {

        private val imageRect = RectF()
        private val selRect = RectF()
        private var hasCustomSelection = false

        private val dimPaint = Paint().apply {
            color = Color.argb(130, 0, 0, 0)
            style = Paint.Style.FILL
        }
        private val borderPaint = Paint().apply {
            color = Color.parseColor("#F48FB1")
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }

        private var dragStartX = 0f
        private var dragStartY = 0f

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return
            val scale = min(w.toFloat() / bitmap.width, h.toFloat() / bitmap.height)
            val drawW = bitmap.width * scale
            val drawH = bitmap.height * scale
            val left = (w - drawW) / 2f
            val top = (h - drawH) / 2f
            imageRect.set(left, top, left + drawW, top + drawH)
            if (!hasCustomSelection) {
                selRect.set(imageRect)
            }
        }

        fun resetSelection() {
            hasCustomSelection = false
            selRect.set(imageRect)
            invalidate()
        }

        fun getCroppedBitmap(): Bitmap? {
            if (imageRect.width() <= 0f || imageRect.height() <= 0f) return null
            val normLeft = ((selRect.left - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
            val normTop = ((selRect.top - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
            val normRight = ((selRect.right - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
            val normBottom = ((selRect.bottom - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)

            val x = (normLeft * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
            val y = (normTop * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
            val cw = ((normRight - normLeft) * bitmap.width).toInt().coerceIn(1, bitmap.width - x)
            val ch = ((normBottom - normTop) * bitmap.height).toInt().coerceIn(1, bitmap.height - y)
            if (cw < 8 || ch < 8) return null

            return Bitmap.createBitmap(bitmap, x, y, cw, ch)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawBitmap(bitmap, null, imageRect, null)

            // Dim outside selection
            canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, selRect.top, dimPaint)
            canvas.drawRect(imageRect.left, selRect.bottom, imageRect.right, imageRect.bottom, dimPaint)
            canvas.drawRect(imageRect.left, selRect.top, selRect.left, selRect.bottom, dimPaint)
            canvas.drawRect(selRect.right, selRect.top, imageRect.right, selRect.bottom, dimPaint)

            canvas.drawRect(selRect, borderPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val x = event.x.coerceIn(imageRect.left, imageRect.right)
            val y = event.y.coerceIn(imageRect.top, imageRect.bottom)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = x
                    dragStartY = y
                    hasCustomSelection = true
                    selRect.set(x, y, x, y)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    selRect.set(
                        min(dragStartX, x),
                        min(dragStartY, y),
                        max(dragStartX, x),
                        max(dragStartY, y)
                    )
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (selRect.width() < 24f || selRect.height() < 24f) {
                        resetSelection()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
