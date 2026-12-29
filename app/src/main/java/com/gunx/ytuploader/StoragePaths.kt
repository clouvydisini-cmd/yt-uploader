package com.gunx.ytuploader

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import java.io.File

object StoragePaths {
    /** Root folder yang diminta user: /storage/emulated/0/yt-uploader */
    fun root(): File = File(Environment.getExternalStorageDirectory(), "yt-uploader")

    fun addon(ctx: Context): File = ensure(ctx, File(root(), "addon"))
    fun thumbnail(ctx: Context): File = ensure(ctx, File(root(), "thumbnail"))
    fun video(ctx: Context): File = ensure(ctx, File(root(), "video"))
    fun addonDownload(ctx: Context): File = addon(ctx)

    fun hasExternalAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    fun requestExternalAccess(activity: Activity) {
        try {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${activity.packageName}")
            }
            activity.startActivity(intent)
        } catch (_: Exception) {
            try {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (_: Exception) {
            }
        }
    }

    private fun ensure(ctx: Context, dir: File): File {
        // Jika folder sudah ada, pakai langsung.
        if (dir.exists()) return dir

        // Coba buat folder (beserta parent-nya) di storage eksternal.
        dir.parentFile?.mkdirs()
        if (dir.mkdirs() || dir.exists()) return dir

        // Jika gagal (biasanya izin storage belum diberikan), coba sekali lagi.
        if (dir.exists()) return dir

        // Fallback ke storage internal agar fitur tetap jalan.
        val fallback = File(ctx.filesDir, dir.name).apply { mkdirs() }
        return fallback
    }
}
