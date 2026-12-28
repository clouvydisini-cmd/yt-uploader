package com.gunx.ytuploader

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class AddonActivity : AppCompatActivity() {

    private lateinit var addonList: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var refreshButton: Button
    private lateinit var progressBar: ProgressBar

    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_addon)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        addonList = findViewById(R.id.addonList)
        statusText = findViewById(R.id.statusText)
        refreshButton = findViewById(R.id.refreshButton)
        progressBar = findViewById(R.id.progressBar)

        refreshButton.setOnClickListener { loadAddons() }
        setupBottomNav(R.id.nav_addon)
    }

    override fun onResume() {
        super.onResume()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_addon
        if (!busy && MediaFireBridge.config(this).listUrl.isNotBlank() && addonList.childCount == 0) {
            loadAddons()
        }
    }

    private fun loadAddons() {
        if (busy) return
        val cfg = MediaFireBridge.config(this)
        if (cfg.listUrl.isBlank()) {
            addonList.removeAllViews()
            statusText.text = "URL daftar addon belum diisi. Buka Pengaturan lalu isi konfigurasi API Addon."
            return
        }
        statusText.text = "Memuat daftar addon..."
        refreshButton.isEnabled = false
        lifecycleScope.launch {
            try {
                val items = MediaFireBridge.fetchAddons(this@AddonActivity)
                showAddons(items)
                statusText.text = if (items.isEmpty()) {
                    "Tidak ada addon/resourcepack/worldpack tersedia yang punya source video."
                } else {
                    "${items.size} addon/resourcepack/worldpack tersedia. Klik nama untuk menjadwalkan upload."
                }
            } catch (e: Exception) {
                addonList.removeAllViews()
                statusText.text = "Gagal memuat daftar: ${e.message.orEmpty()}"
            } finally {
                refreshButton.isEnabled = !busy
            }
        }
    }

    private fun showAddons(items: List<AddonItem>) {
        addonList.removeAllViews()
        if (items.isEmpty()) return
        for (item in items) {
            val label = "[${categoryLabel(item.category)}] ${item.title}"
            val btn = Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener { confirmSchedule(item) }
            }
            addonList.addView(btn)
        }
    }

    private fun categoryLabel(category: String): String = when (category) {
        "resourcepack" -> "Resource Pack"
        "worldpack" -> "World Pack"
        else -> "Addon"
    }

    private fun confirmSchedule(item: AddonItem) {
        if (busy) return
        AlertDialog.Builder(this)
            .setTitle("Jadwalkan upload?")
            .setMessage(
                "${categoryLabel(item.category)}: ${item.title}\n\n" +
                    "Yang diproses:\n" +
                    "1. File paket ${item.packageFileName} → MediaFire → Safelinku → deskripsi\n" +
                    "2. Video MP4 → YouTube\n" +
                    "3. Thumbnail 16:9\n\n" +
                    "Lanjut?"
            )
            .setPositiveButton("Jadwalkan") { _, _ -> askMediaFirePassword(item) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun askMediaFirePassword(item: AddonItem) {
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val email = prefs.getString("mf_email", "").orEmpty().trim()
        if (email.isEmpty()) {
            statusText.text = "Atur email MediaFire di Pengaturan dulu agar file paket bisa diunggah dan link masuk deskripsi."
            Toast.makeText(this, "Email MediaFire belum diatur", Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(this).apply {
            hint = "Password MediaFire"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Password MediaFire")
            .setMessage("Dipakai untuk upload file paket ${item.packageFileName} ke MediaFire. Password tidak disimpan.")
            .setView(input)
            .setPositiveButton("Proses") { _, _ ->
                val password = input.text.toString()
                if (password.isEmpty()) {
                    statusText.text = "Password MediaFire wajib diisi."
                    return@setPositiveButton
                }
                scheduleAddon(item, email, password)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun scheduleAddon(item: AddonItem, email: String, password: String) {
        if (busy) return
        busy = true
        setBusy(true)
        progressBar.visibility = View.VISIBLE
        statusText.text = "Menyiapkan: ${item.title}"

        lifecycleScope.launch {
            val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
            val appId = prefs.getString("mf_app_id", "42511").orEmpty().ifBlank { "42511" }
            val safelinkToken = prefs.getString("safelink_api_token", "").orEmpty()
            val uid = UUID.randomUUID().toString()
            val videoDir = File(filesDir, "queue_videos").apply { mkdirs() }
            val videoFile = File(videoDir, "$uid.mp4")
            val thumbTmp = File(cacheDir, "addon_thumb_$uid.img")
            val pkgTmp = File(cacheDir, "addon_pkg_$uid.${item.packageExt}")
            try {
                // 1. File paket utama: unduh dari DLC lalu upload ke MediaFire.
                statusText.text = "Mengunduh file paket ${item.packageFileName}..."
                withContext(Dispatchers.IO) {
                    MediaFireBridge.downloadPackage(this@AddonActivity, item, pkgTmp) { msg ->
                        runOnUiThread { statusText.text = msg }
                    }
                }
                statusText.text = "Mengunggah file paket ke MediaFire..."
                val mediafireLink = withContext(Dispatchers.IO) {
                    MediaFireApi.upload(email, password, appId, pkgTmp, item.packageFileName) { done, total ->
                        runOnUiThread {
                            if (total > 0) statusText.text = "Upload paket ke MediaFire ${done * 100 / total}%"
                        }
                    }
                }
                pkgTmp.delete()

                var shortlink: String? = null
                if (safelinkToken.isNotBlank()) {
                    statusText.text = "Membuat shortlink Safelinku..."
                    try {
                        shortlink = withContext(Dispatchers.IO) {
                            SafelinkuApi.createShortlink(safelinkToken, mediafireLink)
                        }
                    } catch (e: Exception) {
                        statusText.text = "Safelinku gagal: ${e.message.orEmpty()} (pakai link MediaFire)"
                    }
                }

                // 2. Video MP4 lewat stream job.
                MediaFireBridge.downloadVideo(this@AddonActivity, item, videoFile) { msg ->
                    runOnUiThread { statusText.text = msg }
                }

                // 3. Thumbnail 16:9 (1280x720).
                statusText.text = "Menyiapkan thumbnail 16:9..."
                var thumbPath: String? = null
                val thumbSrc = MediaFireBridge.downloadThumbnail(this@AddonActivity, item, thumbTmp)
                if (thumbSrc != null) {
                    try {
                        val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(thumbSrc.absolutePath) }
                        if (bmp != null) {
                            val cropped = withContext(Dispatchers.IO) {
                                val out = ThumbnailEditor.render(
                                    bmp, null, ThumbnailEditor.OUT_W, ThumbnailEditor.OUT_H,
                                    0.5f, 0f, 0f, 0f, 1f, false
                                )
                                ThumbnailEditor.saveJpeg(this@AddonActivity, out, "addon_thumb_${UUID.randomUUID()}.jpg")
                            }
                            thumbPath = UploadQueue.storeThumb(this@AddonActivity, cropped)
                            cropped.delete()
                        }
                    } catch (_: Exception) {
                    }
                }
                thumbTmp.delete()

                val queueItem = QueueItem(
                    videoPath = videoFile.absolutePath,
                    title = item.title,
                    desc = item.description,
                    privacy = "unlisted",
                    addonLink = mediafireLink,
                    addonShortlink = shortlink,
                    descTemplate = "Link download: {link}",
                    thumbPath = thumbPath,
                    watermarkId = null
                )
                UploadQueue.add(this@AddonActivity, queueItem)
                UploadWorker.schedule(this@AddonActivity)
                val next = UploadSchedule.nextSlot()
                statusText.text = "Dijadwalkan: ${item.title}\n" +
                    "Paket: ${item.packageFileName}\n" +
                    "Link: ${shortlink ?: mediafireLink}\n" +
                    "Antrian: ${UploadQueue.count(this@AddonActivity)}. Slot berikutnya: $next"
                Toast.makeText(this@AddonActivity, "Masuk antrian upload", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                videoFile.delete()
                thumbTmp.delete()
                pkgTmp.delete()
                statusText.text = "Gagal menjadwalkan: ${e.message.orEmpty()}"
            } finally {
                progressBar.visibility = View.GONE
                busy = false
                setBusy(false)
            }
        }
    }

    private fun setBusy(b: Boolean) {
        refreshButton.isEnabled = !b
        for (i in 0 until addonList.childCount) addonList.getChildAt(i).isEnabled = !b
    }

    private fun setupBottomNav(current: Int) {
        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        nav.selectedItemId = current
        nav.setOnItemSelectedListener { item ->
            if (item.itemId == current) return@setOnItemSelectedListener true
            val intent = when (item.itemId) {
                R.id.nav_dashboard -> Intent(this, DashboardActivity::class.java)
                R.id.nav_upload -> Intent(this, MainActivity::class.java)
                R.id.nav_addon -> Intent(this, AddonActivity::class.java)
                R.id.nav_watermark -> Intent(this, WatermarkActivity::class.java)
                R.id.nav_description -> Intent(this, DescriptionActivity::class.java)
                else -> null
            } ?: return@setOnItemSelectedListener false
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(intent)
            true
        }
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menuInflater.inflate(R.menu.top_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == R.id.action_settings) {
            startActivity(Intent(this, SettingsActivity::class.java))
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
