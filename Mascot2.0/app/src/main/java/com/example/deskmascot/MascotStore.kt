package com.example.deskmascot

import android.content.Context
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File

/** 桌娘可以設定的動作 */
enum class MascotAction(
    val id: String,
    val label: String,
    val description: String,
    /** 是否可以放多張（放多張時，觸發時隨機挑一張） */
    val multiple: Boolean,
    /** 使用者沒設定時使用的內建圖（assets 裡的檔名，不含副檔名） */
    val defaultAsset: String?
) {
    IDLE("idle", "待機", "平常站在桌面上的樣子。只能設定一張，新選的會取代舊的。", false, "mascot_idle"),
    CLICK("click", "被點擊", "點一下桌娘時的反應。可以放多張，會隨機挑一張。GIF 播完一次就回到待機。", true, "mascot_click"),
    DRAG("drag", "被拖曳", "按住並拖動桌娘時的樣子，放開後回到待機。", true, null),
    LONG_PRESS("long_press", "長按", "按住不動一小段時間時的反應。", true, null),
    RANDOM("random", "閒置時的隨機動作", "待機一段時間後會自己做的動作，例如打哈欠、揮手。", true, null)
}

/**
 * 使用者匯入的圖片存放在 App 私有資料夾：filesDir/actions/<動作id>/
 * 沒有設定時，待機和點擊會退回使用 assets 裡的內建圖。
 */
object MascotStore {

    private const val PREFS = "mascot_prefs"
    private const val KEY_SIZE_DP = "size_dp"
    const val DEFAULT_SIZE_DP = 130
    const val MIN_SIZE_DP = 60
    const val MAX_SIZE_DP = 260

    private const val MAX_BYTES = 25L * 1024 * 1024   // 單檔上限 25 MB

    // ---------- 外觀設定 ----------

    fun sizeDp(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_SIZE_DP, DEFAULT_SIZE_DP)
            .coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)

    fun setSizeDp(context: Context, value: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_SIZE_DP, value.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP))
            .apply()
    }

    // ---------- 圖片檔管理 ----------

    private fun dir(context: Context, action: MascotAction): File =
        File(context.filesDir, "actions/${action.id}")

    fun files(context: Context, action: MascotAction): List<File> =
        dir(context, action).listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?.sortedBy { it.name }
            ?: emptyList()

    fun hasImages(context: Context, action: MascotAction): Boolean = files(context, action).isNotEmpty()

    fun remove(file: File) {
        file.delete()
    }

    fun clear(context: Context, action: MascotAction) {
        files(context, action).forEach { it.delete() }
    }

    /** 把使用者選的圖片複製進 App。成功回傳 true；格式不支援、檔案太大或無法解碼則回傳 false。 */
    fun add(context: Context, action: MascotAction, uri: Uri): Boolean {
        val ext = resolveExtension(context, uri) ?: return false
        val d = dir(context, action)
        d.mkdirs()
        val tmp = File(d, "import_${System.nanoTime()}.tmp")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return false
            input.use { ins ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) {
                            tmp.delete()
                            return false
                        }
                        out.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            tmp.delete()
            return false
        }

        // 驗證真的是可以解碼的圖片
        if (MascotImages.loadFile(tmp, 128, false) == null) {
            tmp.delete()
            return false
        }

        // 單張動作：新的取代舊的
        if (!action.multiple) clear(context, action)

        var stamp = System.currentTimeMillis()
        var target = File(d, "$stamp.$ext")
        while (target.exists()) {
            stamp++
            target = File(d, "$stamp.$ext")
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            return false
        }
        return true
    }

    private fun resolveExtension(context: Context, uri: Uri): String? {
        val mime = context.contentResolver.getType(uri)
        when (mime) {
            "image/gif" -> return "gif"
            "image/png" -> return "png"
            "image/webp" -> return "webp"
            "image/jpeg", "image/jpg" -> return "jpg"
        }
        // 部分檔案管理員會回傳 null 或 application/octet-stream，改從檔名副檔名判斷
        val name = queryDisplayName(context, uri) ?: uri.lastPathSegment
        val rawExt = name?.substringAfterLast('.', "")?.lowercase()
            ?: MimeTypeMap.getFileExtensionFromUrl(uri.toString())?.lowercase()
        return when (rawExt) {
            "gif", "png", "webp", "jpg" -> rawExt
            "jpeg" -> "jpg"
            else -> null
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    // ---------- 載入 ----------

    /**
     * 載入某個動作要顯示的圖：使用者有設定就從中隨機挑一張，否則用內建圖（如果有的話）。
     * 內建的點擊圖只在待機也是內建圖時才使用，避免自訂角色被內建角色的表情打斷。
     */
    fun loadRandom(context: Context, action: MascotAction, maxPx: Int, loop: Boolean): Drawable? {
        for (f in files(context, action).shuffled()) {
            MascotImages.loadFile(f, maxPx, loop)?.let { return it }
        }
        val useBundled = action == MascotAction.IDLE || !hasImages(context, MascotAction.IDLE)
        val asset = action.defaultAsset
        return if (useBundled && asset != null) MascotImages.loadAsset(context, asset, maxPx, loop) else null
    }
}
