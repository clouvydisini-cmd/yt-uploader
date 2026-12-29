package com.gunx.ytuploader

import android.app.Application

class YtUploaderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
    }
}
