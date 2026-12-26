package com.example.deskmascot

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var preview: ImageView
    private lateinit var permBadge: TextView
    private lateinit var serviceBadge: TextView
    private lateinit var permHint: TextView
    private lateinit var primaryBtn: Button
    private lateinit var hideBtn: Button
    private lateinit var permBtn: Button

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    private fun lp(w: Int, h: Int, top: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = top }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }

        // 角色預覽框
        val avatarFrame = FrameLayout(this).apply {
            background = UiStyle.roundedBg(this@MainActivity, UiStyle.CARD_BG, UiStyle.BORDER, radiusDp = 28)
            elevation = dp(4).toFloat()
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        avatarFrame.addView(
            preview,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        root.addView(avatarFrame, lp(dp(156), dp(156), top = dp(8)))

        // 標題與副標題
        root.addView(TextView(this).apply {
            text = "桌娘 DeskMascot"
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(UiStyle.TEXT_PRIMARY)
            gravity = Gravity.CENTER
        }, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(16)))

        root.addView(TextView(this).apply {
            text = "浮在所有 App 上方的可愛桌面小夥伴"
            textSize = 13f
            setTextColor(UiStyle.TEXT_SECONDARY)
            gravity = Gravity.CENTER
        }, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(4)))

        // 狀態卡片
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.roundedBg(this@MainActivity, UiStyle.CARD_BG, UiStyle.BORDER, radiusDp = 18)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        permBadge = UiStyle.pillBadge(this, "", UiStyle.NEUTRAL_BG, UiStyle.TEXT_SECONDARY)
        serviceBadge = UiStyle.pillBadge(this, "", UiStyle.NEUTRAL_BG, UiStyle.TEXT_SECONDARY)

        statusCard.addView(buildStatusRow("懸浮視窗權限", permBadge))
        statusCard.addView(buildStatusRow("桌娘目前狀態", serviceBadge),
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        permHint = TextView(this).apply {
            textSize = 12f
            setTextColor(UiStyle.TEXT_SECONDARY)
        }
        statusCard.addView(permHint,
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        root.addView(statusCard,
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(20)))

        // 操作按鈕區
        permBtn = UiStyle.rippleButton(this, "1. 授權「顯示在其他應用程式上層」", softAccent = true) {
            openOverlaySettings()
        }
        root.addView(permBtn,
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(16)))

        primaryBtn = UiStyle.rippleButton(this, "啟動桌娘", primary = true) {
            if (MascotService.running) {
                stopService(Intent(this, MascotService::class.java))
                root.postDelayed({ updateStatus() }, 120)
            } else {
                startMascot()
            }
        }
        root.addView(primaryBtn,
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        hideBtn = UiStyle.rippleButton(this, "暫時隱藏桌娘（看影片省電用）") {
            startService(Intent(this, MascotService::class.java).setAction(MascotService.ACTION_TOGGLE_HIDE))
            root.postDelayed({ updateStatus() }, 120)
        }
        root.addView(hideBtn,
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        val settingsBtn = UiStyle.rippleButton(this, "動作與外觀設定") {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        root.addView(settingsBtn,
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        val museConnBtn = UiStyle.rippleButton(this, "Muse AI 助理連線設定") {
            showMuseConfigDialog()
        }
        root.addView(museConnBtn,
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        val chatBtn = UiStyle.rippleButton(this, "開啟 Muse 對話", softAccent = true) {
            startActivity(Intent(this, ChatActivity::class.java))
        }
        root.addView(chatBtn,
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiStyle.BG)
            isFillViewport = true
            addView(root)
        }
        setContentView(scroll)
        UiStyle.applyWindowTheme(this)
    }

    private fun buildStatusRow(label: String, badge: TextView): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 14f
                setTextColor(UiStyle.TEXT_PRIMARY)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(badge)
        }

    override fun onResume() {
        super.onResume()
        updateStatus()
        refreshPreview()
    }

    override fun onPause() {
        super.onPause()
        (preview.drawable as? AnimatedImageDrawable)?.stop()
    }

    /** 顯示目前設定的待機圖（從設定畫面回來時會更新） */
    private fun refreshPreview() {
        (preview.drawable as? AnimatedImageDrawable)?.stop()
        val d = MascotStore.loadRandom(this, MascotAction.IDLE, dp(160), loop = true)
        preview.setImageDrawable(d)
        (d as? Animatable)?.start()
    }

    private fun updateStatus() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val isRunning = MascotService.running
        val isHidden = MascotService.hidden

        if (hasOverlay) {
            permBadge.text = "已授權"
            permBadge.setTextColor(UiStyle.OK_TEXT)
            permBadge.background = UiStyle.roundedBg(this, UiStyle.OK_BG, radiusDp = 20)
            permBtn.visibility = View.GONE
        } else {
            permBadge.text = "尚未授權"
            permBadge.setTextColor(UiStyle.WARN_TEXT)
            permBadge.background = UiStyle.roundedBg(this, UiStyle.WARN_BG, radiusDp = 20)
            permBtn.visibility = View.VISIBLE
        }

        when {
            isRunning && isHidden -> {
                serviceBadge.text = "暫時隱藏中"
                serviceBadge.setTextColor(UiStyle.WARN_TEXT)
                serviceBadge.background = UiStyle.roundedBg(this, UiStyle.WARN_BG, radiusDp = 20)
                primaryBtn.text = "關閉桌娘"
                hideBtn.visibility = View.VISIBLE
                hideBtn.text = "恢復顯示桌娘"
            }
            isRunning -> {
                serviceBadge.text = "陪伴中"
                serviceBadge.setTextColor(UiStyle.OK_TEXT)
                serviceBadge.background = UiStyle.roundedBg(this, UiStyle.OK_BG, radiusDp = 20)
                primaryBtn.text = "關閉桌娘"
                hideBtn.visibility = View.VISIBLE
                hideBtn.text = "暫時隱藏桌娘（看影片省電用）"
            }
            else -> {
                serviceBadge.text = "未啟動"
                serviceBadge.setTextColor(UiStyle.TEXT_SECONDARY)
                serviceBadge.background = UiStyle.roundedBg(this, UiStyle.NEUTRAL_BG, radiusDp = 20)
                primaryBtn.text = "啟動桌娘"
                hideBtn.visibility = View.GONE
            }
        }

        permHint.text = when {
            !hasOverlay -> "請先授權「顯示在其他應用程式上層」，桌娘才能出現在畫面上。"
            isRunning && isHidden -> "桌娘目前隱藏中（不佔用螢幕合成資源），可隨時恢復顯示。"
            isRunning -> "小提示：看 Reels 或玩遊戲覺得卡頓時，可從通知列或上方按鈕暫時隱藏。"
            else -> "權限已就緒！點「啟動桌娘」即可讓她出現在螢幕上。"
        }
    }

    private fun openOverlaySettings() {
        startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
        )
    }

    private fun startMascot() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "請先授權懸浮視窗權限", Toast.LENGTH_SHORT).show()
            openOverlaySettings()
            return
        }
        // Android 13+ 需要通知權限，前景服務的通知才看得到（沒授權也不影響桌娘運作）
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        startForegroundService(Intent(this, MascotService::class.java))
        Toast.makeText(this, "桌娘出現囉～", Toast.LENGTH_SHORT).show()
        primaryBtn.postDelayed({ updateStatus() }, 150)
    }

    private fun showMuseConfigDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val urlInput = android.widget.EditText(this).apply {
            hint = "ws://127.0.0.1:8000/ws"
            setText(MuseConfig.serverUrl(this@MainActivity))
            setSingleLine()
        }
        val tokenInput = android.widget.EditText(this).apply {
            hint = "MUSE_API_TOKEN"
            setText(MuseConfig.apiToken(this@MainActivity))
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val providerLabels = listOf("預設（由後端決定）", "Gemini", "Ollama（本地）")
        val providerValues = listOf("", "gemini", "ollama")
        val providerSpinner = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                providerLabels
            )
            val saved = MuseConfig.provider(this@MainActivity)
            val idx = providerValues.indexOf(saved).takeIf { it >= 0 } ?: 0
            setSelection(idx)
        }

        box.addView(TextView(this).apply { text = "伺服器 WebSocket 網址"; textSize = 12f; setTextColor(UiStyle.TEXT_SECONDARY) })
        box.addView(urlInput)
        box.addView(TextView(this).apply { text = "連線 Token（MUSE_API_TOKEN）"; textSize = 12f; setTextColor(UiStyle.TEXT_SECONDARY); setPadding(0, dp(10), 0, 0) })
        box.addView(tokenInput)
        box.addView(TextView(this).apply { text = "選擇 Provider"; textSize = 12f; setTextColor(UiStyle.TEXT_SECONDARY); setPadding(0, dp(10), 0, 0) })
        box.addView(providerSpinner)

        android.app.AlertDialog.Builder(this)
            .setTitle("Muse Core 連線設定")
            .setView(box)
            .setPositiveButton("儲存並連線") { _, _ ->
                val selectedProvider = providerValues[providerSpinner.selectedItemPosition]
                MuseConfig.save(
                    this,
                    urlInput.text.toString(),
                    tokenInput.text.toString(),
                    selectedProvider
                )
                MuseClient.connect(this)
                Toast.makeText(this, "已儲存，正在嘗試連線…", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
