package com.example.deskmascot

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

/** 引導使用者開啟無障礙截圖服務（以繁體中文說明用途與權限邊界）。 */
class AccessibilityGuideActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        AlertDialog.Builder(this)
            .setTitle("需要開啟「桌娘截圖服務」")
            .setMessage(
                "「看畫面」與「選文字」功能需要使用 Android 無障礙服務的截圖介面來擷取目前畫面。\n\n" +
                    "我們保證：\n" +
                    "• 只在您點擊這兩個功能時才截圖\n" +
                    "• 不讀取畫面節點、不監聽輸入、不進行自動操作\n" +
                    "• 截圖僅暫存於記憶體，不會儲存到相簿\n\n" +
                    "請在接下來的系統設定頁中，找到「桌娘」或「桌娘截圖服務」並開啟。"
            )
            .setPositiveButton("前往無障礙設定") { _, _ ->
                runCatching {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                finish()
            }
            .setNegativeButton("取消") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }
}
