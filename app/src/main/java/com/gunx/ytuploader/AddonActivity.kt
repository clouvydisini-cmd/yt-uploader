package com.gunx.ytuploader

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.View
import android.widget.Button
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
                    "Tidak ada addon dengan source video."
                } else {
                    "${items.size} addon punya source video. Klik nama untuk menjadwalkan upload."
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
            val btn = Button(this).apply {
                text = item.title
                isAllCaps = false
                setOnClickListener { confirmSchedule(item) }
            }
            addonList.addView(btn)
        }
    }

    private fun confirmSchedule(item: AddonItem) {
        if (busy) return
        AlertDialog.Builder(this)
            .setTitle("Jadwalkan upload?")
            .setMessage("Addon: ${item.title}\n\nVideo akan diunduh lalu masuk antrian upload otomatis di jam rame.")
            .setPositiveButton("Jadwalkan") { _, _ -> scheduleAddon(item) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun scheduleAddon(item: AddonItem) {
        if (busy) return
        busy = true
        setBusy(true)
        progressBar.visibility = View.VISIBLE
        statusText.text = "Menyiapkan: ${item.title}"

        lifecycleScope.launch {
            val videoDir = File(filesDir, "queue_videos").apply { mkdirs() }
            val videoFile = File(videoDir, "${UUID.randomUUID()}.mp4")
            val thumbTmp = File(cacheDir, "addon_thumb_${UUID.randomUUID()}.img")
            try {
                MediaFireBridge.downloadVideo(this@AddonActivity, item, videoFile) { msg ->
                    runOnUiThread { statusText.text = msg }
                }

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

                val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
                val item2 = QueueItem(
                    videoPath = videoFile.absolutePath,
                    title = item.title,
                    desc = item.description,
                    privacy = "unlisted",
                    addonLink = "",
                    addonShortlink = null,
                    descTemplate = "Link download: {link}",
                    thumbPath = thumbPath,
                    watermarkId = null
                )
                UploadQueue.add(this@AddonActivity, item2)
                UploadWorker.schedule(this@AddonActivity)
                val next = UploadSchedule.nextSlot()
                statusText.text = "Dijadwalkan: ${item.title}\nAntrian: ${UploadQueue.count(this@AddonActivity)}. Slot berikutnya: $next"
                Toast.makeText(this@AddonActivity, "Masuk antrian upload", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                videoFile.delete()
                thumbTmp.delete()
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
