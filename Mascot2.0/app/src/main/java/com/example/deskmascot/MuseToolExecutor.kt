package com.example.deskmascot

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.provider.CalendarContract
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime

/** 執行 Muse Core 下發的 Android Client 工具（透過系統 Intent，維持最小權限）。 */
object MuseToolExecutor {

    val supportedTools = listOf("set_alarm", "create_calendar_event")

    fun execute(context: Context, call: MuseClient.PendingToolCall): Pair<Boolean, JSONObject> {
        return try {
            when (call.name) {
                "set_alarm" -> executeSetAlarm(context, call.arguments)
                "create_calendar_event" -> executeCreateCalendarEvent(context, call.arguments)
                else -> false to JSONObject().put("error", "不支援的工具：${call.name}")
            }
        } catch (e: Exception) {
            false to JSONObject().put("error", e.message ?: "執行失敗")
        }
    }

    private fun executeSetAlarm(context: Context, args: JSONObject): Pair<Boolean, JSONObject> {
        val hour = args.optInt("hour", -1)
        val minute = args.optInt("minute", -1)
        if (hour !in 0..23 || minute !in 0..59) {
            return false to JSONObject().put("error", "無效的鬧鐘時間：$hour:$minute")
        }
        val label = args.optString("label").takeIf { it.isNotEmpty() }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            if (label != null) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true to JSONObject()
            .put("opened_alarm_ui", true)
            .put("hour", hour)
            .put("minute", minute)
    }

    private fun executeCreateCalendarEvent(
        context: Context,
        args: JSONObject
    ): Pair<Boolean, JSONObject> {
        val title = args.optString("title")
        val startIso = args.optString("start_iso")
        val endIso = args.optString("end_iso")
        val notes = args.optString("notes")

        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            if (notes.isNotEmpty()) putExtra(CalendarContract.Events.DESCRIPTION, notes)
            parseIsoMillis(startIso)?.let { putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
            parseIsoMillis(endIso)?.let { putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true to JSONObject()
            .put("opened_calendar_ui", true)
            .put("title", title)
    }

    private fun parseIsoMillis(raw: String): Long? {
        if (raw.isBlank()) return null
        return runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    }
}
