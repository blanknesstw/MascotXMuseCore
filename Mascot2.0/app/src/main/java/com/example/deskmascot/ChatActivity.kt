package com.example.deskmascot

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** 與 Muse Core 對話的視窗（串流回覆、狀態顯示、停止與 tool call 確認）。 */
class ChatActivity : Activity(), MuseClient.Listener {

    private lateinit var statusBadge: TextView
    private lateinit var modelLabel: TextView
    private lateinit var msgContainer: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var inputBox: EditText
    private lateinit var sendBtn: Button
    private lateinit var stopBtn: Button

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiStyle.BG)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        // Top header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = UiStyle.rippleButton(this, "←") { finish() }.apply {
            minHeight = dp(40)
            minWidth = dp(44)
            textSize = 15f
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        header.addView(backBtn)

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
        }
        titleCol.addView(TextView(this).apply {
            text = "Muse 助理"
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(UiStyle.TEXT_PRIMARY)
        })
        modelLabel = TextView(this).apply {
            text = "尚未連線"
            textSize = 11f
            setTextColor(UiStyle.TEXT_SECONDARY)
        }
        titleCol.addView(modelLabel)
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        statusBadge = UiStyle.pillBadge(this, "離線", UiStyle.NEUTRAL_BG, UiStyle.TEXT_SECONDARY)
        header.addView(statusBadge)

        val reconnectBtn = UiStyle.rippleButton(this, "重連") {
            MuseClient.connect(this)
        }.apply {
            minHeight = dp(36)
            textSize = 12f
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        header.addView(reconnectBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) })

        root.addView(header)

        // Messages list
        msgContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(10))
        }
        scrollView = ScrollView(this).apply {
            isFillViewport = true
            addView(msgContainer)
        }
        root.addView(
            scrollView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
        )

        // Input bar
        val inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyle.roundedBg(this@ChatActivity, UiStyle.CARD_BG, UiStyle.BORDER, radiusDp = 16)
            setPadding(dp(10), dp(6), dp(8), dp(6))
        }

        inputBox = EditText(this).apply {
            hint = "想跟 Muse 說什麼..."
            textSize = 15f
            setTextColor(UiStyle.TEXT_PRIMARY)
            setHintTextColor(UiStyle.TEXT_MUTED)
            background = null
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        inputBar.addView(inputBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        stopBtn = UiStyle.rippleButton(this, "停止", softAccent = true) {
            MuseClient.sendCancel()
        }.apply {
            minHeight = dp(40)
            textSize = 13f
            visibility = View.GONE
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        inputBar.addView(stopBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) })

        sendBtn = UiStyle.rippleButton(this, "送出", primary = true) {
            sendCurrentInput()
        }.apply {
            minHeight = dp(40)
            textSize = 14f
            setPadding(dp(14), dp(4), dp(14), dp(4))
        }
        inputBar.addView(sendBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) })

        root.addView(inputBar)
        setContentView(root)
        UiStyle.applyWindowTheme(this)
    }

    override fun onStart() {
        super.onStart()
        MuseClient.addListener(this)
        if (!MuseConfig.isConfigured(this)) {
            Toast.makeText(this, "請先在主畫面設定 Muse 伺服器網址與 Token", Toast.LENGTH_LONG).show()
        } else if (MuseClient.state == MuseClient.ConnectionState.DISCONNECTED) {
            MuseClient.connect(this)
        }
    }

    override fun onStop() {
        MuseClient.removeListener(this)
        super.onStop()
    }

    private fun sendCurrentInput() {
        val text = inputBox.text.toString().trim()
        if (text.isEmpty()) return
        if (!MuseClient.isConnected()) {
            Toast.makeText(this, "目前離線中，請先重連", Toast.LENGTH_SHORT).show()
            return
        }
        inputBox.setText("")
        MuseClient.sendUserMessage(this, text)
    }

    // ---------- MuseClient.Listener ----------

    override fun onStateChanged(
        state: MuseClient.ConnectionState,
        provider: String?,
        model: String?
    ) {
        val (label, bg, fg) = when (state) {
            MuseClient.ConnectionState.DISCONNECTED -> Triple("離線", UiStyle.NEUTRAL_BG, UiStyle.TEXT_SECONDARY)
            MuseClient.ConnectionState.CONNECTING -> Triple("連線中", UiStyle.WARN_BG, UiStyle.WARN_TEXT)
            MuseClient.ConnectionState.IDLE -> Triple("已連線", UiStyle.OK_BG, UiStyle.OK_TEXT)
            MuseClient.ConnectionState.THINKING -> Triple("思考中", UiStyle.WARN_BG, UiStyle.WARN_TEXT)
            MuseClient.ConnectionState.STREAMING -> Triple("回覆中", UiStyle.PRIMARY_SOFT, Color.parseColor("#C2185B"))
            MuseClient.ConnectionState.WAITING_TOOL -> Triple("等待操作", UiStyle.WARN_BG, UiStyle.WARN_TEXT)
        }
        statusBadge.text = label
        statusBadge.setTextColor(fg)
        statusBadge.background = UiStyle.roundedBg(this, bg, radiusDp = 20)

        modelLabel.text = when {
            provider != null && model != null -> "$provider / $model"
            provider != null -> provider
            else -> MuseConfig.serverUrl(this)
        }

        val busy = state == MuseClient.ConnectionState.THINKING ||
            state == MuseClient.ConnectionState.STREAMING ||
            state == MuseClient.ConnectionState.WAITING_TOOL
        stopBtn.visibility = if (busy) View.VISIBLE else View.GONE
        sendBtn.isEnabled = !busy
    }

    override fun onMessagesUpdated(messages: List<MuseClient.ChatEntry>) {
        msgContainer.removeAllViews()
        if (messages.isEmpty()) {
            msgContainer.addView(TextView(this).apply {
                text = "點下方的輸入框開始跟 Muse 對話吧～"
                textSize = 13f
                setTextColor(UiStyle.TEXT_MUTED)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(36), dp(16), dp(16))
            })
            return
        }

        for (entry in messages) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (entry.isUser) Gravity.END else Gravity.START
            }
            val bubble = TextView(this).apply {
                text = entry.text
                textSize = 15f
                setTextIsSelectable(true)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                maxWidth = (resources.displayMetrics.widthPixels * 0.78).toInt()
                when {
                    entry.isError -> {
                        setTextColor(UiStyle.WARN_TEXT)
                        background = UiStyle.roundedBg(this@ChatActivity, UiStyle.WARN_BG, radiusDp = 16)
                    }
                    entry.isUser -> {
                        setTextColor(Color.WHITE)
                        background = UiStyle.roundedBg(this@ChatActivity, UiStyle.PRIMARY, radiusDp = 16)
                    }
                    else -> {
                        setTextColor(UiStyle.TEXT_PRIMARY)
                        background = UiStyle.roundedBg(this@ChatActivity, UiStyle.CARD_BG, UiStyle.BORDER, radiusDp = 16)
                    }
                }
            }
            row.addView(bubble)
            msgContainer.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            )
        }
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
    }

    override fun onToolCall(call: MuseClient.PendingToolCall) {
        if (!call.requiresConfirmation) {
            val (ok, res) = MuseToolExecutor.execute(this, call)
            MuseClient.sendToolResult(call, ok, result = res)
            return
        }

        AlertDialog.Builder(this)
            .setTitle("允許執行工具嗎？")
            .setMessage("工具：${call.name}\n${call.description}\n參數：${call.arguments}")
            .setPositiveButton("允許") { _, _ ->
                val (ok, res) = MuseToolExecutor.execute(this, call)
                MuseClient.sendToolResult(
                    call,
                    ok,
                    result = if (ok) res else null,
                    error = if (ok) null else res.optString("error", "failed")
                )
            }
            .setNegativeButton("拒絕") { _, _ ->
                MuseClient.sendToolResult(call, false, error = "user_denied")
            }
            .setCancelable(false)
            .show()
    }

    override fun onError(code: String, message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
