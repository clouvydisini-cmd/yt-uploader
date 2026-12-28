package com.example.ytuploader

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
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
    private lateinit var linkInput: EditText
    private lateinit var titleInput: EditText
    private lateinit var descInput: EditText
    private lateinit var privacySpinner: Spinner
    private lateinit var uploadButton: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView
    private lateinit var safelinkCheck: CheckBox
    private lateinit var downloadUrlInput: EditText
    private lateinit var descTemplateInput: EditText
    private lateinit var scheduleText: TextView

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
    private lateinit var autoTagCheck: CheckBox
    private lateinit var templateSpinner: Spinner
    private lateinit var saveTemplateButton: Button

    private var mfUri: Uri? = null
    private var mfFileName: String = ""
    private var thumbUri: Uri? = null

    private var pendingTokenCallback: ((String) -> Unit)? = null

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
        linkInput = findViewById(R.id.linkInput)
        titleInput = findViewById(R.id.titleInput)
        descInput = findViewById(R.id.descInput)
        privacySpinner = findViewById(R.id.privacySpinner)
        uploadButton = findViewById(R.id.uploadButton)
        progressBar = findViewById(R.id.progressBar)
        progressText = findViewById(R.id.progressText)
        safelinkCheck = findViewById(R.id.safelinkCheck)
        downloadUrlInput = findViewById(R.id.downloadUrlInput)
        descTemplateInput = findViewById(R.id.descTemplateInput)
        scheduleText = findViewById(R.id.scheduleText)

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
        autoTagCheck = findViewById(R.id.autoTagCheck)
        templateSpinner = findViewById(R.id.templateSpinner)
        saveTemplateButton = findViewById(R.id.saveTemplateButton)

        privacySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("unlisted", "private", "public")
        )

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
        val password = mfPasswordInputNotAvailable()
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
        // password not persisted; ask via dialog
        // For simplicity, require password input here is not available, so prompt user to use settings? 
        // We'll keep a temporary password field by reading from a dialog.
        promptPasswordAndUpload(email, appId, uri)
    }

    private fun mfPasswordInputNotAvailable(): String = ""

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

                downloadUrlInput.setText(link)
                var shortlink: String? = null
                var shortlinkError = ""
                val token = getSharedPreferences("prefs", Context.MODE_PRIVATE).getString("safelink_api_token", "").orEmpty()
                if (token.isNotEmpty() && safelinkCheck.isChecked) {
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
                if (token.isNotEmpty() && shortlink == null && safelinkCheck.isChecked) {
                    out.append("\nSafelinku gagal: ").append(shortlinkError)
                }
                mfResultText.text = out.toString()
                statusText.text = "MediaFire selesai. Link sudah diisi ke kolom link download."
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
        val link = linkInput.text.toString().trim()
        val title = titleInput.text.toString().trim()
        if (!link.startsWith("http://") && !link.startsWith("https://")) {
            statusText.text = "Link harus diawali http:// atau https://"
            return
        }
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

        val desc = descInput.text.toString()
        val privacy = privacySpinner.selectedItem.toString()
        val safelinkOn = safelinkCheck.isChecked
        val descTemplate = descTemplateInput.text.toString()
        val apiToken = prefs.getString("safelink_api_token", "").orEmpty()
        val downloadUrl = downloadUrlInput.text.toString().trim()
        val autoTag = autoTagCheck.isChecked

        if (safelinkOn) {
            if (apiToken.isEmpty()) {
                statusText.text = "Token API Safelinku wajib diisi di Pengaturan"
                return
            }
            if (!downloadUrl.startsWith("http://") && !downloadUrl.startsWith("https://")) {
                statusText.text = "Link download yang mau diperpendek harus diawali http:// atau https://"
                return
            }
            prefs.edit().putString("safelink_api_token", apiToken).apply()
        }

        setBusy(true)
        statusText.text = "Menyiapkan upload ke YouTube..."
        val stored = getStoredToken()
        if (stored != null) {
            runUpload(stored, link, title, desc, privacy, safelinkOn, apiToken, downloadUrl, descTemplate, autoTag)
        } else {
            statusText.text = "Minta izin upload ke YouTube..."
            requestToken { token ->
                saveToken(token)
                runUpload(token, link, title, desc, privacy, safelinkOn, apiToken, downloadUrl, descTemplate, autoTag)
            }
        }
    }

    private fun runUpload(
        token: String,
        link: String,
        title: String,
        desc: String,
        privacy: String,
        safelinkOn: Boolean,
        apiToken: String,
        downloadUrl: String,
        descTemplate: String,
        autoTag: Boolean
    ) {
        lifecycleScope.launch {
            val tmp = File(cacheDir, "video_to_upload")
            try {
                var shortlink: String? = null
                if (safelinkOn) {
                    statusText.text = "Membuat shortlink Safelinku..."
                    progressBar.isIndeterminate = true
                    progressText.text = "Safelinku"
                    shortlink = withContext(Dispatchers.IO) {
                        SafelinkuApi.createShortlink(apiToken, downloadUrl)
                    }
                }

                val keyword = title.ifBlank { deriveName(link) }
                val fullDesc = buildDescription(desc, shortlink, descTemplate, autoTag, keyword)

                statusText.text = "Mengunduh video..."
                progressBar.isIndeterminate = true
                val downloaded = withContext(Dispatchers.IO) {
                    Uploader.download(link, tmp) { done, total ->
                        runOnUiThread { updateProgress("Mengunduh", done, total) }
                    }
                }

                statusText.text = "Mengunggah ke YouTube..."
                progressBar.isIndeterminate = true
                val videoId = withContext(Dispatchers.IO) {
                    Uploader.upload(
                        token, tmp, downloaded.first, title, fullDesc, privacy
                    ) { done, total ->
                        runOnUiThread { updateProgress("Mengunggah", done, total) }
                    }
                }

                val tu = thumbUri
                if (tu != null) {
                    statusText.text = "Mengunggah thumbnail..."
                    try {
                        val tmpThumb = File(cacheDir, "thumb_to_upload.png")
                        withContext(Dispatchers.IO) {
                            contentResolver.openInputStream(tu).use { input ->
                                if (input != null) tmpThumb.outputStream().use { out -> input.copyTo(out) }
                            }
                        }
                        val bmp = BitmapFactory.decodeFile(tmpThumb.absolutePath)
                        if (bmp != null) {
                            val wm = getSelectedWatermark()
                            val finalBmp = if (wm != null) WatermarkManager.apply(bmp, wm) else bmp
                            val outFile = WatermarkManager.saveBitmap(this@MainActivity, finalBmp, "thumb_final.png")
                            withContext(Dispatchers.IO) {
                                Uploader.uploadThumbnail(token, videoId, outFile)
                            }
                        }
                        tmpThumb.delete()
                    } catch (e: Exception) {
                        statusText.text = "Video selesai, thumbnail gagal: ${e.message.orEmpty()}"
                    }
                }

                UploadSchedule.recordUpload(getSharedPreferences("prefs", Context.MODE_PRIVATE))
                UploadHistory.add(this@MainActivity, title, videoId, shortlink)
                updateScheduleText()

                progressBar.isIndeterminate = false
                progressBar.progress = 100
                progressText.text = "100%"
                statusText.text = if (shortlink == null) {
                    "Selesai: https://youtu.be/$videoId"
                } else {
                    "Selesai: https://youtu.be/$videoId\nSafelinku: $shortlink"
                }
            } catch (e: Exception) {
                statusText.text = "Gagal: ${e.message.orEmpty()}"
            } finally {
                tmp.delete()
                progressBar.isIndeterminate = false
                setBusy(false)
            }
        }
    }

    private fun deriveName(link: String): String {
        return link.substringAfterLast('/').substringBefore('?').substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9 _-]"), " ").trim()
    }

    private fun buildDescription(desc: String, shortlink: String?, template: String, autoTag: Boolean, keyword: String): String {
        var base = desc
        if (shortlink != null) {
            val t = template.ifBlank { "Link download: {link}" }
            val line = if (t.contains("{link}")) t.replace("{link}", shortlink) else "$t $shortlink"
            base = if (base.isBlank()) line else base.trimEnd() + "\n\n" + line
        }
        if (autoTag) {
            base = HashtagGenerator.fillDescription(base, keyword)
        }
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
        val link = linkInput.text.toString().trim()
        val title = titleInput.text.toString().trim()
        if (!link.startsWith("http://") && !link.startsWith("https://")) {
            statusText.text = "Link harus diawali http:// atau https://"
            return
        }
        if (title.isEmpty()) {
            statusText.text = "Judul wajib diisi"
            return
        }
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val desc = descInput.text.toString()
        val privacy = privacySpinner.selectedItem.toString()
        val safelinkOn = safelinkCheck.isChecked
        val apiToken = prefs.getString("safelink_api_token", "").orEmpty()
        val downloadUrl = downloadUrlInput.text.toString().trim()
        val descTemplate = descTemplateInput.text.toString()
        val autoTag = autoTagCheck.isChecked

        if (safelinkOn) {
            if (apiToken.isEmpty()) {
                statusText.text = "Token API Safelinku wajib diisi di Pengaturan"
                return
            }
            if (!downloadUrl.startsWith("http://") && !downloadUrl.startsWith("https://")) {
                statusText.text = "Link download yang mau diperpendek harus diawali http:// atau https://"
                return
            }
        }

        var thumbPath: String? = null
        val tu = thumbUri
        if (tu != null) {
            try {
                val tmpThumb = File(cacheDir, "thumb_queue.png")
                contentResolver.openInputStream(tu).use { input ->
                    if (input != null) tmpThumb.outputStream().use { out -> input.copyTo(out) }
                }
                thumbPath = UploadQueue.storeThumb(this, tmpThumb)
                tmpThumb.delete()
            } catch (e: Exception) {
                statusText.text = "Gagal menyiapkan thumbnail: ${e.message.orEmpty()}"
                return
            }
        }

        val item = QueueItem(
            link = link,
            title = title,
            desc = desc,
            privacy = privacy,
            safelinkOn = safelinkOn,
            apiToken = apiToken,
            downloadUrl = downloadUrl,
            descTemplate = descTemplate,
            autoTag = autoTag,
            thumbPath = thumbPath,
            watermarkId = getSelectedWatermark()?.id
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
        linkInput.isEnabled = !busy
        titleInput.isEnabled = !busy
        descInput.isEnabled = !busy
        privacySpinner.isEnabled = !busy
        safelinkCheck.isEnabled = !busy
        downloadUrlInput.isEnabled = !busy
        descTemplateInput.isEnabled = !busy
        mfPickButton.isEnabled = !busy
        mfUploadButton.isEnabled = !busy
        thumbButton.isEnabled = !busy
    }

    private fun setupBottomNav(current: Int) {
        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        nav.selectedItemId = current
        nav.setOnItemSelectedListener { item ->
            if (item.itemId == current) return@setOnItemSelectedListener true
            val intent = when (item.itemId) {
                R.id.nav_dashboard -> Intent(this, DashboardActivity::class.java)
                R.id.nav_upload -> Intent(this, MainActivity::class.java)
                R.id.nav_watermark -> Intent(this, WatermarkActivity::class.java)
                R.id.nav_description -> Intent(this, DescriptionActivity::class.java)
                else -> null
            } ?: return@setOnItemSelectedListener false
            intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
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
