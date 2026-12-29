package com.gunx.ytuploader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class RawFeaturesActivity : AppCompatActivity() {
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_raw_features)
        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)

        statusText = findViewById(R.id.statusText)

        findViewById<Button>(R.id.openAddonButton).setOnClickListener {
            startActivity(Intent(this, AddonActivity::class.java))
        }
        findViewById<Button>(R.id.openManualUploadButton).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
        }
        findViewById<Button>(R.id.downloadThumbButton).setOnClickListener { downloadThumbnailDialog() }
        findViewById<Button>(R.id.shortlinkButton).setOnClickListener { shortlinkDialog() }

        setupBottomNav(R.id.nav_description)
    }

    override fun onResume() {
        super.onResume()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_description
    }

    private fun downloadThumbnailDialog() {
        val input = EditText(this).apply {
            hint = "https://.../thumbnail.jpg"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this)
            .setTitle("Unduh Thumbnail")
            .setView(input)
            .setPositiveButton("Unduh") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isBlank()) return@setPositiveButton
                lifecycleScope.launch {
                    try {
                        statusText.text = "Mengunduh thumbnail..."
                        val dir = StoragePaths.thumbnail(this@RawFeaturesActivity).apply { mkdirs() }
                        val name = url.substringAfterLast('/').substringBefore('?').ifBlank { "thumbnail.jpg" }
                        val dest = File(dir, name)
                        withContext(Dispatchers.IO) {
                            val req = okhttp3.Request.Builder().url(url).build()
                            okhttp3.OkHttpClient().newCall(req).execute().use { resp ->
                                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                                resp.body?.byteStream()?.use { input ->
                                    dest.outputStream().use { out -> input.copyTo(out) }
                                }
                            }
                        }
                        statusText.text = "Selesai: ${dest.absolutePath}"
                        Toast.makeText(this@RawFeaturesActivity, "Thumbnail tersimpan", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        statusText.text = "Gagal: ${e.message.orEmpty()}"
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun shortlinkDialog() {
        val input = EditText(this).apply {
            hint = "https://link-mediafire..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this)
            .setTitle("Buat Shortlink Safelinku")
            .setView(input)
            .setPositiveButton("Buat") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isBlank()) return@setPositiveButton
                val token = getSharedPreferences("prefs", Context.MODE_PRIVATE)
                    .getString("safelink_api_token", "").orEmpty()
                if (token.isBlank()) {
                    Toast.makeText(this, "Token Safelinku kosong di Pengaturan", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    try {
                        statusText.text = "Membuat shortlink..."
                        val short = withContext(Dispatchers.IO) { SafelinkuApi.createShortlink(token, url) }
                        statusText.text = short
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("shortlink", short))
                        Toast.makeText(this@RawFeaturesActivity, "Shortlink disalin", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        statusText.text = "Gagal: ${e.message.orEmpty()}"
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun setupBottomNav(current: Int) {
        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        nav.selectedItemId = current
        nav.setOnItemSelectedListener { item ->
            if (item.itemId == current) return@setOnItemSelectedListener true
            val intent = when (item.itemId) {
                R.id.nav_dashboard -> Intent(this, DashboardActivity::class.java)
                R.id.nav_status -> Intent(this, StatusActivity::class.java)
                R.id.nav_addon -> Intent(this, AddonActivity::class.java)
                R.id.nav_watermark -> Intent(this, TemplateHubActivity::class.java)
                R.id.nav_description -> Intent(this, RawFeaturesActivity::class.java)
                else -> null
            } ?: return@setOnItemSelectedListener false
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(intent)
            true
        }
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean = true
}
