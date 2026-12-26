package com.example.deskmascot

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** 接收系統分享（文字或圖片）並呼叫 Gemini API 進行摘要、翻譯或自訂提問。 */
class ShareAskActivity : Activity() {

    companion object {
        const val EXTRA_FROM_SCREEN = "from_screen"
    }

    private var sharedText: String? = null
    private var sharedBitmap: Bitmap? = null
    private var lastAnswer: String = ""
    private var isRequesting = false

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var modelBadge: TextView
    private lateinit var keyWarningCard: LinearLayout
    private lateinit var textPreview: TextView
    private lateinit var imagePreview: ImageView
    private lateinit var customInput: EditText
    private lateinit var summarizeBtn: Button
    private lateinit var translateBtn: Button
    private lateinit var askBtn: Button
    private lateinit var statusText: TextView
    private lateinit var answerCard: LinearLayout
    private lateinit var answerText: TextView
    private lateinit var copyBtn: Button

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    private fun lp(w: Int, h: Int, top: Int = 0, end: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply {
            topMargin = top
            marginEnd = end
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        UiStyle.applyWindowTheme(this)
        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshConfigBanner()
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        sharedBitmap = null
        super.onDestroy()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(32))
        }

        // Top bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val closeBtn = UiStyle.rippleButton(this, "關閉") { finish() }.apply {
            minHeight = dp(38)
            textSize = 13f
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        topBar.addView(closeBtn, lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, end = dp(10)))
        topBar.addView(TextView(this).apply {
            text = "看內容問 AI"
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(UiStyle.TEXT_PRIMARY)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        modelBadge = UiStyle.pillBadge(this, AiConfig.selectedModelLabel(this), UiStyle.PRIMARY_SOFT, Color.parseColor("#C2185B"))
        topBar.addView(modelBadge)
        root.addView(topBar)

        // Missing Muse Core connection warning card
        keyWarningCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = UiStyle.roundedBg(this@ShareAskActivity, Color.parseColor("#FFF3E0"), Color.parseColor("#FFB74D"), radiusDp = 16)
            visibility = View.GONE
        }
        keyWarningCard.addView(TextView(this).apply {
            text = "尚未設定 Muse Core 連線資訊（API 金鑰統一放在電腦端 .env）。請先到首頁設定伺服器網址與 MUSE_API_TOKEN。"
            textSize = 13f
            setTextColor(Color.parseColor("#E65100"))
        })
        keyWarningCard.addView(UiStyle.rippleButton(this, "前往首頁設定連線", softAccent = true) {
            startActivity(Intent(this, MainActivity::class.java))
        }, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(8)))
        root.addView(keyWarningCard, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(12)))

        // Preview card
        val previewCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = UiStyle.roundedBg(this@ShareAskActivity, UiStyle.CARD_BG, UiStyle.BORDER, radiusDp = 18)
        }
        previewCard.addView(TextView(this).apply {
            text = "分享內容預覽"
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(UiStyle.TEXT_SECONDARY)
        })
        textPreview = TextView(this).apply {
            textSize = 14f
            setTextColor(UiStyle.TEXT_PRIMARY)
            setTextIsSelectable(true)
            maxLines = 12
            visibility = View.GONE
        }
        previewCard.addView(textPreview, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(8)))

        imagePreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            maxHeight = dp(240)
            visibility = View.GONE
        }
        previewCard.addView(imagePreview, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(8)))
        root.addView(previewCard, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(14)))

        // Quick actions
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        summarizeBtn = UiStyle.rippleButton(this, "摘要", softAccent = true) {
            askGemini("請用繁體中文簡潔摘要這份內容的重點：")
        }
        translateBtn = UiStyle.rippleButton(this, "翻譯成繁體中文", softAccent = true) {
            askGemini("請將這份內容自然流暢地翻譯成繁體中文：")
        }
        quickRow.addView(summarizeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        quickRow.addView(translateBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(quickRow, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(12)))

        // Custom question
        val askRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        customInput = EditText(this).apply {
            hint = "輸入自訂問題…"
            textSize = 14f
            setTextColor(UiStyle.TEXT_PRIMARY)
            setHintTextColor(UiStyle.TEXT_SECONDARY)
            background = UiStyle.roundedBg(this@ShareAskActivity, UiStyle.CARD_BG, UiStyle.BORDER, radiusDp = 14)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            maxLines = 3
        }
        askBtn = UiStyle.rippleButton(this, "提問", primary = true) {
            val q = customInput.text.toString().trim()
            if (q.isEmpty()) {
                Toast.makeText(this, "請先輸入問題", Toast.LENGTH_SHORT).show()
                return@rippleButton
            }
            askGemini(q)
        }.apply {
            minHeight = dp(44)
        }
        askRow.addView(customInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        askRow.addView(askBtn)
        root.addView(askRow, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        // Status text
        statusText = TextView(this).apply {
            textSize = 13f
            setTextColor(UiStyle.TEXT_SECONDARY)
            visibility = View.GONE
        }
        root.addView(statusText, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        // Answer card
        answerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = UiStyle.roundedBg(this@ShareAskActivity, UiStyle.CARD_BG, UiStyle.BORDER, radiusDp = 18)
            visibility = View.GONE
        }
        val answerHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@ShareAskActivity).apply {
                text = "AI 回答"
                textSize = 14f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(UiStyle.TEXT_PRIMARY)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        copyBtn = UiStyle.rippleButton(this, "複製回答") {
            if (lastAnswer.isNotEmpty()) {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("DeskMascot AI 回答", lastAnswer))
                Toast.makeText(this, "已複製回答", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            minHeight = dp(34)
            textSize = 12f
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        answerHeader.addView(copyBtn)
        answerCard.addView(answerHeader)

        answerText = TextView(this).apply {
            textSize = 14f
            setTextColor(UiStyle.TEXT_PRIMARY)
            setTextIsSelectable(true)
        }
        answerCard.addView(answerText, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(8)))
        root.addView(answerCard, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(14)))

        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiStyle.BG)
            isFillViewport = true
            addView(root)
        }
        setContentView(scroll)
    }

    private fun refreshConfigBanner() {
        modelBadge.text = AiConfig.selectedModelLabel(this)
        keyWarningCard.visibility = if (MuseConfig.isConfigured(this)) View.GONE else View.VISIBLE
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) {
            showErrorStatus("未收到有效的內容。")
            return
        }

        sharedText = null
        sharedBitmap = null
        textPreview.visibility = View.GONE
        imagePreview.visibility = View.GONE
        answerCard.visibility = View.GONE
        statusText.visibility = View.GONE

        if (intent.getBooleanExtra(EXTRA_FROM_SCREEN, false)) {
            val bmp = ScreenCaptureHolder.consumePending()
            if (bmp == null) {
                showErrorStatus("找不到截圖內容，請重新截圖。")
            } else {
                sharedBitmap = bmp
                imagePreview.setImageBitmap(bmp)
                imagePreview.visibility = View.VISIBLE
            }
            return
        }

        if (intent.action != Intent.ACTION_SEND) {
            showErrorStatus("未收到有效的分享內容。")
            return
        }

        val type = intent.type.orEmpty()

        when {
            type.startsWith("text/") -> {
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
                val body = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                val combined = listOf(subject, body).filter { it.isNotEmpty() }.joinToString("\n\n")
                if (combined.isEmpty()) {
                    showErrorStatus("分享的文字內容是空的。")
                    return
                }
                sharedText = combined
                textPreview.text = combined
                textPreview.visibility = View.VISIBLE
            }
            type.startsWith("image/") -> {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri == null) {
                    showErrorStatus("無法讀取分享的圖片路徑。")
                    return
                }
                statusText.text = "正在載入圖片預覽…"
                statusText.setTextColor(UiStyle.TEXT_SECONDARY)
                statusText.visibility = View.VISIBLE
                ioExecutor.execute {
                    val bmp = decodeScaledBitmap(uri, maxSide = 1600)
                    mainHandler.post {
                        if (bmp == null) {
                            showErrorStatus("圖片讀取失敗，請確認檔案格式或權限。")
                        } else {
                            sharedBitmap = bmp
                            imagePreview.setImageBitmap(bmp)
                            imagePreview.visibility = View.VISIBLE
                            statusText.visibility = View.GONE
                        }
                    }
                }
            }
            else -> showErrorStatus("目前僅支援分享文字（text/plain）與圖片（image/*）。")
        }
    }

    private fun decodeScaledBitmap(uri: Uri, maxSide: Int): Bitmap? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                val source = ImageDecoder.createSource(contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    val longest = maxOf(w, h)
                    if (longest > maxSide) {
                        val ratio = maxSide.toFloat() / longest
                        decoder.setTargetSize((w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1))
                    }
                    decoder.isMutableRequired = false
                }
            } else {
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            }
        }.getOrNull()
    }

    private fun askGemini(instruction: String) {
        if (isRequesting) return
        if (!MuseConfig.isConfigured(this)) {
            refreshConfigBanner()
            Toast.makeText(this, "請先到首頁設定 Muse Core 連線", Toast.LENGTH_LONG).show()
            return
        }
        if (sharedText == null && sharedBitmap == null) {
            showErrorStatus("目前沒有可提問的分享內容。")
            return
        }

        val modelOverride = AiConfig.selectedModel(this)
        val fullPrompt = if (sharedText != null) {
            "$instruction\n\n---\n${sharedText}"
        } else {
            instruction
        }
        val bmp = sharedBitmap

        setLoading(true)
        ioExecutor.execute {
            val result = GeminiApiClient.ask(this, fullPrompt, modelOverride, bmp)
            mainHandler.post {
                setLoading(false)
                when (result) {
                    is GeminiApiClient.Result.Success -> {
                        lastAnswer = result.text
                        answerText.text = result.text
                        answerCard.visibility = View.VISIBLE
                        statusText.visibility = View.GONE
                        sendAnswerToMascotBubble(result.text)
                    }
                    is GeminiApiClient.Result.Error -> {
                        showErrorStatus(result.message)
                    }
                }
            }
        }
    }

    private fun sendAnswerToMascotBubble(answer: String) {
        if (MascotService.running && !MascotService.hidden) {
            startService(
                Intent(this, MascotService::class.java)
                    .setAction(MascotService.ACTION_SHOW_BUBBLE)
                    .putExtra(MascotService.EXTRA_BUBBLE_TEXT, answer)
            )
        }
    }

    private fun setLoading(loading: Boolean) {
        isRequesting = loading
        summarizeBtn.isEnabled = !loading
        translateBtn.isEnabled = !loading
        askBtn.isEnabled = !loading
        if (loading) {
            statusText.text = "AI 思考中…"
            statusText.setTextColor(UiStyle.TEXT_SECONDARY)
            statusText.visibility = View.VISIBLE
        }
    }

    private fun showErrorStatus(msg: String) {
        statusText.text = msg
        statusText.setTextColor(Color.parseColor("#C62828"))
        statusText.visibility = View.VISIBLE
    }
}
