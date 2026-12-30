package com.gunx.ytuploader

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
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
    private lateinit var searchInput: EditText
    private lateinit var categorySpinner: Spinner
    private lateinit var progressBar: ProgressBar
    private lateinit var loadMoreButton: Button

    private var busy = false
    private var loading = false
    private var loadSeq = 0
    private val loadedItems = mutableListOf<AddonItem>()
    private var nextPage = 1
    private var hasMore = false
    private val searchHandler = Handler(Looper.getMainLooper())
    private val searchRunnable = Runnable { loadAddons() }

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
        directDownloadButton.setOnClickListener { showSnapAnyDownloadDialog() }
        searchInput.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        searchInput.setOnEditorActionListener { _, actionId, event ->
            val isSearch = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == android.view.KeyEvent.KEYCODE_ENTER && event.action == android.view.KeyEvent.ACTION_DOWN)
            if (isSearch) {
                searchHandler.removeCallbacks(searchRunnable)
                loadAddons()
                true
            } else false
        }
        // Cari otomatis ke seluruh katalog saat teks berubah (dengan jeda singkat).
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchHandler.removeCallbacks(searchRunnable)
                searchHandler.postDelayed(searchRunnable, 500)
            }
        })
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
        if (!loading && addonList.childCount == 0) {
            loadAddons()
        }
    }

    override fun onDestroy() {
        searchHandler.removeCallbacks(searchRunnable)
        super.onDestroy()
    }

    private fun loadAddons(append: Boolean = false) {
        if (append && loading) return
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
        statusText.text = if (append) "Memuat halaman $page..." else if (query != null) "Mencari \"$query\" di seluruh katalog..." else "Memuat katalog..."
        refreshButton.isEnabled = false
        loadMoreButton.isEnabled = false
        progressBar.visibility = View.VISIBLE
        loading = true
        val seq = ++loadSeq
        lifecycleScope.launch {
            try {
                val result = MediaFireBridge.fetchAddons(
                    ctx = this@AddonActivity,
                    query = query,
                    typeFilter = typeFilter,
                    page = page,
                    limit = pageLimit
                ) { msg ->
                    runOnUiThread { if (seq == loadSeq) statusText.text = msg }
                }
                if (seq != loadSeq) return@launch
                val fresh = result.items.filter { item -> loadedItems.none { it.id == item.id } }
                loadedItems.addAll(fresh)
                nextPage = page + 1
                hasMore = result.hasMore
                showAddons(loadedItems)
                statusText.text = if (loadedItems.isEmpty()) {
                    if (hasMore) {
                        "Belum ada item dengan source video di halaman ini. Tekan Muat Lebih Banyak."
                    } else if (query != null) {
                        "Tidak ada addon dengan source video yang cocok dengan \"$query\"."
                    } else {
                        "Tidak ada item tersedia dengan source video pada filter ini."
                    }
                } else {
                    if (query != null) "${loadedItems.size} hasil pencarian \"$query\" ditampilkan. Klik item untuk upload."
                    else "${loadedItems.size} item dengan source video ditampilkan. Klik item untuk upload."
                }
            } catch (e: Exception) {
                if (seq != loadSeq) return@launch
                if (!append) addonList.removeAllViews()
                AppLog.log("ADDON", "Gagal memuat katalog: ${e.javaClass.simpleName}: ${e.message}")
                statusText.text = "Gagal memuat katalog: ${e.message.orEmpty()}"
            } finally {
                if (seq == loadSeq) {
                    loading = false
                    progressBar.visibility = View.GONE
                    refreshButton.isEnabled = !busy
                    loadMoreButton.isEnabled = !busy && hasMore
                    loadMoreButton.visibility = if (hasMore) View.VISIBLE else View.GONE
                }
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
                val p = (16 * density).toInt()
                setPadding(p, p, p, p)
                isClickable = true
                isFocusable = true
                elevation = 2 * density
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * density).toInt() }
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
                text = if (item.videoIsYouTube) "YT → SnapAny" else "Direct Video"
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
                textSize = 16f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.text))
                setPadding(0, (10 * density).toInt(), 0, (3 * density).toInt())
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
                val dlBtn = com.google.android.material.button.MaterialButton(
                    this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
                ).apply {
                    text = "Unduh addon (${MineIdClient.formatSize(item.fileSizeBytes)})"
                    isAllCaps = false
                    textSize = 12f
                    setTextColor(getColor(R.color.primary))
                    setOnClickListener { downloadAddon(item) }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (10 * density).toInt() }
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
            append("3. Thumbnail 16:9\n\nLanjut upload?")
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

    private fun showSnapAnyDownloadDialog() {
        if (busy) return
        val cfg = MediaFireBridge.config(this)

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
        val id = UUID.randomUUID().toString()
        ProcessStore.upsert(
            this,
            ProcessInfo(
                id = id,
                title = customTitle.ifBlank { "Video YouTube" },
                status = ProcessInfo.STATUS_PREPARING,
                steps = ProcessStep.initialSteps(hasPackage = false, isDirectDownload = true)
            )
        )
        val job = PrepareJob(
            id = id,
            kind = PrepareJob.KIND_DIRECT,
            title = customTitle,
            description = "",
            videoUrl = url,
            format = format,
            useResultTitle = true
        )
        PrepareWorker.enqueue(this, job)
        statusText.text = "Masuk proses: unduh video & upload YouTube..."
        Toast.makeText(this, "Masuk proses di menu Status", Toast.LENGTH_SHORT).show()
        startActivity(Intent(this, StatusActivity::class.java))
    }

    private fun scheduleAddon(item: AddonItem, email: String, password: String, selectedThumbUrl: String? = null) {
        if (busy) return
        val id = UUID.randomUUID().toString()
        val hasPackage = !item.packageUrl.isNullOrBlank()
        val thumbUrl = selectedThumbUrl ?: item.thumbnailUrl
        ProcessStore.upsert(
            this,
            ProcessInfo(
                id = id,
                title = item.title,
                status = ProcessInfo.STATUS_PREPARING,
                steps = ProcessStep.initialSteps(hasPackage = hasPackage)
            )
        )
        val job = PrepareJob(
            id = id,
            kind = PrepareJob.KIND_ADDON,
            title = item.title,
            description = item.description,
            videoUrl = item.videoUrl,
            packageUrl = item.packageUrl,
            packageFileName = item.packageFileName,
            packageExt = item.packageExt,
            thumbnailUrl = thumbUrl,
            format = null,
            useResultTitle = false
        )
        PrepareWorker.enqueue(this, job)
        statusText.text = "Masuk proses: ${item.title}..."
        Toast.makeText(this, "Masuk proses di menu Status", Toast.LENGTH_SHORT).show()
        startActivity(Intent(this, StatusActivity::class.java))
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
