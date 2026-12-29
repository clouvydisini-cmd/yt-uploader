package com.gunx.ytuploader

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Log sederhana yang disimpan ke file internal aplikasi (`app_log.txt`).
 * Dipakai untuk mencatat error lengkap (HTTP, respons server, stacktrace) agar bisa dilihat di menu Log.
 */
object AppLog {
    private const val FILE_NAME = "app_log.txt"
    private const val MAX_BYTES = 400_000L

    @Volatile
    private var appCtx: Context? = null

    fun init(ctx: Context) {
        if (appCtx == null) appCtx = ctx.applicationContext
    }

    @Synchronized
    fun log(tag: String, message: String) {
        val ctx = appCtx ?: return
        try {
            val file = File(ctx.filesDir, FILE_NAME)
            if (file.exists() && file.length() > MAX_BYTES) {
                val old = file.readText()
                val keep = old.takeLast((MAX_BYTES / 2).toInt())
                file.writeText(keep + "\n")
            }
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            file.appendText("[$ts] [$tag] $message\n")
        } catch (_: Exception) {
        }
    }

    fun read(): String {
        val ctx = appCtx ?: return "(log belum siap)"
        return try {
            val file = File(ctx.filesDir, FILE_NAME)
            if (!file.exists()) "(belum ada log)" else file.readText().ifBlank { "(belum ada log)" }
        } catch (e: Exception) {
            "(gagal membaca log: ${e.message})"
        }
    }

    fun clear() {
        val ctx = appCtx ?: return
        try {
            File(ctx.filesDir, FILE_NAME).writeText("")
        } catch (_: Exception) {
        }
    }
}
