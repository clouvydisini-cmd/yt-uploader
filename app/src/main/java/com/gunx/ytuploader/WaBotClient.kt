package com.gunx.ytuploader

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import org.json.JSONArray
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

    fun setBotUrl(ctx: Context, url: String) {
        prefs(ctx).edit().putString("wa_bot_url", url.trim()).apply()
    }

    /** Kirim teks (dan opsional gambar base64) ke bot. */
    fun send(ctx: Context, text: String, imageBytes: ByteArray? = null, mime: String? = null): Boolean {
        if (!isEnabled(ctx)) return false
        val base = botUrl(ctx).trimEnd('/')
        if (base.isBlank()) return false
        return try {
            val conn = (URL("$base/send").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 10000
                readTimeout = 60000
                doOutput = true
            }
            val body = JSONObject().apply {
                put("text", text)
                put("delayMs", delayMs(ctx))
                val channelId = prefs(ctx).getString("wa_bot_channel_id", "").orEmpty().trim()
                val channelName = prefs(ctx).getString("wa_bot_channel_name", "").orEmpty().trim()
                if (channelId.isNotBlank()) put("channelId", channelId)
                if (channelName.isNotBlank()) put("channelName", channelName)
                if (imageBytes != null) {
                    put("image", Base64.encodeToString(imageBytes, Base64.NO_WRAP))
                    put("mime", mime ?: "image/jpeg")
                }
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

    /** GET /status -> JSONObject atau null. */
    fun status(ctx: Context): JSONObject? {
        val base = botUrl(ctx).trimEnd('/')
        if (base.isBlank()) return null
        return try {
            val conn = (URL("$base/status").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
            }
            val text = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            JSONObject(text)
        } catch (e: Exception) {
            AppLog.log("WABOT", "Gagal status: ${e.message}")
            null
        }
    }

    /** POST /reset -> JSONObject atau null. */
    fun resetSession(ctx: Context): Boolean {
        val base = botUrl(ctx).trimEnd('/')
        if (base.isBlank()) return false
        return try {
            val conn = (URL("$base/reset").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 8000
                readTimeout = 20000
                doOutput = true
            }
            conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..299
        } catch (e: Exception) {
            AppLog.log("WABOT", "Gagal reset: ${e.message}")
            false
        }
    }

    /** POST /pair -> JSONObject atau null. */
    fun pair(ctx: Context, phone: String): JSONObject? {
        val base = botUrl(ctx).trimEnd('/')
        if (base.isBlank()) return null
        return try {
            val conn = (URL("$base/pair").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 8000
                readTimeout = 30000
                doOutput = true
            }
            val body = JSONObject().apply { put("phone", phone) }.toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText().orEmpty()
            conn.disconnect()
            if (text.isBlank()) return null
            JSONObject(text)
        } catch (e: Exception) {
            AppLog.log("WABOT", "Gagal pair: ${e.message}")
            null
        }
    }

    fun targets(ctx: Context): List<String> {
        val base = botUrl(ctx).trimEnd('/')
        if (base.isBlank()) return emptyList()
        return try {
            val conn = (URL("$base/targets").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
            }
            val text = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            val arr = org.json.JSONArray(text)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (e: Exception) {
            AppLog.log("WABOT", "Gagal ambil target: ${e.message}")
            emptyList()
        }
    }

    fun addTarget(ctx: Context, id: String): List<String> {
        val base = botUrl(ctx).trimEnd('/')
        if (base.isBlank()) return emptyList()
        return try {
            val conn = (URL("$base/targets").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 8000
                readTimeout = 8000
                doOutput = true
            }
            val body = JSONObject().apply { put("id", id) }.toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val text = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            val arr = org.json.JSONArray(text)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (e: Exception) {
            AppLog.log("WABOT", "Gagal tambah target: ${e.message}")
            emptyList()
        }
    }

    /** POST /resolve -> JSONObject {id,name,type} atau null. */
    fun resolve(ctx: Context, input: String): JSONObject? {
        val base = botUrl(ctx).trimEnd('/')
        if (base.isBlank()) return null
        return try {
            val conn = (URL("$base/resolve").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 8000
                readTimeout = 20000
                doOutput = true
            }
            val body = JSONObject().apply { put("link", input) }.toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText().orEmpty()
            conn.disconnect()
            if (text.isBlank()) return null
            JSONObject(text)
        } catch (e: Exception) {
            AppLog.log("WABOT", "Gagal resolve: ${e.message}")
            null
        }
    }

    fun removeTarget(ctx: Context, id: String): List<String> {
        val base = botUrl(ctx).trimEnd('/')
        if (base.isBlank()) return emptyList()
        return try {
            val conn = (URL("$base/targets").openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 8000
                readTimeout = 8000
                doOutput = true
            }
            val body = JSONObject().apply { put("id", id) }.toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val text = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            val arr = org.json.JSONArray(text)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (e: Exception) {
            AppLog.log("WABOT", "Gagal hapus target: ${e.message}")
            emptyList()
        }
    }
}