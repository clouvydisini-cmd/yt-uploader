package com.gunx.ytuploader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class RawFeaturesActivity : AppCompatActivity() {
    private lateinit var statusText: TextView
    private var mfUri: Uri? = null
    private var mfFileName: String = ""
    private lateinit var filePicker: androidx.activity.result.ActivityResultLauncher<Array<String>>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_raw_features)
        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)

        statusText = findViewById(R.id.statusText)

        filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                mfUri = uri
                mfFileName = queryFileName(uri)
                startMediaFireUpload(uri, mfFileName)
            }
        }

        findViewById<Button>(R.id.openAddonButton).setOnClickListener {
            startActivity(Intent(this, AddonActivity::class.java))
        }
        findViewById<Button>(R.id.openManualUploadButton).apply {
            text = "Upload File ke MediaFire"
            setOnClickListener { filePicker.launch(arrayOf("*/*")) }
        }
        findViewById<Button>(R.id.downloadThumbButton).setOnClickListener { downloadThumbnailDialog() }
        findViewById<Button>(R.id.shortlinkButton).setOnClickListener { shortlinkDialog() }

        setupBottomNav(R.id.nav_description)
    }

    override fun onResume() {
        super.onResume()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_description
    }

    private fun queryFileName(uri: Uri): String {
        var name = "file_upload"
        try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = c.getString(idx) ?: name
                }
            }
        } catch (_: Exception) {
        }
        return name
    }

    private fun safeName(name: String): String {
        val n = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (n.isBlank()) "file_upload" else n.take(120)
    }

    private fun startMediaFireUpload(uri: Uri, name: String) {
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val email = prefs.getString("mf_email", "").orEmpty()
        val appId = prefs.getString("mf_app_id", "42511").orEmpty()
        val savedPassword = prefs.getString("mf_password", "").orEmpty()
        if (email.isEmpty()) {
            statusText.text = "Atur akun MediaFire di Pengaturan dulu"
            return
        }
        if (savedPassword.isNotEmpty()) {
            doMediaFireUpload(email, savedPassword, appId, uri, name)
        } else {
            promptPasswordAndUpload(email, appId, uri, name)
        }
    }

    private fun promptPasswordAndUpload(email: String, appId: String, uri: Uri, name: String) {
        val input = EditText(this).apply {
            hint = "Password MediaFire"
            inputType = InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Password MediaFire")
            .setView(input)
            .setPositiveButton("Upload") { _, _ ->
                val password = input.text.toString()
                if (password.isEmpty()) {
                    statusText.text = "Password wajib diisi"
                    return@setPositiveButton
                }
                getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
                    .putString("mf_password", password).apply()
                doMediaFireUpload(email, password, appId, uri, name)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun doMediaFireUpload(email: String, password: String, appId: String, uri: Uri, name: String) {
        statusText.text = "Menyiapkan file MediaFire..."
        lifecycleScope.launch {
            val tmpDir = File(filesDir, "tmp").apply { mkdirs() }
            val tmp = File(tmpDir, "mf_" + safeName(name))
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri).use { input ->
                        if (input == null) throw IOException("File tidak bisa dibaca")
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    }
                }
                statusText.text = "Mengunggah ke MediaFire..."
                val link = withContext(Dispatchers.IO) {
                    MediaFireApi.upload(email, password, appId, tmp, name) { done, total ->
                        runOnUiThread {
                            if (total > 0) statusText.text = "Upload MediaFire ${done * 100 / total}%"
                        }
                    }
                }
                var shortlink: String? = null
                var shortlinkError = ""
                val token = getSharedPreferences("prefs", Context.MODE_PRIVATE).getString("safelink_api_token", "").orEmpty()
                if (token.isNotEmpty()) {
                    statusText.text = "Membuat shortlink Safelinku..."
                    try {
                        shortlink = withContext(Dispatchers.IO) {
                            SafelinkuApi.createShortlink(token, link)
                        }
                    } catch (e: Exception) {
                        shortlinkError = e.message.orEmpty()
                    }
                }
                val out = StringBuilder("MediaFire: ").append(link)
                if (shortlink != null) out.append("\nSafelinku: ").append(shortlink)
                if (token.isNotEmpty() && shortlink == null) {
                    out.append("\nSafelinku gagal: ").append(shortlinkError)
                }
                statusText.text = out.toString()
                Toast.makeText(this@RawFeaturesActivity, "Upload MediaFire selesai", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                statusText.text = "Gagal MediaFire: ${e.message.orEmpty()}"
            } finally {
                tmp.delete()
            }
        }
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