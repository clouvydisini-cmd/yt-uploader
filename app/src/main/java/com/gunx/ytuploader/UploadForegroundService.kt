package com.gunx.ytuploader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class UploadForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel("fg_upload") == null) {
                nm.createNotificationChannel(
                    NotificationChannel("fg_upload", "YT Uploader aktif", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notif: Notification = NotificationCompat.Builder(this, "fg_upload")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("YT Uploader aktif")
            .setContentText("Menunggu jadwal upload...")
            .setOngoing(true)
            .build()
        startForeground(9999, notif)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}