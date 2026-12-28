package com.gunx.ytuploader

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var titleInput: EditText
    private lateinit var descInput: EditText
    private lateinit var privacySpinner: Spinner
    private lateinit var uploadButton: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView
    private lateinit var descTemplateInput: EditText
    private lateinit var scheduleText: TextView

    private lateinit var videoButton: Button
    private lateinit var videoText: TextView

    private lateinit var mfPickButton: Button
    private lateinit var mfUploadButton: Button
    private lateinit var mfFileText: TextView
    private lateinit var mfResultText: TextView
    private lateinit var queueButton: Button
    private lateinit var processQueueButton: Button
    private lateinit var queueCountText: TextView

    private lateinit var thumbButton: Button
    private lateinit var thumbText: TextView
    private lateinit var watermarkSpinner: Spinner
    private lateinit var templateSpinner: Spinner
    private lateinit var saveTemplateButton: Button

    private var videoPath: String? = null
    private var videoFileName: String = ""
    private var thumbUri: Uri? = null
    private var mfUri: Uri? = null
    private var mfFileName: String = ""
    private var addonLink: String = ""
    private var addonShortlink: String? = null
    private var preparedThumbFile: File? = null

    private var pendingTokenCallback: ((String) -> Unit)? = null

    private val videoPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val name = queryFileName(uri)
                val safe = safeName(name)
                val tmp = File(cacheDir, "video_pick_$safe")
                try {
                    contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    }
                    videoPath = tmp.absolutePath
                    videoFileName = name
                    videoText.text = "Video: $name"
                } catch (e: Exception) {
                    statusText.text = "Gagal baca video: ${e.message.orEmpty()}"
                }
            }
        }

    private val filePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                mfUri = uri
                mfFileName = queryFileName(uri)
                mfFileText.text = "File: $mfFileName"
                mfResultText.text = ""
            }
        }

    private val thumbPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                thumbUri = uri
                preparedThumbFile = null
                thumbText.text = "Thumbnail: ${queryFileName(uri)}"
            }
        }

    private val authorizationLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            try {
                val authResult: AuthorizationResult = Identity.getAuthorizationClient(this)
                    .getAuthorizationResultFromIntent(result.data)
                val token = authResult.accessToken
                if (token == null) {
                    statusText.text = "Login gagal: token kosong"
                    pendingTokenCallback = null
                    setBusy(false)
                    return@registerForActivityResult
                }
                val callback = pendingTokenCallback
                pendingTokenCallback = null
                callback?.invoke(token)
            } catch (e: ApiException) {
                pendingTokenCallback = null
                setBusy(false)
                statusText.text = "Login gagal: ${e.message}"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        statusText = findViewById(R.id.statusText)
        titleInput = findViewById(R.id.titleInput)
        descInput = findViewById(R.id.descInput)
        privacySpinner = findViewById(R.id.privacySpinner)
        uploadButton = findViewById(R.id.uploadButton)
        progressBar = findViewById(R.id.progressBar)
        progressText = findViewById(R.id.progressText)
        descTemplateInput = findViewById(R.id.descTemplateInput)
        scheduleText = findViewById(R.id.scheduleText)

        videoButton = findViewById(R.id.videoButton)
        videoText = findViewById(R.id.videoText)

        mfPickButton = findViewById(R.id.mfPickButton)
        mfUploadButton = findViewById(R.id.mfUploadButton)
        mfFileText = findViewById(R.id.mfFileText)
        mfResultText = findViewById(R.id.mfResultText)
        queueButton = findViewById(R.id.queueButton)
        processQueueButton = findViewById(R.id.processQueueButton)
        queueCountText = findViewById(R.id.queueCountText)

        thumbButton = findViewById(R.id.thumbButton)
        thumbText = findViewById(R.id.thumbText)
        watermarkSpinner = findViewById(R.id.watermarkSpinner)
        templateSpinner = findViewById(R.id.templateSpinner)
        saveTemplateButton = findViewById(R.id.saveTemplateButton)

        privacySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("unlisted", "private", "public")
        )

        videoButton.setOnClickListener { videoPicker.launch(arrayOf("video/*")) }
        mfPickButton.setOnClickListener { filePicker.launch(arrayOf("*/*")) }
        mfUploadButton.setOnClickListener { startMediaFireUpload() }
        thumbButton.setOnClickListener { thumbPicker.launch(arrayOf("image/*")) }
        uploadButton.setOnClickListener { startUpload() }
        queueButton.setOnClickListener { addToQueue() }
        processQueueButton.setOnClickListener { processQueueNow() }
        saveTemplateButton.setOnClickListener { saveTemplate() }

        templateSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position > 0) {
                    val templates = loadTemplates()
                    val idx = position - 1
                    if (idx < templates.size) descInput.setText(templates[idx])
                }
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        refreshWatermarkSpinner()
        refreshTemplateSpinner()
        updateScheduleText()
        updateQueueCount()
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        setupBottomNav(R.id.nav_upload)
    }

    override fun onResume() {
        super.onResume()
        updateScheduleText()
        refreshWatermarkSpinner()
        refreshTemplateSpinner()
        updateQueueCount()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_upload
    }

    private fun updateScheduleText() {
        scheduleText.text = UploadSchedule.summary(getSharedPreferences("prefs", Context.MODE_PRIVATE))
    }

    private fun queryFileName(uri: Uri): String {
        var name = "file_upload"
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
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

    private fun getStoredToken(): String? {
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val t = prefs.getString("yt_access_token", "").orEmpty()
        val time = prefs.getLong("yt_token_time", 0L)
        if (t.isNotEmpty() && System.currentTimeMillis() - time < 50L * 60 * 1000) return t
        val rt = prefs.getString("yt_refresh_token", "").orEmpty()
        val clientId = prefs.getString("oauth_client_id", "").orEmpty()
        if (rt.isNotEmpty() && clientId.isNotEmpty()) {
            try {
                val body = okhttp3.FormBody.Builder()
                    .add("client_id", clientId)
                    .add("refresh_token", rt)
                    .add("grant_type", "refresh_token").build()
                val req = okhttp3.Request.Builder().url("https://oauth2.googleapis.com/token").post(body).build()
                okhttp3.OkHttpClient().newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val json = org.json.JSONObject(resp.body?.string().orEmpty())
                        val nt = json.optString("access_token")
                        if (nt.isNotBlank()) {
                            prefs.edit().putString("yt_access_token", nt).putLong("yt_token_time", System.currentTimeMillis()).apply()
                            return nt
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun saveToken(token: String) {
        getSharedPreferences("prefs", Context.MODE_PRIVATE)
            .edit().putString("yt_access_token", token).putLong("yt_token_time", System.currentTimeMillis()).apply()
    }

    private fun loadTemplates(): List<String> {
        val raw = getSharedPreferences("prefs", Context.MODE_PRIVATE).getString("desc_templates", "[]").orEmpty()
        val list = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) list.add(arr.getString(i))
        } catch (_: Exception) {
        }
        return list
    }

    private fun refreshTemplateSpinner() {
        val templates = loadTemplates()
        val items = mutableListOf("Manual (ketik sendiri)")
        items += templates.map { it.take(40) }
        templateSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
    }

    private fun saveTemplate() {
        val t = descInput.text.toString().trim()
        if (t.isEmpty()) {
            statusText.text = "Deskripsi kosong, tidak disimpan"
            return
        }
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val arr = JSONArray(prefs.getString("desc_templates", "[]").orEmpty())
        arr.put(t)
        prefs.edit().putString("desc_templates", arr.toString()).apply()
        refreshTemplateSpinner()
        statusText.text = "Template deskripsi disimpan."
    }

    private fun refreshWatermarkSpinner() {
        val list = WatermarkManager.load(this)
        val items = mutableListOf("Tanpa watermark")
        items += list.map { it.name }
        watermarkSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
    }

    private fun getSelectedWatermark(): Watermark? {
        val pos = watermarkSpinner.selectedItemPosition
        if (pos <= 0) return null
        val list = WatermarkManager.load(this)
        val idx = pos - 1
        return if (idx < list.size) list[idx] else null
    }

    private fun startMediaFireUpload() {
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val email = prefs.getString("mf_email", "").orEmpty()
        val appId = prefs.getString("mf_app_id", "42511").orEmpty()
        val uri = mfUri
        if (uri == null) {
            statusText.text = "Pilih file dulu"
            return
        }
        if (email.isEmpty()) {
            statusText.text = "Atur akun MediaFire di Pengaturan dulu"
            return
        }
        promptPasswordAndUpload(email, appId, uri)
    }

    private fun promptPasswordAndUpload(email: String, appId: String, uri: Uri) {
        val input = EditText(this).apply { hint = "Password MediaFire"; inputType = android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        android.app.AlertDialog.Builder(this)
            .setTitle("Password MediaFire")
            .setView(input)
            .setPositiveButton("Upload") { _, _ ->
                val password = input.text.toString()
                if (password.isEmpty()) {
                    statusText.text = "Password wajib diisi"
                    return@setPositiveButton
                }
                doMediaFireUpload(email, password, appId, uri)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun doMediaFireUpload(email: String, password: String, appId: String, uri: Uri) {
        val name = mfFileName.ifEmpty { "file_upload" }
        setMfBusy(true)
        statusText.text = "Menyiapkan file MediaFire..."
        lifecycleScope.launch {
            val tmp = File(cacheDir, "mf_" + safeName(name))
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri).use { input ->
                        if (input == null) throw IOException("File tidak bisa dibaca")
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    }
                }

                statusText.text = "Mengunggah ke MediaFire..."
                progressBar.isIndeterminate = true
                progressText.text = "MediaFire"
                val link = withContext(Dispatchers.IO) {
                    MediaFireApi.upload(email, password, appId, tmp, name) { done, total ->
                        runOnUiThread { updateProgress("MediaFire", done, total) }
                    }
                }

                addonLink = link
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

                addonShortlink = shortlink
                val out = StringBuilder("MediaFire: ").append(link)
                if (shortlink != null) out.append("\nSafelinku: ").append(shortlink)
                if (token.isNotEmpty() && shortlink == null) {
                    out.append("\nSafelinku gagal: ").append(shortlinkError)
                }
                mfResultText.text = out.toString()
                statusText.text = "MediaFire selesai. Link sudah siap untuk deskripsi."
                progressBar.isIndeterminate = false
                progressBar.progress = 100
                progressText.text = "100%"
            } catch (e: Exception) {
                statusText.text = "Gagal MediaFire: ${e.message.orEmpty()}"
            } finally {
                tmp.delete()
                progressBar.isIndeterminate = false
                setMfBusy(false)
            }
        }
    }

    private fun setMfBusy(busy: Boolean) {
        mfPickButton.isEnabled = !busy
        mfUploadButton.isEnabled = !busy
    }

    private fun requestToken(onToken: (String) -> Unit) {
        val scopes = listOf(
            Scope("https://www.googleapis.com/auth/youtube.upload"),
            Scope("https://www.googleapis.com/auth/youtube.readonly")
        )
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(scopes)
            .build()

        Identity.getAuthorizationClient(this).authorize(request)
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    pendingTokenCallback = onToken
                    val pendingIntent = result.pendingIntent
                    if (pendingIntent == null) {
                        pendingTokenCallback = null
                        setBusy(false)
                        statusText.text = "Login gagal: tidak ada layar izin"
                    } else {
                        authorizationLauncher.launch(
                            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                        )
                    }
                } else {
                    val token = result.accessToken
                    if (token == null) {
                        setBusy(false)
                        statusText.text = "Login gagal: token kosong"
                    } else {
                        onToken(token)
                    }
                }
            }
            .addOnFailureListener { e ->
                setBusy(false)
                statusText.text = "Login gagal: ${e.message}"
            }
    }

    private fun startUpload() {
        val vp = videoPath
        val videoFile = if (vp != null) File(vp) else null
        if (videoFile == null || !videoFile.exists()) {
            statusText.text = "Pilih video dulu"
            return
        }
        val title = titleInput.text.toString().trim()
        if (title.isEmpty()) {
            statusText.text = "Judul wajib diisi"
            return
        }

        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        if (UploadSchedule.uploadsToday(prefs) >= UploadSchedule.slots.size) {
            statusText.text = "Limit ${UploadSchedule.slots.size} upload/hari sudah tercapai. " +
                "Slot berikutnya: ${UploadSchedule.nextSlot()}"
            updateScheduleText()
            return
        }

        prepareThumbnail {
            startUploadAfterThumb(videoFile, title)
        }
    }

    /** Tampilkan popup crop/watermark 16:9 bila thumbnail dipilih, lalu lanjut. */
    private fun prepareThumbnail(onReady: () -> Unit) {
        val tu = thumbUri
        if (tu == null) {
            preparedThumbFile = null
            onReady()
            return
        }
        val bmp = ThumbnailEditor.loadBitmap(this, tu)
        if (bmp == null) {
            statusText.text = "Thumbnail tidak bisa dibaca sebagai gambar"
            return
        }
        val wm = getSelectedWatermark()
        ThumbnailEditor.showPreviewDialog(this, bmp, wm) { file ->
            if (file == null) {
                statusText.text = "Dibatalkan."
                return@showPreviewDialog
            }
            preparedThumbFile = file
            onReady()
        }
    }

    private fun startUploadAfterThumb(videoFile: File, title: String) {
        val desc = descInput.text.toString()
        val privacy = privacySpinner.selectedItem.toString()
        val descTemplate = descTemplateInput.text.toString()

        setBusy(true)
        statusText.text = "Menyiapkan upload ke YouTube..."
        val stored = getStoredToken()
        if (stored != null) {
            runUpload(stored, videoFile, title, desc, privacy, descTemplate)
        } else {
            statusText.text = "Minta izin upload ke YouTube..."
            requestToken { token ->
                saveToken(token)
                runUpload(token, videoFile, title, desc, privacy, descTemplate)
            }
        }
    }

    private fun runUpload(
        token: String,
        videoFile: File,
        title: String,
        desc: String,
        privacy: String,
        descTemplate: String
    ) {
        lifecycleScope.launch {
            try {
                val keyword = title.ifBlank { videoFileName }
                val linkForDesc = addonShortlink ?: addonLink.takeIf { it.isNotBlank() }
                val fullDesc = buildDescription(desc, linkForDesc, descTemplate, keyword)

                statusText.text = "Mengunggah video..."
                progressBar.isIndeterminate = true
                val mime = mimeFor(videoFile.name)
                val videoId = withContext(Dispatchers.IO) {
                    Uploader.upload(
                        token, videoFile, mime, title, fullDesc, privacy
                    ) { done, total ->
                        runOnUiThread { updateProgress("Mengunggah", done, total) }
                    }
                }

                val tf = preparedThumbFile
                if (tf != null && tf.exists()) {
                    statusText.text = "Mengunggah thumbnail..."
                    try {
                        withContext(Dispatchers.IO) {
                            Uploader.uploadThumbnail(token, videoId, tf)
                        }
                        statusText.text = "Thumbnail terpasang."
                    } catch (e: Exception) {
                        statusText.text = "Video selesai, thumbnail gagal: ${e.message.orEmpty()} (channel YT harus terverifikasi untuk thumbnail custom)"
                    } finally {
                        tf.delete()
                    }
                } else {
                    statusText.text = "Tidak ada thumbnail dipilih."
                }
                preparedThumbFile = null

                UploadSchedule.recordUpload(getSharedPreferences("prefs", Context.MODE_PRIVATE))
                UploadHistory.add(this@MainActivity, title, videoId, addonShortlink)
                updateScheduleText()

                progressBar.isIndeterminate = false
                progressBar.progress = 100
                progressText.text = "100%"
                val linkNote = if (linkForDesc != null) " (link download masuk deskripsi)" else " (tidak ada link download di deskripsi)"
                statusText.text = "Selesai: https://youtu.be/$videoId$linkNote"
            } catch (e: Exception) {
                statusText.text = "Gagal: ${e.message.orEmpty()}"
            } finally {
                progressBar.isIndeterminate = false
                setBusy(false)
            }
        }
    }

    private fun mimeFor(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".mov") -> "video/quicktime"
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".mkv") -> "video/x-matroska"
            else -> "video/mp4"
        }
    }

    private fun buildDescription(desc: String, shortlink: String?, template: String, keyword: String): String {
        var base = desc
        if (shortlink != null) {
            val t = template.ifBlank { "Link download: {link}" }
            val line = if (t.contains("{link}")) t.replace("{link}", shortlink) else "$t $shortlink"
            base = if (base.isBlank()) line else base.trimEnd() + "\n\n" + line
        }
        base = HashtagGenerator.fillDescription(base, keyword)
        return base
    }

    private fun updateProgress(label: String, done: Long, total: Long) {
        if (total <= 0) {
            progressBar.isIndeterminate = true
            progressText.text = label
            return
        }
        progressBar.isIndeterminate = false
        val pct = (done * 100 / total).toInt().coerceIn(0, 100)
        progressBar.progress = pct
        progressText.text = "$label $pct%"
    }

    private fun addToQueue() {
        val vp = videoPath
        val videoFile = if (vp != null) File(vp) else null
        if (videoFile == null || !videoFile.exists()) {
            statusText.text = "Pilih video dulu"
            return
        }
        val title = titleInput.text.toString().trim()
        if (title.isEmpty()) {
            statusText.text = "Judul wajib diisi"
            return
        }
        prepareThumbnail {
            addToQueueAfterThumb(videoFile, title)
        }
    }

    private fun addToQueueAfterThumb(videoFile: File, title: String) {
        val desc = descInput.text.toString()
        val privacy = privacySpinner.selectedItem.toString()
        val descTemplate = descTemplateInput.text.toString()

        var thumbPath: String? = null
        val tf = preparedThumbFile
        if (tf != null && tf.exists()) {
            try {
                thumbPath = UploadQueue.storeThumb(this, tf)
            } catch (e: Exception) {
                statusText.text = "Gagal menyiapkan thumbnail: ${e.message.orEmpty()}"
                return
            } finally {
                tf.delete()
            }
        }
        preparedThumbFile = null

        val ext = videoFile.name.substringAfterLast('.', "mp4")
        val storedVideo = UploadQueue.storeVideo(this, videoFile, ext)

        val item = QueueItem(
            videoPath = storedVideo,
            title = title,
            desc = desc,
            privacy = privacy,
            addonLink = addonLink,
            addonShortlink = addonShortlink,
            descTemplate = descTemplate,
            thumbPath = thumbPath,
            watermarkId = null
        )
        UploadQueue.add(this, item)
        UploadWorker.schedule(this)
        updateQueueCount()
        statusText.text = "Ditambahkan ke antrian. Akan upload otomatis di jam rame."
    }

    private fun processQueueNow() {
        val req = OneTimeWorkRequestBuilder<UploadWorker>().build()
        WorkManager.getInstance(this).enqueue(req)
        statusText.text = "Memproses antrian..."
    }

    private fun updateQueueCount() {
        queueCountText.text = "Antrian: ${UploadQueue.count(this)}"
    }

    private fun setBusy(busy: Boolean) {
        uploadButton.isEnabled = !busy
        videoButton.isEnabled = !busy
        titleInput.isEnabled = !busy
        descInput.isEnabled = !busy
        privacySpinner.isEnabled = !busy
        mfPickButton.isEnabled = !busy
        mfUploadButton.isEnabled = !busy
        thumbButton.isEnabled = !busy
        templateSpinner.isEnabled = !busy
        saveTemplateButton.isEnabled = !busy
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
