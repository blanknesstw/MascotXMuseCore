package com.example.deskmascot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.BounceInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.EnumMap
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.random.Random

/**
 * 桌娘本體：前景服務 + WindowManager 懸浮視窗。
 * 各種動作的圖片由 MascotStore 提供（使用者在設定畫面匯入，GIF / PNG / WebP / JPG 皆可）：
 *   待機 / 被點擊 / 被拖曳 / 長按 / 閒置時的隨機動作
 */
class MascotService : Service() {

    companion object {
        const val ACTION_STOP = "com.example.deskmascot.STOP"
        const val ACTION_RELOAD = "com.example.deskmascot.RELOAD"
        const val ACTION_TOGGLE_HIDE = "com.example.deskmascot.TOGGLE_HIDE"
        const val ACTION_SHOW_BUBBLE = "com.example.deskmascot.SHOW_BUBBLE"
        const val EXTRA_BUBBLE_TEXT = "bubble_text"

        /** 設定畫面與首頁用來判斷桌娘狀態 */
        @Volatile
        var running = false

        @Volatile
        var hidden = false

        private const val CHANNEL_ID = "mascot"
        private const val NOTIF_ID = 1
        private const val PREFS = "mascot_prefs"
        private const val KEY_X = "x"
        private const val KEY_Y = "y"

        // 反應動作是靜態圖（PNG）時，多久換回待機圖（毫秒）
        private const val REACTION_MS = 1800L
        // 反應動作是 GIF 時，至少顯示多久才換回（避免很短的 GIF 讓泡泡一閃而過）
        private const val MIN_REACTION_MS = 1200L
        // 保險：不管如何，超過這個時間一定換回待機圖
        private const val MAX_REACTION_MS = 30_000L
        // 閒置時的隨機動作：每隔多久觸發一次（毫秒，在範圍內隨機）
        private const val RANDOM_MIN_MS = 15_000L
        private const val RANDOM_MAX_MS = 45_000L

        private val CLICK_LINES = listOf(
            "嗨～我在這裡喔",
            "不要一直戳我啦！",
            "今天也要加油！",
            "記得喝水喔～",
            "摸摸頭～",
            "你辛苦了！",
            "嘿嘿～"
        )
        private val LONG_PRESS_LINES = listOf(
            "癢癢的～",
            "要按多久啦～",
            "嗯？怎麼了？"
        )
    }

    private enum class State { IDLE, REACTING, DRAGGING }

    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var image: ImageView
    private lateinit var bubbleCard: LinearLayout
    private lateinit var bubbleScroll: MaxHeightScrollView
    private lateinit var bubble: TextView
    private lateinit var bubbleActionRow: LinearLayout
    private lateinit var menuBar: LinearLayout
    private var lastAiBubbleText: String = ""
    private val hideMenuRunnable = Runnable { hideMenu() }
    private var idleDrawable: Drawable? = null
    private var root: LinearLayout? = null
    private var windowAttached = false

    private val handler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val actionHasCustom = EnumMap<MascotAction, Boolean>(MascotAction::class.java)

    @Volatile
    private var destroyed = false
    private var screenOn = true
    private var reactionToken = 0
    private var state = State.IDLE
    private var bubbleShiftY = 0

    private val resetRunnable = Runnable { showIdle() }
    private val randomRunnable = Runnable {
        if (!hidden && screenOn && state == State.IDLE && actionHasCustom[MascotAction.RANDOM] == true) {
            playReaction(MascotAction.RANDOM, text = null, bounce = false)
        }
        scheduleRandom()
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    handler.removeCallbacks(randomRunnable)
                    if (::image.isInitialized) {
                        (image.drawable as? AnimatedImageDrawable)?.stop()
                    }
                    (idleDrawable as? AnimatedImageDrawable)?.stop()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    if (!hidden && windowAttached) {
                        if (state == State.IDLE) {
                            (idleDrawable as? AnimatedImageDrawable)?.start()
                        }
                        scheduleRandom()
                    }
                }
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun mascotPx(): Int = dp(MascotStore.sizeDp(this))

    // 解碼上限貼齊實際顯示像素（1x），避免 2x 解碼造成 4 倍像素與記憶體/合成開銷
    private fun maxDecodePx(): Int = mascotPx().coerceAtLeast(1)

    private fun bubbleSlotPx(): Int = dp(46)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        hidden = false
        running = true

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(screenReceiver, filter)
        }

        val decodePx = maxDecodePx()
        ioExecutor.execute {
            val cache = loadActionCache()
            val idle = MascotStore.loadRandom(this, MascotAction.IDLE, decodePx, loop = true)
            handler.post {
                if (destroyed) {
                    (idle as? AnimatedImageDrawable)?.stop()
                    return@post
                }
                if (idle == null) {
                    Toast.makeText(this, "找不到待機圖，請到設定畫面選一張", Toast.LENGTH_LONG).show()
                    stopSelf()
                    return@post
                }
                actionHasCustom.clear()
                actionHasCustom.putAll(cache)
                idleDrawable = idle
                buildMascot()
                scheduleRandom()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSelf()
            ACTION_RELOAD -> if (::image.isInitialized) reload()
            ACTION_TOGGLE_HIDE -> if (root != null) toggleHide()
            ACTION_SHOW_BUBBLE -> {
                val text = intent.getStringExtra(EXTRA_BUBBLE_TEXT)?.trim()
                if (!text.isNullOrEmpty() && !hidden && ::bubble.isInitialized) {
                    showAiBubble(text)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (windowAttached) {
            clampPositionToScreen()
            root?.let { runCatching { wm.updateViewLayout(it, params) } }
        }
    }

    override fun onDestroy() {
        destroyed = true
        running = false
        hidden = false
        handler.removeCallbacksAndMessages(null)
        ioExecutor.shutdownNow()
        runCatching { unregisterReceiver(screenReceiver) }
        if (::image.isInitialized) {
            image.animate().cancel()
            stopNonIdleDrawable(image.drawable)
        }
        stopAnimatedDrawable(idleDrawable)
        idleDrawable = null
        detachWindow()
        root = null
        super.onDestroy()
    }

    private fun loadActionCache(): EnumMap<MascotAction, Boolean> {
        val map = EnumMap<MascotAction, Boolean>(MascotAction::class.java)
        for (action in MascotAction.values()) {
            map[action] = MascotStore.hasImages(this, action)
        }
        return map
    }

    // ---------- 前景服務通知 ----------

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "桌娘", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val stopPi = PendingIntent.getService(
            this, 0,
            Intent(this, MascotService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val togglePi = PendingIntent.getService(
            this, 1,
            Intent(this, MascotService::class.java).setAction(ACTION_TOGGLE_HIDE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (hidden) "桌娘已暫時隱藏（省電模式）" else "桌娘正在陪著你"
        val toggleLabel = if (hidden) "顯示桌娘" else "暫時隱藏"
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText("點通知可關閉；看影片或玩遊戲時可先暫時隱藏")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentIntent(stopPi)
            .addAction(Notification.Action.Builder(null, toggleLabel, togglePi).build())
            .setOngoing(true)
            .build()
    }

    // ---------- 建立與控制桌娘視窗 ----------

    private fun buildMascot() {
        val size = mascotPx()

        image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageDrawable(idleDrawable)
        }

        bubble = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            maxLines = 2
            setTextColor(Color.parseColor("#4A3B47"))
        }

        bubbleScroll = MaxHeightScrollView(this, dp(180)).apply {
            addView(bubble)
        }

        bubbleActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            visibility = View.GONE
            setPadding(0, dp(4), 0, 0)
            val copyBtn = TextView(this@MascotService).apply {
                text = "複製"
                textSize = 11f
                setTextColor(Color.parseColor("#C2185B"))
                setPadding(dp(8), dp(2), dp(8), dp(2))
                setOnClickListener {
                    if (lastAiBubbleText.isNotEmpty()) {
                        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("桌娘 AI 回覆", lastAiBubbleText))
                        Toast.makeText(this@MascotService, "已複製", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            val closeBtn = TextView(this@MascotService).apply {
                text = "關閉"
                textSize = 11f
                setTextColor(Color.parseColor("#757575"))
                setPadding(dp(8), dp(2), dp(4), dp(2))
                setOnClickListener { hideBubble(updateLayout = true) }
            }
            addView(copyBtn)
            addView(closeBtn)
        }

        bubbleCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            elevation = dp(2).toFloat()
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FFFDFE"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#F48FB1"))
            }
            addView(bubbleScroll)
            addView(bubbleActionRow)
            visibility = View.GONE   // 平常 GONE，縮小懸浮視窗面積且不擋住上方觸控
        }

        menuBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FFFDFE"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#F48FB1"))
            }
            elevation = dp(3).toFloat()

            val lookBtn = TextView(this@MascotService).apply {
                text = "看畫面"
                textSize = 12f
                setTextColor(Color.parseColor("#C2185B"))
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setOnClickListener { triggerScreenAction(ScreenCropActivity.MODE_ASK) }
            }
            val ocrBtn = TextView(this@MascotService).apply {
                text = "選文字"
                textSize = 12f
                setTextColor(Color.parseColor("#4A3B47"))
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setOnClickListener { triggerScreenAction(ScreenCropActivity.MODE_OCR) }
            }
            addView(lookBtn)
            addView(ocrBtn)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(bubbleCard, LinearLayout.LayoutParams(dp(156), dp(40)).apply {
                bottomMargin = dp(6)
            })
            addView(image, LinearLayout.LayoutParams(size, size))
            addView(menuBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
            })
        }
        root = container

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt(KEY_X, dp(24))
            y = prefs.getInt(KEY_Y, dp(300))
        }

        image.setOnTouchListener(TouchListener())
        attachWindow()
        if (screenOn) {
            (idleDrawable as? AnimatedImageDrawable)?.start()
        }
    }

    private fun attachWindow() {
        val container = root ?: return
        if (!windowAttached) {
            clampPositionToScreen()
            wm.addView(container, params)
            windowAttached = true
        }
    }

    private fun detachWindow() {
        val container = root ?: return
        if (windowAttached) {
            runCatching { wm.removeView(container) }
            windowAttached = false
        }
    }

    private fun toggleHide() {
        if (hidden) {
            hidden = false
            attachWindow()
            showIdle()
            scheduleRandom()
        } else {
            hidden = true
            handler.removeCallbacksAndMessages(null)
            reactionToken++
            image.animate().cancel()
            image.translationY = 0f
            hideBubble(updateLayout = false)
            stopNonIdleDrawable(image.drawable)
            stopAnimatedDrawable(idleDrawable)
            detachWindow()
        }
        updateNotification()
    }

    /** 設定畫面改了圖片或大小之後，立刻套用到正在執行的桌娘 */
    private fun reload() {
        handler.removeCallbacksAndMessages(null)
        reactionToken++
        image.animate().cancel()
        image.translationY = 0f
        hideBubble(updateLayout = false)
        stopNonIdleDrawable(image.drawable)

        val decodePx = maxDecodePx()
        val size = mascotPx()
        ioExecutor.execute {
            val cache = loadActionCache()
            val newIdle = MascotStore.loadRandom(this, MascotAction.IDLE, decodePx, loop = true)
            handler.post {
                if (destroyed) {
                    (newIdle as? AnimatedImageDrawable)?.stop()
                    return@post
                }
                actionHasCustom.clear()
                actionHasCustom.putAll(cache)
                if (newIdle != null) {
                    val oldIdle = idleDrawable
                    idleDrawable = newIdle
                    if (oldIdle !== newIdle) stopAnimatedDrawable(oldIdle)
                }
                image.layoutParams = LinearLayout.LayoutParams(size, size)
                if (!hidden) {
                    showIdle()
                    clampPositionToScreen()
                    root?.let { if (windowAttached) wm.updateViewLayout(it, params) }
                    scheduleRandom()
                }
            }
        }
    }

    private fun clampPositionToScreen() {
        val dm = resources.displayMetrics
        val w = (root?.width ?: 0).takeIf { it > 0 } ?: mascotPx()
        val h = (root?.height ?: 0).takeIf { it > 0 } ?: mascotPx()
        params.x = params.x.coerceIn(0, maxOf(0, dm.widthPixels - w))
        params.y = params.y.coerceIn(0, maxOf(0, dm.heightPixels - h))
    }

    // ---------- 觸控：拖曳 / 點擊 / 長按 ----------

    private inner class TouchListener : View.OnTouchListener {
        private val slop = ViewConfiguration.get(this@MascotService).scaledTouchSlop
        private var startX = 0f
        private var startY = 0f
        private var origX = 0
        private var origY = 0
        private var dragging = false
        private var longPressed = false

        private val longPressRunnable = Runnable {
            if (!dragging) {
                longPressed = true
                playReaction(MascotAction.LONG_PRESS, LONG_PRESS_LINES.random(), bounce = true)
            }
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = e.rawX
                    startY = e.rawY
                    origX = params.x
                    origY = params.y
                    dragging = false
                    longPressed = false
                    // 使用記憶體快取判斷，避免每次觸控都做磁碟 I/O
                    if (actionHasCustom[MascotAction.LONG_PRESS] == true) {
                        handler.postDelayed(
                            longPressRunnable,
                            ViewConfiguration.getLongPressTimeout().toLong()
                        )
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - startX
                    val dy = e.rawY - startY
                    if (!dragging && hypot(dx, dy) > slop) {
                        dragging = true
                        handler.removeCallbacks(longPressRunnable)
                        onDragStart()
                    }
                    if (dragging) {
                        val dm = resources.displayMetrics
                        val w = root?.width ?: 0
                        val h = root?.height ?: 0
                        params.x = (origX + dx.toInt()).coerceIn(0, maxOf(0, dm.widthPixels - w))
                        params.y = (origY + dy.toInt()).coerceIn(0, maxOf(0, dm.heightPixels - h))
                        root?.let { if (windowAttached) wm.updateViewLayout(it, params) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPressRunnable)
                    when {
                        dragging -> onDragEnd()
                        longPressed -> Unit
                        else -> {
                            playReaction(MascotAction.CLICK, CLICK_LINES.random(), bounce = true)
                            if (menuBar.visibility == View.VISIBLE) hideMenu() else showMenu()
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    if (dragging) onDragEnd()
                }
            }
            return true
        }
    }

    private fun onDragStart() {
        hideMenu()
        handler.removeCallbacks(resetRunnable)
        val dragToken = ++reactionToken
        image.animate().cancel()
        image.translationY = 0f
        hideBubble(updateLayout = true)
        state = State.DRAGGING

        if (actionHasCustom[MascotAction.DRAG] == true) {
            val decodePx = maxDecodePx()
            ioExecutor.execute {
                val dragDrawable = MascotStore.loadRandom(this, MascotAction.DRAG, decodePx, loop = true)
                handler.post {
                    if (destroyed || state != State.DRAGGING || dragToken != reactionToken) {
                        stopAnimatedDrawable(dragDrawable)
                        return@post
                    }
                    if (dragDrawable != null) {
                        stopNonIdleDrawable(image.drawable)
                        image.setImageDrawable(dragDrawable)
                        (dragDrawable as? AnimatedImageDrawable)?.start()
                    }
                }
            }
        } else {
            stopNonIdleDrawable(image.drawable)
            image.setImageDrawable(idleDrawable)
            if (screenOn) (idleDrawable as? AnimatedImageDrawable)?.start()
        }
    }

    private fun onDragEnd() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putInt(KEY_X, params.x)
            .putInt(KEY_Y, params.y)
            .apply()
        showIdle()
    }

    // ---------- 動作播放 ----------

    /**
     * 播放某個動作：在背景執行緒解碼圖片，結束後回到待機。
     * @param text   要顯示的對話泡泡文字，null 表示不顯示泡泡
     * @param bounce 是否讓角色跳一下
     */
    private fun playReaction(action: MascotAction, text: String?, bounce: Boolean) {
        handler.removeCallbacks(resetRunnable)
        val token = ++reactionToken
        state = State.REACTING

        if (text != null) {
            showBubble(text)
        } else {
            hideBubble(updateLayout = true)
        }
        if (bounce) bounceOnce()

        val hasActionImage = actionHasCustom[action] == true ||
            (action == MascotAction.CLICK && actionHasCustom[MascotAction.IDLE] != true)

        if (!hasActionImage) {
            handler.postDelayed(resetRunnable, REACTION_MS)
            return
        }

        val decodePx = maxDecodePx()
        ioExecutor.execute {
            val drawable = MascotStore.loadRandom(this, action, decodePx, loop = false)
            handler.post {
                if (destroyed || token != reactionToken || hidden) {
                    stopAnimatedDrawable(drawable)
                    return@post
                }
                if (drawable != null) {
                    stopNonIdleDrawable(image.drawable)
                    image.setImageDrawable(drawable)
                }
                if (drawable is AnimatedImageDrawable) {
                    val startTime = SystemClock.uptimeMillis()
                    drawable.registerAnimationCallback(object : Animatable2.AnimationCallback() {
                        override fun onAnimationEnd(d: Drawable?) {
                            if (token != reactionToken) return
                            val elapsed = SystemClock.uptimeMillis() - startTime
                            handler.postDelayed(resetRunnable, (MIN_REACTION_MS - elapsed).coerceAtLeast(0))
                        }
                    })
                    drawable.start()
                    handler.postDelayed(resetRunnable, MAX_REACTION_MS)
                } else {
                    handler.postDelayed(resetRunnable, REACTION_MS)
                }
            }
        }
    }

    private fun showMenu() {
        handler.removeCallbacks(hideMenuRunnable)
        menuBar.visibility = View.VISIBLE
        clampPositionToScreen()
        root?.let { if (windowAttached) runCatching { wm.updateViewLayout(it, params) } }
        handler.postDelayed(hideMenuRunnable, 6_000L)
    }

    private fun hideMenu() {
        handler.removeCallbacks(hideMenuRunnable)
        if (::menuBar.isInitialized && menuBar.visibility == View.VISIBLE) {
            menuBar.visibility = View.GONE
            root?.let { if (windowAttached) runCatching { wm.updateViewLayout(it, params) } }
        }
    }

    private fun triggerScreenAction(mode: String) {
        hideMenu()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Toast.makeText(this, "無障礙截圖功能需要 Android 11（API 30）以上版本。", Toast.LENGTH_LONG).show()
            return
        }
        if (!ScreenCaptureAccessibilityService.isEnabled()) {
            startActivity(
                Intent(this, AccessibilityGuideActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }

        // 截圖前先隱藏桌娘與泡泡，截完再顯示
        hideBubble(updateLayout = false)
        root?.visibility = View.INVISIBLE
        root?.let { if (windowAttached) runCatching { wm.updateViewLayout(it, params) } }

        handler.postDelayed({
            val svc = ScreenCaptureAccessibilityService.instance
            if (svc == null) {
                root?.visibility = View.VISIBLE
                root?.let { if (windowAttached) runCatching { wm.updateViewLayout(it, params) } }
                startActivity(
                    Intent(this, AccessibilityGuideActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return@postDelayed
            }
            svc.captureScreen { bitmap, error ->
                handler.post {
                    root?.visibility = View.VISIBLE
                    root?.let { if (windowAttached) runCatching { wm.updateViewLayout(it, params) } }
                    if (bitmap == null) {
                        Toast.makeText(this, error ?: "截圖失敗，請再試一次。", Toast.LENGTH_LONG).show()
                    } else {
                        ScreenCaptureHolder.setPending(bitmap)
                        startActivity(
                            Intent(this, ScreenCropActivity::class.java)
                                .putExtra(ScreenCropActivity.EXTRA_MODE, mode)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }
        }, 180L)
    }

    private fun showAiBubble(text: String) {
        handler.removeCallbacks(resetRunnable)
        reactionToken++
        lastAiBubbleText = text
        bubble.apply {
            this.text = text
            maxLines = Integer.MAX_VALUE
            gravity = Gravity.START
        }
        bubbleScroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        bubbleActionRow.visibility = View.VISIBLE
        bubbleCard.layoutParams = LinearLayout.LayoutParams(dp(250), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        }
        if (bubbleCard.visibility != View.VISIBLE) {
            val shift = bubbleSlotPx()
            val targetY = (params.y - shift).coerceAtLeast(0)
            bubbleShiftY = params.y - targetY
            params.y = targetY
            bubbleCard.visibility = View.VISIBLE
        }
        clampPositionToScreen()
        root?.let { if (windowAttached) runCatching { wm.updateViewLayout(it, params) } }
    }

    private fun showBubble(text: String) {
        lastAiBubbleText = ""
        bubble.apply {
            this.text = text
            maxLines = 2
            gravity = Gravity.CENTER
        }
        bubbleScroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        bubbleActionRow.visibility = View.GONE
        bubbleCard.layoutParams = LinearLayout.LayoutParams(dp(156), dp(40)).apply {
            bottomMargin = dp(6)
        }
        if (bubbleCard.visibility != View.VISIBLE) {
            val shift = bubbleSlotPx()
            val targetY = (params.y - shift).coerceAtLeast(0)
            bubbleShiftY = params.y - targetY
            params.y = targetY
            bubbleCard.visibility = View.VISIBLE
            root?.let { if (windowAttached) runCatching { wm.updateViewLayout(it, params) } }
        }
    }

    private fun hideBubble(updateLayout: Boolean) {
        if (bubbleCard.visibility == View.VISIBLE) {
            bubbleCard.visibility = View.GONE
            params.y += bubbleShiftY
            bubbleShiftY = 0
            clampPositionToScreen()
            if (updateLayout) {
                root?.let { if (windowAttached) runCatching { wm.updateViewLayout(it, params) } }
            }
        } else {
            bubbleShiftY = 0
        }
    }

    private fun bounceOnce() {
        image.animate().cancel()
        image.translationY = 0f
        image.animate()
            .withLayer()
            .translationY(-dp(24).toFloat())
            .setDuration(140)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                image.animate()
                    .withLayer()
                    .translationY(0f)
                    .setDuration(450)
                    .setInterpolator(BounceInterpolator())
                    .start()
            }
            .start()
    }

    private fun showIdle() {
        state = State.IDLE
        stopNonIdleDrawable(image.drawable)
        image.setImageDrawable(idleDrawable)
        if (screenOn && !hidden) {
            (idleDrawable as? AnimatedImageDrawable)?.start()
        }
        hideBubble(updateLayout = true)
    }

    private fun stopNonIdleDrawable(d: Drawable?) {
        if (d != null && d !== idleDrawable) {
            stopAnimatedDrawable(d)
        }
    }

    private fun stopAnimatedDrawable(d: Drawable?) {
        if (d is AnimatedImageDrawable) {
            d.clearAnimationCallbacks()
            d.stop()
        }
    }

    private fun scheduleRandom() {
        handler.removeCallbacks(randomRunnable)
        if (!hidden && screenOn && actionHasCustom[MascotAction.RANDOM] == true) {
            handler.postDelayed(randomRunnable, Random.nextLong(RANDOM_MIN_MS, RANDOM_MAX_MS))
        }
    }

    private class MaxHeightScrollView(
        context: Context,
        private val maxHeightPx: Int
    ) : android.widget.ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }
}
