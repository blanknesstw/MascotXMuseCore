package com.example.deskmascot

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 透過 Muse Core 後端（POST /ask）呼叫 Gemini API，金鑰僅存於桌機 .env。 */
object GeminiApiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    sealed class Result {
        data class Success(val text: String, val model: String) : Result()
        data class Error(val message: String) : Result()
    }

    fun ask(
        context: Context,
        prompt: String,
        modelOverride: String = "",
        image: Bitmap? = null
    ): Result {
        val wsUrl = MuseConfig.serverUrl(context)
        val token = MuseConfig.apiToken(context)
        if (wsUrl.isEmpty() || token.isEmpty()) {
            return Result.Error("尚未設定 Muse Core 連線，請先到首頁設定伺服器網址與 MUSE_API_TOKEN。")
        }

        val askUrl = buildAskUrl(wsUrl)
        val payload = JSONObject().apply {
            put("prompt", prompt)
            if (modelOverride.isNotBlank()) {
                put("model", modelOverride.trim())
            }
            if (image != null) {
                val jpegBytes = compressBitmap(image)
                put("image_base64", Base64.encodeToString(jpegBytes, Base64.NO_WRAP))
                put("image_mime_type", "image/jpeg")
            }
        }

        val request = try {
            Request.Builder()
                .url(askUrl)
                .addHeader("Authorization", "Bearer $token")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
        } catch (e: Exception) {
            return Result.Error("伺服器網址格式錯誤：${e.message}")
        }

        return try {
            client.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return Result.Error(formatHttpError(resp.code, body))
                }
                val json = JSONObject(body)
                val text = json.optString("text").trim()
                val usedModel = json.optString("model")
                if (text.isEmpty()) {
                    Result.Error("AI 沒有回傳內容，請稍後再試。")
                } else {
                    Result.Success(text, usedModel)
                }
            }
        } catch (e: IOException) {
            Result.Error("無法連線到 Muse Core（請確認桌機伺服器已啟動且網路互通）：${e.message ?: "連線失敗"}")
        } catch (e: Exception) {
            Result.Error("發生未預期錯誤：${e.message ?: "未知錯誤"}")
        }
    }

    private fun buildAskUrl(wsUrl: String): String {
        val httpBase = wsUrl.trim()
            .replaceFirst(Regex("^wss://", RegexOption.IGNORE_CASE), "https://")
            .replaceFirst(Regex("^ws://", RegexOption.IGNORE_CASE), "http://")
            .removeSuffix("/")
            .removeSuffix("/ws")
        return "$httpBase/ask"
    }

    private fun compressBitmap(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
        return out.toByteArray()
    }

    private fun formatHttpError(code: Int, body: String): String {
        val detail = runCatching {
            JSONObject(body).optString("detail").ifEmpty {
                JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
            }
        }.getOrDefault("")
        return when (code) {
            401, 403 -> "Muse Core Token 驗證失敗（$code），請確認首頁設定的 MUSE_API_TOKEN。"
            404 -> "找不到指定的模型或 /ask 端點（404），請確認 Muse Core 已重啟並更新。${if (detail.isNotEmpty()) "\n$detail" else ""}"
            429 -> "已達 Gemini API 速率或額度上限（429），請稍後再試。"
            else -> if (detail.isNotEmpty()) detail else "伺服器錯誤（HTTP $code）"
        }
    }
}
