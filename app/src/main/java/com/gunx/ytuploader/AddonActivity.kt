package com.gunx.ytuploader

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.ScrollView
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
    private lateinit var directDownloadButton: Button
    private lateinit var manualUploadButton: Button
    private lateinit var searchInput: EditText
    private lateinit var categorySpinner: Spinner
    private lateinit var progressBar: ProgressBar
    private lateinit var loadMoreButton: Button

    private var busy = false
    private val loadedItems = mutableListOf<AddonItem>()
    private var nextPage = 1
    private var hasMore = false

    private val categoryOptions = listOf(
        "all" to "Semua",
        "addon" to "Addon",
        "texture" to "Texture/Resource",
        "world" to "World",
        "mashup" to "Mashup"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_addon)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)

        addonList = findViewById(R.id.addonList)
        statusText = findViewById(R.id.statusText)
        refreshButton = findViewById(R.id.refreshButton)
        directDownloadButton = findViewById(R.id.directDownloadButton)
        manualUploadButton = findViewById(R.id.manualUploadButton)
        searchInput = findViewById(R.id.searchInput)
        categorySpinner = findViewById(R.id.categorySpinner)
        progressBar = findViewById(R.id.progressBar)
        loadMoreButton = findViewById(R.id.loadMoreButton)

        categorySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            categoryOptions.map { it.second }
        )

        refreshButton.setOnClickListener { loadAddons() }
        loadMoreButton.setOnClickListener { loadAddons(append = true) }
        directDownloadButton.setOnClickListener { showDirectVidKrakenDialog() }
        manualUploadButton.visibility = View.GONE
        searchInput.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        searchInput.setOnEditorActionListener { _, actionId, event ->
            val isSearch = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == android.view.KeyEvent.KEYCODE_ENTER && event.action == android.view.KeyEvent.ACTION_DOWN)
            if (isSearch) { loadAddons(); true } else false
        }
        categorySpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!busy) loadAddons()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        setupBottomNav(R.id.nav_addon)
    }

    override fun onResume() {
        super.onResume()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_addon
        if (!busy && addonList.childCount == 0) {
            loadAddons()
        }
    }

    private fun loadAddons(append: Boolean = false) {
        if (busy) return
        val query = searchInput.text.toString().trim().takeIf { it.isNotEmpty() }
        val typeFilter = categoryOptions.getOrNull(categorySpinner.selectedItemPosition)?.first ?: "all"
        val page = if (append) nextPage else 1
        if (!append) {
            loadedItems.clear()
            nextPage = 1
            hasMore = false
            addonList.removeAllViews()
            loadMoreButton.visibility = View.GONE
        }
        // Katalog "Semua" mencampur SkinPack (dibuang), jadi minta lebih banyak per halaman.
        val pageLimit = if (typeFilter == "all") 60 else 30
        statusText.text = if (append) "Memuat halaman $page..." else "Memuat katalog..."
        refreshButton.isEnabled = false
        loadMoreButton.isEnabled = false
        progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val result = MediaFireBridge.fetchAddons(
                    ctx = this@AddonActivity,
                    query = query,
                    typeFilter = typeFilter,
                    page = page,
                    limit = pageLimit
                ) { msg ->
                    runOnUiThread { statusText.text = msg }
                }
                val fresh = result.items.filter { item -> loadedItems.none { it.id == item.id } }
                loadedItems.addAll(fresh)
                nextPage = page + 1
                hasMore = result.hasMore
                showAddons(loadedItems)
                statusText.text = if (loadedItems.isEmpty()) {
                    if (hasMore) {
                        "Belum ada item dengan source video di halaman ini. Tekan Muat Lebih Banyak."
                    } else {
                        "Tidak ada item tersedia dengan source video pada filter ini."
                    }
                } else {
                    "${loadedItems.size} item dengan source video ditampilkan. Klik item untuk menjadwalkan."
                }
            } catch (e: Exception) {
                if (!append) addonList.removeAllViews()
                AppLog.log("ADDON", "Gagal memuat katalog: ${e.javaClass.simpleName}: ${e.message}")
                statusText.text = "Gagal memuat katalog: ${e.message.orEmpty()}"
            } finally {
                progressBar.visibility = View.GONE
                refreshButton.isEnabled = !busy
                loadMoreButton.isEnabled = !busy && hasMore
                loadMoreButton.visibility = if (hasMore) View.VISIBLE else View.GONE
            }
        }
    }

    private fun showAddons(items: List<AddonItem>) {
        addonList.removeAllViews()
        if (items.isEmpty()) return
        val density = resources.displayMetrics.density
        for (item in items) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                val p = (14 * density).toInt()
                setPadding(p, p, p, p)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * density).toInt() }
                setOnClickListener { confirmSchedule(item) }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val catBadge = TextView(this).apply {
                text = categoryLabel(item.category)
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.primary_bright))
                setBackgroundResource(R.drawable.bg_chip)
                setPadding((8 * density).toInt(), (3 * density).toInt(), (8 * density).toInt(), (3 * density).toInt())
            }
            val srcBadge = TextView(this).apply {
                text = if (item.videoIsYouTube) "YT → VidKraken" else "Direct Video"
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.accent))
                setBackgroundResource(R.drawable.bg_chip_amber)
                setPadding((8 * density).toInt(), (3 * density).toInt(), (8 * density).toInt(), (3 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (6 * density).toInt() }
            }
            topRow.addView(catBadge)
            topRow.addView(srcBadge)
            card.addView(topRow)

            card.addView(TextView(this).apply {
                text = item.title
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.text))
                setPadding(0, (8 * density).toInt(), 0, (2 * density).toInt())
            })

            val subParts = mutableListOf<String>()
            item.creator?.takeIf { it.isNotBlank() }?.let { subParts.add(it) }
            item.price?.let { subParts.add(MineIdClient.formatPrice(it)) }
            item.fileSizeBytes?.takeIf { it > 0 }?.let { subParts.add(MineIdClient.formatSize(it)) }
            item.versionRange?.let { subParts.add("MC $it") }
            if (subParts.isNotEmpty()) {
                card.addView(TextView(this).apply {
                    text = subParts.joinToString("  •  ")
                    textSize = 12f
                    setTextColor(getColor(R.color.text_muted))
                })
            }

            if (!item.packageUrl.isNullOrBlank()) {
                val dlBtn = Button(this).apply {
                    text = "Unduh addon (${MineIdClient.formatSize(item.fileSizeBytes)})"
                    textSize = 12f
                    setOnClickListener { downloadAddon(item) }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (8 * density).toInt() }
                }
                card.addView(dlBtn)
            }

            addonList.addView(card)
        }
    }

    private fun categoryLabel(category: String): String = when (category) {
        "resourcepack" -> "Resource/Texture"
        "worldpack" -> "World"
        "mashup" -> "Mashup"
        else -> "Addon"
    }

    private fun confirmSchedule(item: AddonItem) {
        if (busy) return
        val cfg = MediaFireBridge.config(this)
        val hasDirectPackage = !item.packageUrl.isNullOrBlank()
        val videoSourceDesc = if (item.videoIsYouTube) {
            "YouTube via SnapAny (${SnapAnyApi.formatLabel(cfg.streamFormat)})"
        } else {
            "Direct video URL"
        }
        val pkgLine = if (hasDirectPackage) {
            "1. File paket ${item.packageFileName} → MediaFire → Safelinku\n"
        } else {
            "1. Tanpa upload file paket (tidak ada URL langsung non-DRM)\n"
        }
        val details = buildString {
            append("${categoryLabel(item.category)}: ${item.title}\n")
            item.creator?.let { append("Kreator: $it\n") }
            item.price?.let { append("Harga Marketplace: ${MineIdClient.formatPrice(it)}\n") }
            item.versionRange?.let { append("Versi MC: $it\n") }
            item.packageVariant?.let { append("Varian default: $it\n") }
            append("\nAlur:\n")
            append(pkgLine)
            append("2. Video: $videoSourceDesc\n")
            append("3. Thumbnail 16:9\n\nLanjut jadwalkan?")
        }
        AlertDialog.Builder(this)
            .setTitle("Upload addon?")
            .setMessage(details)
            .setPositiveButton("Upload") { _, _ ->
                val opts = item.thumbnailOptions.filter { it.isNotBlank() }
                if (opts.size > 1) {
                    showThumbnailPicker(item, opts, hasDirectPackage)
                } else {
                    if (hasDirectPackage) {
                        askMediaFirePassword(item, opts.firstOrNull())
                    } else {
                        scheduleAddon(item, "", "", opts.firstOrNull())
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showThumbnailPicker(item: AddonItem, options: List<String>, hasDirectPackage: Boolean) {
        val density = resources.displayMetrics.density
        val scrollView = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * density).toInt()
            setPadding(p, p, p, p)
        }
        scrollView.addView(container)

        val radioButtons = mutableListOf<RadioButton>()
        var selected = 0

        fun updateSelection(newSelected: Int) {
            selected = newSelected
            radioButtons.forEachIndexed { idx, rb -> rb.isChecked = (idx == selected) }
        }

        options.forEachIndexed { index, url ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * density).toInt() }
                layoutParams = lp
                isClickable = true
                setOnClickListener { updateSelection(index) }
            }
            val rb = RadioButton(this).apply {
                text = "Gambar ${index + 1}"
                isChecked = (index == 0)
                setOnClickListener { updateSelection(index) }
            }
            radioButtons.add(rb)
            val iv = ImageView(this).apply {
                val size = (120 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(size, (size * 9 / 16))
                    .apply { marginStart = (8 * density).toInt() }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(android.graphics.Color.DKGRAY)
            }
            row.addView(rb)
            row.addView(iv)
            container.addView(row)

            lifecycleScope.launch(Dispatchers.IO) {
                val bmp = downloadBitmap(url)
                if (bmp != null) {
                    withContext(Dispatchers.Main) { iv.setImageBitmap(bmp) }
                }
            }
        }

        AlertDialog.Builder(this)
            .setTitle("Pilih thumbnail")
            .setView(scrollView)
            .setPositiveButton("Pakai ini") { _, _ ->
                val chosen = options[selected]
                if (hasDirectPackage) {
                    askMediaFirePassword(item, chosen)
                } else {
                    scheduleAddon(item, "", "", chosen)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun downloadBitmap(url: String): android.graphics.Bitmap? {
        return try {
            val req = okhttp3.Request.Builder().url(url).build()
            okhttp3.OkHttpClient().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.byteStream()?.use { android.graphics.BitmapFactory.decodeStream(it) }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun askMediaFirePassword(item: AddonItem, selectedThumbUrl: String? = null) {
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val email = prefs.getString("mf_email", "").orEmpty().trim()
        if (email.isEmpty()) {
            statusText.text = "Atur email MediaFire di Pengaturan dulu agar file paket bisa diunggah."
            Toast.makeText(this, "Email MediaFire belum diatur", Toast.LENGTH_SHORT).show()
            return
        }
        val savedPassword = prefs.getString("mf_password", "").orEmpty()
        if (savedPassword.isNotEmpty()) {
            scheduleAddon(item, email, savedPassword, selectedThumbUrl)
            return
        }
        val input = EditText(this).apply {
            hint = "Password MediaFire"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Password MediaFire")
            .setMessage("Dipakai untuk upload file paket ${item.packageFileName} ke MediaFire. Password akan disimpan di app.")
            .setView(input)
            .setPositiveButton("Proses") { _, _ ->
                val password = input.text.toString()
                if (password.isEmpty()) {
                    statusText.text = "Password MediaFire wajib diisi."
                    return@setPositiveButton
                }
                getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
                    .putString("mf_password", password).apply()
                scheduleAddon(item, email, password, selectedThumbUrl)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showDirectVidKrakenDialog() {
        if (busy) return
        val cfg = MediaFireBridge.config(this)
        if (cfg.streamApiKey.isBlank()) {
            Toast.makeText(this, "Isi API key Vid Kraken di Pengaturan dulu", Toast.LENGTH_SHORT).show()
            statusText.text = "API key Vid Kraken belum diisi. Buka Pengaturan terlebih dahulu."
            return
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val urlInput = EditText(this).apply {
            hint = "https://youtu.be/... atau https://youtube.com/watch?v=..."
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        val formatSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@AddonActivity,
                android.R.layout.simple_spinner_dropdown_item,
                SnapAnyApi.SUPPORTED_FORMATS.map { SnapAnyApi.formatLabel(it) }
            )
            val idx = SnapAnyApi.SUPPORTED_FORMATS.indexOf(cfg.streamFormat).coerceAtLeast(0)
            setSelection(idx)
        }
        val titleInput = EditText(this).apply {
            hint = "Judul video (opsional, untuk antrian YouTube)"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        container.addView(urlInput)
        container.addView(formatSpinner)
        container.addView(titleInput)

        AlertDialog.Builder(this)
            .setTitle("Unduh via SnapAny")
            .setMessage("Unduh video/audio YouTube lewat SnapAny API. Video (bukan audio) otomatis masuk antrian upload YouTube.")
            .setView(container)
            .setPositiveButton("Unduh") { _, _ ->
                val url = urlInput.text.toString().trim()
                if (!SnapAnyApi.isYouTubeUrl(url)) {
                    statusText.text = "URL harus link YouTube valid (watch, youtu.be, shorts, atau live)."
                    return@setPositiveButton
                }
                val fmt = SnapAnyApi.SUPPORTED_FORMATS[formatSpinner.selectedItemPosition]
                val customTitle = titleInput.text.toString().trim()
                runDirectSnapAnyDownload(url, fmt, customTitle)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun runDirectSnapAnyDownload(url: String, format: String, customTitle: String) {
        if (busy) return
        busy = true
        setBusy(true)
        progressBar.visibility = View.VISIBLE
        statusText.text = "Memulai SnapAny..."

        lifecycleScope.launch {
            val uid = UUID.randomUUID().toString()
            val ext = SnapAnyApi.extensionForFormat(format)
            val isAudio = SnapAnyApi.isAudioFormat(format)
            val targetDir = StoragePaths.video(this@AddonActivity).apply { mkdirs() }
            val outFile = File(targetDir, "$uid.$ext")
            try {
                val result = SnapAnyApi.downloadVideo(
                    videoUrl = url,
                    dest = outFile,
                    format = format,
                    onProgress = { msg ->
                        runOnUiThread { statusText.text = msg }
                    }
                )
                val finalTitle = customTitle.ifBlank { result.title.ifBlank { "Video YouTube" } }
                if (!isAudio) {
                    val queueItem = QueueItem(
                        videoPath = result.file.absolutePath,
                        title = finalTitle,
                        desc = "",
                        privacy = "unlisted",
                        addonLink = "",
                        addonShortlink = null,
                        descTemplate = "",
                        thumbPath = null,
                        watermarkId = null
                    )
                    UploadQueue.add(this@AddonActivity, queueItem)
                    val req = androidx.work.OneTimeWorkRequestBuilder<UploadWorker>().build()
                androidx.work.WorkManager.getInstance(this@AddonActivity).enqueue(req)
                    statusText.text =
                        "Selesai & dijadwalkan: $finalTitle\n" +
                            "Format: ${result.actualFormat ?: format} | Ukuran: ${MineIdClient.formatSize(result.file.length())}\n" +
                            "Slot berikutnya: ${UploadSchedule.nextSlot()}"
                } else {
                    statusText.text =
                        "Audio tersimpan: ${result.file.absolutePath}\n" +
                            "Judul: $finalTitle | Format: ${result.actualFormat ?: format} | Ukuran: ${MineIdClient.formatSize(result.file.length())}"
                }
                Toast.makeText(this@AddonActivity, "Download SnapAny selesai", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                outFile.delete()
                AppLog.log("SNAPANY", "Gagal download: ${e.javaClass.simpleName}: ${e.message}")
                statusText.text = "Gagal SnapAny: ${e.message.orEmpty()}"
            } finally {
                progressBar.visibility = View.GONE
                busy = false
                setBusy(false)
            }
        }
    }

    private fun scheduleAddon(item: AddonItem, email: String, password: String, selectedThumbUrl: String? = null) {
        if (busy) return
        busy = true
        setBusy(true)
        progressBar.visibility = View.VISIBLE
        statusText.text = "Menyiapkan: ${item.title}"
        val workItem = item.copy(thumbnailUrl = selectedThumbUrl ?: item.thumbnailUrl)

        lifecycleScope.launch {
            val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
            val appId = prefs.getString("mf_app_id", "42511").orEmpty().ifBlank { "42511" }
            val safelinkToken = prefs.getString("safelink_api_token", "").orEmpty()
            val uid = UUID.randomUUID().toString()
            val videoDir = StoragePaths.video(this@AddonActivity).apply { mkdirs() }
            val videoFile = File(videoDir, "$uid.mp4")
            val thumbTmp = File(cacheDir, "addon_thumb_$uid.img")
            val pkgTmp = File(cacheDir, "addon_pkg_$uid.${item.packageExt}")
            try {
                var mediafireLink = ""
                var shortlink: String? = null

                // 1. Upload paket jika ada URL langsung non-DRM dan kredensial MediaFire tersedia.
                if (!item.packageUrl.isNullOrBlank() && email.isNotBlank() && password.isNotBlank()) {
                    statusText.text = "Mengunduh file paket ${item.packageFileName}..."
                    MediaFireBridge.downloadPackage(this@AddonActivity, item, pkgTmp) { msg ->
                        runOnUiThread { statusText.text = msg }
                    }
                    statusText.text = "Mengunggah file paket ke MediaFire..."
                    mediafireLink = withContext(Dispatchers.IO) {
                        MediaFireApi.upload(email, password, appId, pkgTmp, item.packageFileName) { done, total ->
                            runOnUiThread {
                                if (total > 0) statusText.text = "Upload paket ke MediaFire ${done * 100 / total}%"
                            }
                        }
                    }
                    pkgTmp.delete()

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
                }

                // 2. Unduh video (YouTube lewat Vid Kraken API v2 / non-YouTube langsung).
                MediaFireBridge.downloadVideo(this@AddonActivity, item, videoFile) { msg ->
                    runOnUiThread { statusText.text = msg }
                }

                // 3. Thumbnail 16:9 (1280x720) — pastikan Bitmap di-recycle setelah selesai.
                statusText.text = "Menyiapkan thumbnail 16:9..."
                var thumbPath: String? = null
                var addonWatermarkId: String? = null
                val thumbSrc = MediaFireBridge.downloadThumbnail(this@AddonActivity, workItem, thumbTmp)
                if (thumbSrc != null) {
                    try {
                        val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(thumbSrc.absolutePath) }
                        if (bmp != null) {
                            val wm = WatermarkManager.load(this@AddonActivity).firstOrNull()
                            val wmBmp = wm?.let { withContext(Dispatchers.IO) { BitmapFactory.decodeFile(it.filePath) } }
                            val hasWm = wm != null && wmBmp != null
                            var out: android.graphics.Bitmap? = null
                            try {
                                val cropped = withContext(Dispatchers.IO) {
                                    out = ThumbnailEditor.render(
                                        bmp, wmBmp, ThumbnailEditor.OUT_W, ThumbnailEditor.OUT_H,
                                        0.5f,
                                        wm?.scale ?: 0.2f,
                                        wm?.xPct ?: 0.05f,
                                        wm?.yPct ?: 0.05f,
                                        wm?.opacity ?: 0.8f,
                                        hasWm
                                    )
                                    ThumbnailEditor.saveJpeg(this@AddonActivity, out!!, "addon_thumb_${UUID.randomUUID()}.jpg")
                                }
                                thumbPath = UploadQueue.storeThumb(this@AddonActivity, cropped)
                                cropped.delete()
                                if (wm != null) addonWatermarkId = wm.id
                            } finally {
                                out?.recycle()
                                bmp.recycle()
                                wmBmp?.recycle()
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
                thumbTmp.delete()

                val titleTemplate = loadFirstTitleTemplate()
                val finalTitle = if (titleTemplate.isNotBlank()) titleTemplate.replace("{nama_addon}", item.title) else item.title
                val queueItem = QueueItem(
                    videoPath = videoFile.absolutePath,
                    title = finalTitle,
                    desc = item.description,
                    privacy = "unlisted",
                    addonLink = mediafireLink,
                    addonShortlink = shortlink,
                    descTemplate = loadFirstDescTemplate(),
                    thumbPath = thumbPath,
                    watermarkId = addonWatermarkId,
                )
                UploadQueue.add(this@AddonActivity, queueItem)
                val req = androidx.work.OneTimeWorkRequestBuilder<UploadWorker>().build()
                androidx.work.WorkManager.getInstance(this@AddonActivity).enqueue(req)
                val next = UploadSchedule.nextSlot()
                val linkInfo = shortlink ?: mediafireLink.takeIf { it.isNotBlank() } ?: "(tanpa link paket)"
                statusText.text = "Dijadwalkan: $finalTitle\n" +
                    "Ukuran video: ${MineIdClient.formatSize(videoFile.length())}\n" +
                    "Link: $linkInfo\n" +
                    "Antrian: ${UploadQueue.count(this@AddonActivity)}. Slot berikutnya: $next"
                Toast.makeText(this@AddonActivity, "Masuk antrian upload", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                AppLog.log("ADDON", "Gagal menjadwalkan ${item.title}: ${e.javaClass.simpleName}: ${e.message}\n${e.stackTraceToString().take(2000)}")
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

    private fun loadFirstDescTemplate(): String {
        return try {
            val raw = AccountPrefs.get(this).getString("desc_templates", "[]").orEmpty()
            val arr = org.json.JSONArray(raw)
            if (arr.length() > 0) arr.getString(0) else ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun loadFirstTitleTemplate(): String {
        return try {
            val prefs = AccountPrefs.get(this)
            val raw = prefs.getString("title_templates", "[]").orEmpty()
            val arr = org.json.JSONArray(raw)
            if (arr.length() > 0) arr.getString(0) else
                prefs.getString("title_template", "").orEmpty()
        } catch (_: Exception) {
            AccountPrefs.get(this).getString("title_template", "").orEmpty()
        }
    }

    private fun downloadAddon(item: AddonItem) {
        if (busy) return
        val url = item.packageUrl
        if (url.isNullOrBlank()) {
            Toast.makeText(this, "Tidak ada file paket langsung", Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        setBusy(true)
        progressBar.visibility = View.VISIBLE
        statusText.text = "Mengunduh ${item.packageFileName}..."
        lifecycleScope.launch {
            try {
                val destDir = StoragePaths.addon(this@AddonActivity).apply { mkdirs() }
                val dest = File(destDir, item.packageFileName)
                MediaFireBridge.downloadPackage(this@AddonActivity, item, dest) { msg ->
                    runOnUiThread { statusText.text = msg }
                }
                statusText.text = "Selesai: ${dest.absolutePath}"
                Toast.makeText(this@AddonActivity, "Download addon selesai", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                AppLog.log("ADDON", "Gagal download addon: ${e.javaClass.simpleName}: ${e.message}")
                statusText.text = "Gagal download: ${e.message.orEmpty()}"
            } finally {
                progressBar.visibility = View.GONE
                busy = false
                setBusy(false)
            }
        }
    }

    private fun setBusy(b: Boolean) {
        refreshButton.isEnabled = !b
        loadMoreButton.isEnabled = !b && hasMore
        directDownloadButton.isEnabled = !b
        for (i in 0 until addonList.childCount) addonList.getChildAt(i).isEnabled = !b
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

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == R.id.action_settings) {
            startActivity(Intent(this, SettingsActivity::class.java))
            return true
        }
        if (item.itemId == R.id.action_log) {
            startActivity(Intent(this, LogActivity::class.java))
            return true
        }
        if (item.itemId == R.id.action_queue) {
            startActivity(Intent(this, QueueActivity::class.java))
            return true
        }
        if (item.itemId == R.id.action_logout) {
            AccountManager.logoutCurrent(this)
            Toast.makeText(this, "Logout akun YouTube berhasil", Toast.LENGTH_SHORT).show()
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
