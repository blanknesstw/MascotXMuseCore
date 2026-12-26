package com.example.deskmascot

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

/** 動作與外觀設定：為每種動作匯入 GIF / PNG，並調整角色大小 */
class SettingsActivity : Activity() {

    private companion object {
        const val REQ_BASE = 100
        const val THUMB_DP = 84
    }

    private lateinit var content: LinearLayout
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val thumbDrawables = mutableListOf<AnimatedImageDrawable>()
    private var renderGeneration = 0

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    private fun lp(w: Int, h: Int, top: Int = 0, end: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply {
            topMargin = top
            marginEnd = end
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(36))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiStyle.BG)
            isFillViewport = true
            addView(content)
        }
        setContentView(scroll)
        UiStyle.applyWindowTheme(this)
        render()
    }

    override fun onDestroy() {
        stopThumbAnimations()
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun stopThumbAnimations() {
        for (d in thumbDrawables) {
            d.stop()
        }
        thumbDrawables.clear()
    }

    private fun render() {
        renderGeneration++
        stopThumbAnimations()
        content.removeAllViews()

        // 頂部導覽列
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = UiStyle.rippleButton(this, "← 返回") { finish() }.apply {
            minHeight = dp(40)
            textSize = 14f
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }
        topBar.addView(backBtn, lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, end = dp(12)))
        topBar.addView(TextView(this).apply {
            text = "動作與外觀設定"
            textSize = 21f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(UiStyle.TEXT_PRIMARY)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(topBar)

        content.addView(TextView(this).apply {
            text = "支援 GIF、PNG、動態 WebP 與 JPG，建議使用透明背景。調整後會立刻套用到桌娘。"
            textSize = 13f
            setTextColor(UiStyle.TEXT_SECONDARY)
        }, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        content.addView(buildAiConfigCard(),
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(16)))

        content.addView(buildSizeCard(),
            lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(12)))

        for (action in MascotAction.values()) {
            content.addView(buildActionCard(action),
                lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(12)))
        }
    }

    // ---------- AI 模型設定 ----------

    private fun buildAiConfigCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = UiStyle.roundedBg(this@SettingsActivity, UiStyle.CARD_BG, UiStyle.BORDER, radiusDp = 18)
        }

        val connOk = MuseConfig.isConfigured(this)
        val statusBadge = UiStyle.pillBadge(
            this,
            if (connOk) "已設定 Muse Core" else "未設定連線",
            if (connOk) UiStyle.PRIMARY_SOFT else UiStyle.NEUTRAL_BG,
            if (connOk) Color.parseColor("#C2185B") else UiStyle.TEXT_SECONDARY
        )

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@SettingsActivity).apply {
                text = "AI 模型設定"
                textSize = 16f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(UiStyle.TEXT_PRIMARY)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(statusBadge)
        }
        card.addView(header)

        card.addView(TextView(this).apply {
            text = "Gemini API 金鑰由電腦端 Muse Core 的 .env 統一管理，手機端不儲存金鑰。"
            textSize = 12f
            setTextColor(UiStyle.TEXT_SECONDARY)
        }, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(6)))

        card.addView(TextView(this).apply {
            text = "「看內容問 AI」預設模型"
            textSize = 12f
            setTextColor(UiStyle.TEXT_SECONDARY)
        }, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        val models = AiConfig.AVAILABLE_MODELS
        val labels = AiConfig.MODEL_LABELS
        val modelSpinner = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                labels
            )
            val savedModel = AiConfig.selectedModel(this@SettingsActivity)
            val idx = models.indexOf(savedModel).takeIf { it >= 0 } ?: 0
            setSelection(idx)
        }
        card.addView(modelSpinner, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(4)))

        val saveBtn = UiStyle.rippleButton(this, "儲存模型設定", primary = true) {
            val selectedModel = models[modelSpinner.selectedItemPosition]
            AiConfig.saveModel(this, selectedModel)
            Toast.makeText(this, "已儲存：${AiConfig.selectedModelLabel(this)}", Toast.LENGTH_SHORT).show()
        }.apply {
            minHeight = dp(38)
            textSize = 13f
        }
        card.addView(saveBtn, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))

        return card
    }

    // ---------- 大小 ----------

    private fun buildSizeCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = UiStyle.roundedBg(this@SettingsActivity, UiStyle.CARD_BG, UiStyle.BORDER, radiusDp = 18)
        }
        val current = MascotStore.sizeDp(this)
        val sizeBadge = UiStyle.pillBadge(this, "$current dp", UiStyle.PRIMARY_SOFT, Color.parseColor("#C2185B"))

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@SettingsActivity).apply {
                text = "角色大小"
                textSize = 16f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(UiStyle.TEXT_PRIMARY)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(sizeBadge)
        }

        val range = MascotStore.MAX_SIZE_DP - MascotStore.MIN_SIZE_DP
        val bar = SeekBar(this).apply {
            max = range
            progress = current - MascotStore.MIN_SIZE_DP
            progressTintList = ColorStateList.valueOf(UiStyle.PRIMARY)
            thumbTintList = ColorStateList.valueOf(UiStyle.PRIMARY)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                    sizeBadge.text = "${progress + MascotStore.MIN_SIZE_DP} dp"
                }

                override fun onStartTrackingTouch(sb: SeekBar) {}

                override fun onStopTrackingTouch(sb: SeekBar) {
                    MascotStore.setSizeDp(this@SettingsActivity, sb.progress + MascotStore.MIN_SIZE_DP)
                    notifyService()
                }
            })
        }
        card.addView(header)
        card.addView(bar, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))
        return card
    }

    // ---------- 每種動作 ----------

    private fun buildActionCard(action: MascotAction): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = UiStyle.roundedBg(this@SettingsActivity, UiStyle.CARD_BG, UiStyle.BORDER, radiusDp = 18)
        }

        val files = MascotStore.files(this, action)
        val countText = when {
            !action.multiple -> if (files.isEmpty()) "預設" else "已自訂"
            files.isEmpty() -> "可多張 · 0 張"
            else -> "可多張 · ${files.size} 張"
        }
        val badge = UiStyle.pillBadge(
            this,
            countText,
            if (files.isNotEmpty()) UiStyle.PRIMARY_SOFT else UiStyle.NEUTRAL_BG,
            if (files.isNotEmpty()) Color.parseColor("#C2185B") else UiStyle.TEXT_SECONDARY
        )

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@SettingsActivity).apply {
                text = action.label
                textSize = 16f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(UiStyle.TEXT_PRIMARY)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(badge)
        }
        card.addView(header)

        card.addView(TextView(this).apply {
            text = action.description
            textSize = 12.5f
            setTextColor(UiStyle.TEXT_SECONDARY)
        }, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(4)))

        if (files.isEmpty()) {
            card.addView(TextView(this).apply {
                text = emptyHint(action)
                textSize = 12.5f
                setTextColor(UiStyle.TEXT_MUTED)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = UiStyle.roundedBg(this@SettingsActivity, UiStyle.CARD_TINT, radiusDp = 12)
            }, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))
        } else {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (f in files) {
                row.addView(buildThumb(f), lp(dp(THUMB_DP), dp(THUMB_DP), end = dp(8)))
            }
            card.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            }, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(12)))
            card.addView(TextView(this).apply {
                text = "點縮圖可預覽或暫停動畫，點右上角 ✕ 可刪除"
                textSize = 11.5f
                setTextColor(UiStyle.TEXT_MUTED)
            }, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(6)))
        }

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val addBtn = UiStyle.rippleButton(
            this,
            if (action.multiple) "＋ 新增圖片" else "選擇圖片",
            softAccent = true
        ) { pickImages(action) }.apply {
            minHeight = dp(42)
            textSize = 14f
        }
        buttons.addView(addBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        if (files.isNotEmpty()) {
            val clearBtn = UiStyle.rippleButton(
                this,
                if (action.defaultAsset != null) "還原預設" else "全部清除"
            ) {
                MascotStore.clear(this@SettingsActivity, action)
                notifyService()
                render()
            }.apply {
                minHeight = dp(42)
                textSize = 14f
            }
            buttons.addView(
                clearBtn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(8)
                }
            )
        }
        card.addView(buttons, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(12)))
        return card
    }

    private fun emptyHint(action: MascotAction): String = when {
        action == MascotAction.IDLE -> "目前使用內建預設圖"
        action == MascotAction.CLICK && !MascotStore.hasImages(this, MascotAction.IDLE) -> "目前使用內建預設圖"
        action == MascotAction.CLICK -> "尚未設定，點擊時只會跳一下和冒泡泡"
        else -> "尚未設定，不會有這個動作"
    }

    private fun buildThumb(file: File): View {
        val frame = FrameLayout(this)
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = UiStyle.roundedBg(this@SettingsActivity, UiStyle.CARD_TINT, UiStyle.BORDER, radiusDp = 12)
        }
        frame.addView(iv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val gen = renderGeneration
        val thumbPx = dp(THUMB_DP)
        ioExecutor.execute {
            val d = MascotImages.loadFile(file, thumbPx, loop = true)
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != renderGeneration) {
                    (d as? AnimatedImageDrawable)?.stop()
                    return@runOnUiThread
                }
                if (d != null) {
                    iv.setImageDrawable(d)
                    if (d is AnimatedImageDrawable) {
                        thumbDrawables.add(d)
                        iv.setOnClickListener {
                            if (d.isRunning) d.stop() else d.start()
                        }
                    }
                }
            }
        }

        val delete = TextView(this).apply {
            text = "✕"
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#B33E2F3A"))
            }
            setOnClickListener {
                MascotStore.remove(file)
                notifyService()
                render()
            }
        }
        frame.addView(delete, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(4)
            marginEnd = dp(4)
        })
        return frame
    }

    // ---------- 匯入圖片 ----------

    private fun pickImages(action: MascotAction) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            if (action.multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, REQ_BASE + action.ordinal)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        val action = MascotAction.values().getOrNull(requestCode - REQ_BASE) ?: return

        val uris = mutableListOf<Uri>()
        data.clipData?.let { cd ->
            for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri)
        }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return

        val targets = if (action.multiple) uris else uris.take(1)
        val appContext = applicationContext
        ioExecutor.execute {
            var ok = 0
            for (u in targets) {
                if (MascotStore.add(appContext, action, u)) ok++
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val failed = targets.size - ok
                val msg = when {
                    failed == 0 -> "已新增 $ok 張圖片"
                    ok == 0 -> "匯入失敗：請確認是 GIF / PNG / WebP / JPG，且檔案小於 25 MB"
                    else -> "已新增 $ok 張，$failed 張失敗"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                if (ok > 0) notifyService()
                render()
            }
        }
    }

    /** 桌娘正在執行時，通知它重新載入設定 */
    private fun notifyService() {
        if (MascotService.running) {
            startService(
                Intent(this, MascotService::class.java).setAction(MascotService.ACTION_RELOAD)
            )
        }
    }
}
