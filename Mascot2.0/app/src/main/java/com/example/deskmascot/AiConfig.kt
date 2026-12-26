package com.example.deskmascot

import android.content.Context

/** 「看內容問 AI」的預設模型偏好（Gemini API 金鑰由 Muse Core 的 .env 統一管理，不儲存在手機端）。 */
object AiConfig {

    private const val PREFS = "ai_config"
    private const val KEY_MODEL = "gemini_model"

    /** 空字串代表由 Muse Core 的 .env（GEMINI_MODEL）決定。 */
    val AVAILABLE_MODELS = listOf(
        "",
        "gemini-3.5-flash-lite",
        "gemini-2.5-flash",
        "gemini-2.5-pro"
    )

    val MODEL_LABELS = listOf(
        "預設（由 Muse Core .env 決定）",
        "gemini-3.5-flash-lite",
        "gemini-2.5-flash",
        "gemini-2.5-pro"
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun selectedModel(context: Context): String =
        prefs(context).getString(KEY_MODEL, "")?.trim().orEmpty()

    fun selectedModelLabel(context: Context): String {
        val m = selectedModel(context)
        return if (m.isEmpty()) "Muse Core 預設" else m
    }

    fun saveModel(context: Context, model: String) {
        prefs(context).edit()
            .putString(KEY_MODEL, model.trim())
            .apply()
    }
}
