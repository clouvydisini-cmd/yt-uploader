package com.gunx.ytuploader

import android.app.Application

class YtUploaderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            AppLog.log("CRASH", "Thread=${thread.name}\n${throwable.stackTraceToString()}")
            prev?.uncaughtException(thread, throwable)
        }
    }
}
