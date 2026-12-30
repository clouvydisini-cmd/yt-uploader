package com.gunx.ytuploader

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

class YtUploaderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val dark = getSharedPreferences("prefs", MODE_PRIVATE).getBoolean("dark_mode", false)
        AppCompatDelegate.setDefaultNightMode(if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO)
        AppLog.init(this)
        // Lanjutkan antrian upload yang tertunda (mis. setelah app ditutup atau update).
        runCatching { if (UploadQueue.active(this).isNotEmpty()) UploadWorker.schedule(this) }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            AppLog.log("CRASH", "Thread=${thread.name}\n${throwable.stackTraceToString()}")
            prev?.uncaughtException(thread, throwable)
        }
    }
}
