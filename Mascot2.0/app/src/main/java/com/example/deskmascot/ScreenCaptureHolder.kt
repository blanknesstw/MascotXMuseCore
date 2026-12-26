package com.example.deskmascot

import android.graphics.Bitmap

/** 僅在記憶體中暫存截圖（不寫入檔案或相簿）。 */
object ScreenCaptureHolder {

    @Volatile
    private var pendingBitmap: Bitmap? = null

    fun setPending(bitmap: Bitmap) {
        pendingBitmap = bitmap
    }

    fun consumePending(): Bitmap? {
        val bmp = pendingBitmap
        pendingBitmap = null
        return bmp
    }

    fun peekPending(): Bitmap? = pendingBitmap

    fun clear() {
        pendingBitmap = null
    }
}
