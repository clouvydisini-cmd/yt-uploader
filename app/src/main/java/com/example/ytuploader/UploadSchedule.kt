package com.example.ytuploader

import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Jadwal upload: 6 slot per hari pada jam ramai pencarian addon Minecraft (WIB).
 * Batas 6 mengikuti kuota default YouTube Data API (10.000 unit/hari, 1 upload = 1.600 unit).
 */
object UploadSchedule {

    val slots = listOf("15:30", "17:00", "18:30", "19:30", "20:30", "21:30")
    private val zone = TimeZone.getTimeZone("Asia/Jakarta")

    fun uploadsToday(prefs: SharedPreferences): Int = prefs.getInt(keyToday(), 0)

    fun recordUpload(prefs: SharedPreferences) {
        val todayKey = keyToday()
        val edit = prefs.edit().putInt(todayKey, prefs.getInt(todayKey, 0) + 1)
        // Hapus penghitung hari lain supaya prefs tidak menumpuk.
        for (k in prefs.all.keys.toList()) {
            if (k.startsWith("uploads_") && k != todayKey) edit.remove(k)
        }
        edit.apply()
    }

    private fun keyToday(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fmt.timeZone = zone
        return "uploads_" + fmt.format(Date())
    }

    /** Slot berikutnya, misal "15:30 WIB" atau "besok 15:30 WIB". */
    fun nextSlot(): String {
        val cal = Calendar.getInstance(zone)
        val nowMinutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        for (s in slots) {
            val parts = s.split(":")
            val h = parts[0].toInt()
            val m = parts[1].toInt()
            if (h * 60 + m > nowMinutes) return "$s WIB"
        }
        return "besok ${slots.first()} WIB"
    }

    /** Hitung delay (ms) ke slot berikutnya dari sekarang (hari ini atau besok). */
    fun nextSlotDelayMillis(): Long {
        val cal = Calendar.getInstance(zone)
        val now = cal.timeInMillis
        val todaySlots = slots.map { s ->
            val parts = s.split(":")
            val c = Calendar.getInstance(zone).apply {
                set(Calendar.HOUR_OF_DAY, parts[0].toInt())
                set(Calendar.MINUTE, parts[1].toInt())
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            c.timeInMillis
        }
        for (t in todaySlots) {
            if (t > now) return t - now
        }
        // besok slot pertama
        val first = slots.first().split(":")
        val c = Calendar.getInstance(zone).apply {
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, first[0].toInt())
            set(Calendar.MINUTE, first[1].toInt())
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return c.timeInMillis - now
    }

    fun summary(prefs: SharedPreferences): String {
        val used = uploadsToday(prefs)
        val left = (slots.size - used).coerceAtLeast(0)
        val base = "Jadwal upload (WIB): ${slots.joinToString(", ")}\nTerpakai hari ini: $used/${slots.size}."
        return if (left == 0) {
            "$base\nLimit hari ini habis. Slot berikutnya: ${nextSlot()}."
        } else {
            "$base Sisa $left. Slot berikutnya: ${nextSlot()}."
        }
    }
}
