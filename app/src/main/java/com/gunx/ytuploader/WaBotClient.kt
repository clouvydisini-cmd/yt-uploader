package com.gunx.ytuploader

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object WaBotClient {
    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean("wa_bot_enabled", false)

    fun botUrl(ctx: Context): String =
        prefs(ctx).getString("wa_bot_url", "http://127.0.0.1:3001").orEmpty().trim()

    fun template(ctx: Context): String =
        prefs(ctx).getString("wa_bot_template", "Link Download : {link}").orEmpty()

    fun delayMs(ctx: Context): Long {
        val s = prefs(ctx).getString("wa_bot_delay", "5").orEmpty()
        val sec = s.toLongOrNull() ?: 5L
        return (sec.coerceIn(1, 60)) * 1000L
    }

    /** Kirim teks ke bot. Mengembalikan true jika HTTP 2xx. */
    fun send(ctx: Context, text: String): Boolean {
        if (!isEnabled(ctx)) return false
        val base = botUrl(ctx).trimEnd('/')
        if (base.isBlank()) return false
        return try {
            val conn = (URL("$base/send").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 10000
                readTimeout = 30000
                doOutput = true
            }
            val body = JSONObject().apply {
                put("text", text)
                put("delayMs", delayMs(ctx))
            }.toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..299
        } catch (e: Exception) {
            AppLog.log("WABOT", "Gagal kirim: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }
}