package com.example.deskmascot

import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import java.io.File

/**
 * 圖片解碼：同時支援 GIF / PNG / WebP / JPG。
 * 動畫圖（GIF、動態 WebP）會回傳 AnimatedImageDrawable，需要自己呼叫 start()。
 */
object MascotImages {

    private val ASSET_EXTENSIONS = listOf("gif", "png", "webp")

    /** 讀取 assets 裡的內建圖（mascot_idle.png 之類），依序找 gif → png → webp */
    fun loadAsset(context: Context, baseName: String, maxPx: Int, loop: Boolean): Drawable? {
        val assets = context.assets
        val files = assets.list("").orEmpty()
        val fileName = ASSET_EXTENSIONS.firstNotNullOfOrNull { ext ->
            files.firstOrNull { it.equals("$baseName.$ext", ignoreCase = true) }
        } ?: return null
        return decode(maxPx, loop) { ImageDecoder.createSource(assets, fileName) }
    }

    /** 讀取使用者匯入的圖片檔 */
    fun loadFile(file: File, maxPx: Int, loop: Boolean): Drawable? =
        decode(maxPx, loop) { ImageDecoder.createSource(file) }

    private fun decode(maxPx: Int, loop: Boolean, source: () -> ImageDecoder.Source): Drawable? {
        return try {
            val drawable = ImageDecoder.decodeDrawable(source()) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val longest = maxOf(w, h)
                if (longest > maxPx) {
                    val scale = maxPx.toFloat() / longest
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
            if (drawable is AnimatedImageDrawable) {
                drawable.repeatCount = if (loop) AnimatedImageDrawable.REPEAT_INFINITE else 0
            }
            drawable
        } catch (e: Exception) {
            Log.w("MascotImages", "圖片解碼失敗", e)
            null
        }
    }
}
