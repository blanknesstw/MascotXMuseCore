package com.example.deskmascot

import android.content.Context

/** Muse Core 連線設定（保存在私有 SharedPreferences，不啟用系統備份）。 */
object MuseConfig {

    private const val PREFS = "muse_config"
    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_API_TOKEN = "api_token"
    private const val KEY_PROVIDER = "provider"
    private const val KEY_CONVERSATION_ID = "conversation_id"

    const val DEFAULT_SERVER_URL = "ws://127.0.0.1:8000/ws"
    const val DEFAULT_CONVERSATION_ID = "default"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun serverUrl(context: Context): String =
        prefs(context).getString(KEY_SERVER_URL, DEFAULT_SERVER_URL)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: DEFAULT_SERVER_URL

    fun apiToken(context: Context): String =
        prefs(context).getString(KEY_API_TOKEN, "")?.trim().orEmpty()

    /** 空字串代表使用後端預設 provider，也可指定 "gemini" 或 "ollama"。 */
    fun provider(context: Context): String =
        prefs(context).getString(KEY_PROVIDER, "")?.trim().orEmpty()

    fun conversationId(context: Context): String =
        prefs(context).getString(KEY_CONVERSATION_ID, DEFAULT_CONVERSATION_ID)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: DEFAULT_CONVERSATION_ID

    fun isConfigured(context: Context): Boolean =
        serverUrl(context).isNotEmpty() && apiToken(context).isNotEmpty()

    fun save(
        context: Context,
        serverUrl: String,
        apiToken: String,
        provider: String
    ) {
        prefs(context).edit()
            .putString(KEY_SERVER_URL, serverUrl.trim())
            .putString(KEY_API_TOKEN, apiToken.trim())
            .putString(KEY_PROVIDER, provider.trim().lowercase())
            .apply()
    }
}
