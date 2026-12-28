package com.example.ytuploader

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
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
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    private lateinit var apiTokenInput: EditText
    private lateinit var downloadUrlInput: EditText
    private lateinit var descTemplateInput: EditText
    private lateinit var scheduleText: TextView
    private lateinit var mfEmailInput: EditText
    private lateinit var mfPasswordInput: EditText
    private lateinit var mfAppIdInput: EditText
    private lateinit var mfPickButton: Button
    private lateinit var mfUploadButton: Button
    private lateinit var mfFileText: TextView
    private lateinit var mfResultText: TextView

    private var mfUri: Uri? = null
    private var mfFileName: String = ""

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

        statusText = findViewById(R.id.statusText)
        linkInput = findViewById(R.id.linkInput)
        titleInput = findViewById(R.id.titleInput)
        descInput = findViewById(R.id.descInput)
        privacySpinner = findViewById(R.id.privacySpinner)
        uploadButton = findViewById(R.id.uploadButton)
        progressBar = findViewById(R.id.progressBar)
        progressText = findViewById(R.id.progressText)
        safelinkCheck = findViewById(R.id.safelinkCheck)
        apiTokenInput = findViewById(R.id.apiTokenInput)
        downloadUrlInput = findViewById(R.id.downloadUrlInput)
        descTemplateInput = findViewById(R.id.descTemplateInput)
        scheduleText = findViewById(R.id.scheduleText)
        mfEmailInput = findViewById(R.id.mfEmailInput)
        mfPasswordInput = findViewById(R.id.mfPasswordInput)
        mfAppIdInput = findViewById(R.id.mfAppIdInput)
        mfPickButton = findViewById(R.id.mfPickButton)
        mfUploadButton = findViewById(R.id.mfUploadButton)
        mfFileText = findViewById(R.id.mfFileText)
        mfResultText = findViewById(R.id.mfResultText)

        privacySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("unlisted", "private", "public")
        )

        apiTokenInput.setText(
            getSharedPreferences("prefs", Context.MODE_PRIVATE)
                .getString("safelink_api_token", "").orEmpty()
        )

        val savedPrefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        mfEmailInput.setText(savedPrefs.getString("mf_email", "").orEmpty())
        mfAppIdInput.setText(savedPrefs.getString("mf_app_id", "42511").orEmpty())

        uploadButton.setOnClickListener { startUpload() }
        mfPickButton.setOnClickListener { filePicker.launch(arrayOf("*/*")) }
        mfUploadButton.setOnClickListener { startMediaFireUpload() }
        updateScheduleText()
    }

    override fun onResume() {
        super.onResume()
        updateScheduleText()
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

    /** Upload file yang dipilih ke MediaFire, lalu buat shortlink Safelinku kalau token ada. */
    private fun startMediaFireUpload() {
        val email = mfEmailInput.text.toString().trim()
        val password = mfPasswordInput.text.toString()
        val appId = mfAppIdInput.text.toString().trim().ifEmpty { "42511" }
        val uri = mfUri
        if (uri == null) {
            statusText.text = "Pilih file dulu"
            return
        }
        if (email.isEmpty() || password.isEmpty()) {
            statusText.text = "Email dan password MediaFire wajib diisi"
            return
        }

        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val token = apiTokenInput.text.toString().trim()
        if (token.isNotEmpty()) prefs.edit().putString("safelink_api_token", token).apply()
        prefs.edit().putString("mf_email", email).putString("mf_app_id", appId).apply()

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

    /** Minta izin YouTube. Kalau izin sudah ada, token langsung didapat tanpa layar tambahan. */
    private fun requestToken(onToken: (String) -> Unit) {
        val scopes = listOf(Scope("https://www.googleapis.com/auth/youtube.upload"))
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
        val apiToken = apiTokenInput.text.toString().trim()
        val downloadUrl = downloadUrlInput.text.toString().trim()

        if (safelinkOn) {
            if (apiToken.isEmpty()) {
                statusText.text = "Token API Safelinku wajib diisi"
                return
            }
            if (!downloadUrl.startsWith("http://") && !downloadUrl.startsWith("https://")) {
                statusText.text = "Link download yang mau diperpendek harus diawali http:// atau https://"
                return
            }
            prefs.edit().putString("safelink_api_token", apiToken).apply()
        }

        setBusy(true)
        statusText.text = "Minta izin upload ke YouTube..."
        requestToken { token ->
            runUpload(token, link, title, desc, privacy, safelinkOn, apiToken, downloadUrl, descTemplate)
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
        descTemplate: String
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

                val fullDesc = buildDescription(desc, shortlink, descTemplate)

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

                UploadSchedule.recordUpload(getSharedPreferences("prefs", Context.MODE_PRIVATE))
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

    /** Gabungkan deskripsi dengan baris link Safelinku. {link} diganti shortlink. */
    private fun buildDescription(desc: String, shortlink: String?, template: String): String {
        if (shortlink == null) return desc
        val t = template.ifBlank { "Link download: {link}" }
        val line = if (t.contains("{link}")) t.replace("{link}", shortlink) else "$t $shortlink"
        return if (desc.isBlank()) line else desc.trimEnd() + "\n\n" + line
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

    private fun setBusy(busy: Boolean) {
        uploadButton.isEnabled = !busy
        linkInput.isEnabled = !busy
        titleInput.isEnabled = !busy
        descInput.isEnabled = !busy
        privacySpinner.isEnabled = !busy
        safelinkCheck.isEnabled = !busy
        apiTokenInput.isEnabled = !busy
        downloadUrlInput.isEnabled = !busy
        descTemplateInput.isEnabled = !busy
        mfPickButton.isEnabled = !busy
        mfUploadButton.isEnabled = !busy
    }
}
