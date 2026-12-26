package com.example.deskmascot

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * 單例 WebSocket 用戶端，實作 docs/protocol.md v1 協議。
 * 所有 Listener 回呼都在 Main Thread 執行，方便直接更新 UI。
 */
object MuseClient {

    enum class ConnectionState {
        DISCONNECTED,
        CONNECTING,
        IDLE,
        THINKING,
        STREAMING,
        WAITING_TOOL
    }

    data class ChatEntry(
        val id: String,
        val isUser: Boolean,
        var text: String,
        val isError: Boolean = false
    )

    data class PendingToolCall(
        val conversationId: String,
        val turnId: String,
        val callId: String,
        val name: String,
        val arguments: JSONObject,
        val requiresConfirmation: Boolean,
        val description: String
    )

    interface Listener {
        fun onStateChanged(state: ConnectionState, provider: String?, model: String?)
        fun onMessagesUpdated(messages: List<ChatEntry>)
        fun onToolCall(call: PendingToolCall)
        fun onError(code: String, message: String)
    }

    private const val PROTOCOL_VERSION = 1

    private val mainHandler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val messages = mutableListOf<ChatEntry>()

    @Volatile
    var state: ConnectionState = ConnectionState.DISCONNECTED
        private set

    @Volatile
    var currentProvider: String? = null
        private set

    @Volatile
    var currentModel: String? = null
        private set

    private var webSocket: WebSocket? = null
    private var activeTurnId: String? = null
    private var streamingEntry: ChatEntry? = null
    private var activeConversationId: String = MuseConfig.DEFAULT_CONVERSATION_ID

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
        mainHandler.post {
            listener.onStateChanged(state, currentProvider, currentModel)
            listener.onMessagesUpdated(snapshotMessages())
        }
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun isConnected(): Boolean =
        state != ConnectionState.DISCONNECTED && state != ConnectionState.CONNECTING

    fun snapshotMessages(): List<ChatEntry> = synchronized(messages) {
        messages.map { it.copy() }
    }

    fun clearLocalMessages() {
        synchronized(messages) {
            messages.clear()
        }
        streamingEntry = null
        notifyMessages()
    }

    fun connect(context: Context) {
        val url = MuseConfig.serverUrl(context)
        val token = MuseConfig.apiToken(context)
        activeConversationId = MuseConfig.conversationId(context)

        if (url.isEmpty() || token.isEmpty()) {
            updateState(ConnectionState.DISCONNECTED)
            notifyError("auth_missing", "請先設定伺服器網址與 MUSE_API_TOKEN")
            return
        }

        disconnect()
        updateState(ConnectionState.CONNECTING)

        val request = try {
            Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $token")
                .build()
        } catch (e: Exception) {
            updateState(ConnectionState.DISCONNECTED)
            notifyError("invalid_url", "伺服器網址格式錯誤：${e.message}")
            return
        }

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                updateState(ConnectionState.IDLE)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleServerMessage(text)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (webSocket === ws) webSocket = null
                activeTurnId = null
                streamingEntry = null
                updateState(ConnectionState.DISCONNECTED)
                if (code == 4401) {
                    notifyError("auth_failed", "Token 驗證失敗，請檢查 MUSE_API_TOKEN")
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (webSocket === ws) webSocket = null
                activeTurnId = null
                streamingEntry = null
                updateState(ConnectionState.DISCONNECTED)
                notifyError("connection_failed", t.message ?: "連線失敗")
            }
        })
    }

    fun disconnect() {
        val old = webSocket
        webSocket = null
        activeTurnId = null
        streamingEntry = null
        old?.close(1000, "client_disconnect")
        updateState(ConnectionState.DISCONNECTED)
    }

    fun sendUserMessage(context: Context, text: String) {
        val ws = webSocket
        if (ws == null || !isConnected()) {
            notifyError("offline", "尚未連線到 Muse Core")
            return
        }

        val clean = text.trim()
        if (clean.isEmpty()) return

        val turnId = "turn_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val convId = MuseConfig.conversationId(context)
        activeConversationId = convId
        activeTurnId = turnId

        synchronized(messages) {
            messages.add(ChatEntry(id = UUID.randomUUID().toString(), isUser = true, text = clean))
        }
        streamingEntry = null
        notifyMessages()

        val payload = JSONObject().apply {
            put("type", "user_message")
            put("protocol_version", PROTOCOL_VERSION)
            put("conversation_id", convId)
            put("turn_id", turnId)
            put("text", clean)
            val provider = MuseConfig.provider(context)
            if (provider.isNotEmpty()) put("provider", provider)
            put(
                "client_tools",
                JSONArray().apply {
                    MuseToolExecutor.supportedTools.forEach { put(it) }
                }
            )
        }
        ws.send(payload.toString())
        updateState(ConnectionState.THINKING)
    }

    fun sendCancel() {
        val ws = webSocket ?: return
        val turnId = activeTurnId ?: return
        val payload = JSONObject().apply {
            put("type", "cancel")
            put("protocol_version", PROTOCOL_VERSION)
            put("conversation_id", activeConversationId)
            put("turn_id", turnId)
        }
        ws.send(payload.toString())
    }

    fun sendToolResult(
        call: PendingToolCall,
        ok: Boolean,
        result: JSONObject? = null,
        error: String? = null
    ) {
        val ws = webSocket ?: return
        val payload = JSONObject().apply {
            put("type", "tool_result")
            put("protocol_version", PROTOCOL_VERSION)
            put("conversation_id", call.conversationId)
            put("turn_id", call.turnId)
            put("call_id", call.callId)
            put("ok", ok)
            if (result != null) put("result", result)
            if (error != null) put("error", error)
        }
        ws.send(payload.toString())
    }

    private fun handleServerMessage(raw: String) {
        val json = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }

        when (json.optString("type")) {
            "status" -> {
                val p = json.optString("provider").takeIf { it.isNotEmpty() && it != "null" }
                val m = json.optString("model").takeIf { it.isNotEmpty() && it != "null" }
                if (p != null) currentProvider = p
                if (m != null) currentModel = m
                val next = when (json.optString("state")) {
                    "thinking" -> ConnectionState.THINKING
                    "streaming" -> ConnectionState.STREAMING
                    "waiting_tool" -> ConnectionState.WAITING_TOOL
                    else -> ConnectionState.IDLE
                }
                updateState(next)
            }

            "assistant_delta" -> {
                val delta = json.optString("delta")
                if (delta.isNotEmpty()) {
                    synchronized(messages) {
                        var entry = streamingEntry
                        if (entry == null) {
                            entry = ChatEntry(
                                id = UUID.randomUUID().toString(),
                                isUser = false,
                                text = delta
                            )
                            streamingEntry = entry
                            messages.add(entry)
                        } else {
                            entry.text += delta
                        }
                    }
                    notifyMessages()
                }
            }

            "assistant_done" -> {
                val fullText = json.optString("text")
                synchronized(messages) {
                    val entry = streamingEntry
                    if (entry != null) {
                        if (fullText.isNotEmpty()) entry.text = fullText
                    } else if (fullText.isNotEmpty()) {
                        messages.add(
                            ChatEntry(
                                id = UUID.randomUUID().toString(),
                                isUser = false,
                                text = fullText
                            )
                        )
                    }
                }
                streamingEntry = null
                activeTurnId = null
                notifyMessages()
            }

            "tool_call" -> {
                val call = PendingToolCall(
                    conversationId = json.optString("conversation_id", activeConversationId),
                    turnId = json.optString("turn_id", activeTurnId.orEmpty()),
                    callId = json.optString("call_id"),
                    name = json.optString("name"),
                    arguments = json.optJSONObject("arguments") ?: JSONObject(),
                    requiresConfirmation = json.optBoolean("requires_confirmation", true),
                    description = json.optString("description")
                )
                mainHandler.post {
                    listeners.forEach { it.onToolCall(call) }
                }
            }

            "error" -> {
                val code = json.optString("code", "error")
                val msg = json.optString("message", "發生未知錯誤")
                synchronized(messages) {
                    messages.add(
                        ChatEntry(
                            id = UUID.randomUUID().toString(),
                            isUser = false,
                            text = "錯誤：$msg",
                            isError = true
                        )
                    )
                }
                streamingEntry = null
                activeTurnId = null
                notifyMessages()
                notifyError(code, msg)
            }
        }
    }

    private fun updateState(next: ConnectionState) {
        state = next
        val p = currentProvider
        val m = currentModel
        mainHandler.post {
            listeners.forEach { it.onStateChanged(next, p, m) }
        }
    }

    private fun notifyMessages() {
        val snap = snapshotMessages()
        mainHandler.post {
            listeners.forEach { it.onMessagesUpdated(snap) }
        }
    }

    private fun notifyError(code: String, message: String) {
        mainHandler.post {
            listeners.forEach { it.onError(code, message) }
        }
    }
}
