package com.example.deskmascot

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import java.util.concurrent.atomic.AtomicInteger

/** 裝置端 OCR（支援中文、日文、英文）。 */
object OnDeviceOcr {

    private val kanaRegex = Regex("[\\u3040-\\u30FF]")

    fun recognize(bitmap: Bitmap, callback: (text: String?, error: String?) -> Unit) {
        val image = InputImage.fromBitmap(bitmap, 0)
        val zhClient = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        val jaClient = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())

        val remaining = AtomicInteger(2)
        var zhText = ""
        var jaText = ""
        var firstError: String? = null
        val lock = Any()

        fun finishOne() {
            if (remaining.decrementAndGet() != 0) return
            runCatching { zhClient.close() }
            runCatching { jaClient.close() }

            val picked = when {
                jaText.isNotEmpty() && kanaRegex.containsMatchIn(jaText) -> jaText
                zhText.isNotEmpty() -> zhText
                jaText.isNotEmpty() -> jaText
                else -> ""
            }
            if (picked.isNotBlank()) {
                callback(picked.trim(), null)
            } else if (firstError != null) {
                callback(null, "文字辨識失敗：$firstError")
            } else {
                callback(null, "在選取範圍內辨識不到文字，請重新框選更清楚的區域。")
            }
        }

        zhClient.process(image)
            .addOnSuccessListener { result ->
                synchronized(lock) { zhText = result.text.trim() }
                finishOne()
            }
            .addOnFailureListener { e ->
                synchronized(lock) { if (firstError == null) firstError = e.message }
                finishOne()
            }

        jaClient.process(image)
            .addOnSuccessListener { result ->
                synchronized(lock) { jaText = result.text.trim() }
                finishOne()
            }
            .addOnFailureListener { e ->
                synchronized(lock) { if (firstError == null) firstError = e.message }
                finishOne()
            }
    }
}
