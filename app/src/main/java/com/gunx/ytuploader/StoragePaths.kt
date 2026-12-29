package com.gunx.ytuploader

import android.content.Context
import android.os.Environment
import java.io.File

object StoragePaths {
    /** Root folder yang diminta user: /storage/emulated/0/yt-uploader */
    fun root(): File = File(Environment.getExternalStorageDirectory(), "yt-uploader")

    fun addon(ctx: Context): File = ensure(ctx, File(root(), "addon"))
    fun thumbnail(ctx: Context): File = ensure(ctx, File(root(), "thumbnail"))
    fun video(ctx: Context): File = ensure(ctx, File(root(), "video"))
    fun addonDownload(ctx: Context): File = addon(ctx)

    private fun ensure(ctx: Context, dir: File): File {
        return try {
            if (!dir.exists()) dir.mkdirs()
            dir
        } catch (_: Exception) {
            // Fallback ke storage internal bila akses storage eksternal diblokir.
            File(ctx.filesDir, dir.name).apply { mkdirs() }
        }
    }
}
