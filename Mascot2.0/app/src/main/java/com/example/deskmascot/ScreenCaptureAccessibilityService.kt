package com.example.deskmascot

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent

/**
 * 僅用於在「看畫面」或「選文字」觸發時呼叫 takeScreenshot()（Android 11+）。
 * 不讀取畫面節點、不監聽輸入、不進行自動操作。
 */
class ScreenCaptureAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ScreenCaptureAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 不讀取畫面節點、不監聽輸入
    }

    override fun onInterrupt() {
        // 不進行任何操作
    }

    fun captureScreen(callback: (Bitmap?, String?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(null, "無障礙截圖功能需要 Android 11（API 30）以上版本。")
            return
        }
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val buffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        try {
                            val hwBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                            if (hwBitmap == null) {
                                callback(null, "截圖轉換失敗，請再試一次。")
                                return
                            }
                            val softBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            hwBitmap.recycle()
                            if (softBitmap == null) {
                                callback(null, "截圖複製到記憶體失敗，請再試一次。")
                            } else {
                                callback(softBitmap, null)
                            }
                        } catch (e: Exception) {
                            callback(null, "截圖處理失敗：${e.message ?: "未知錯誤"}")
                        } finally {
                            buffer.close()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        val msg = when (errorCode) {
                            ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
                                "截圖太頻繁，請稍等 1 秒後再試。"
                            ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                                "目前畫面受到系統安全保護（例如密碼或銀行頁面），無法截圖。"
                            ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
                                "無障礙截圖權限未生效，請在系統設定重新開啟「桌娘截圖服務」。"
                            else -> "截圖失敗（錯誤碼：$errorCode），請再試一次。"
                        }
                        callback(null, msg)
                    }
                }
            )
        } catch (e: Exception) {
            callback(null, "截圖發生錯誤：${e.message ?: "未知錯誤"}")
        }
    }
}
