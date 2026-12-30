package com.gunx.ytuploader

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class StatusActivity : AppCompatActivity() {
    private lateinit var queueList: LinearLayout
    private lateinit var historyList: LinearLayout
    private lateinit var processList: LinearLayout
    private lateinit var processEmpty: TextView
    private lateinit var failedList: LinearLayout
    private lateinit var failedEmpty: TextView
    private lateinit var queueEmpty: TextView
    private lateinit var historyEmpty: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 1200)
        }
    }

    private var dialogId: String? = null
    private var activeDialog: AlertDialog? = null
    private var activeDialogTitle: TextView? = null
    private var activeDialogStatus: TextView? = null
    private var activeDialogSteps: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_status)
        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)
        processList = findViewById(R.id.processList)
        processEmpty = findViewById(R.id.processEmpty)
        failedList = findViewById(R.id.failedList)
        failedEmpty = findViewById(R.id.failedEmpty)
        queueList = findViewById(R.id.queueList)
        historyList = findViewById(R.id.historyList)
        queueEmpty = findViewById(R.id.queueEmpty)
        historyEmpty = findViewById(R.id.historyEmpty)
        setupBottomNav(R.id.nav_status)
    }

    override fun onResume() {
        super.onResume()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_status
        handler.removeCallbacks(refreshRunnable)
        render()
        handler.postDelayed(refreshRunnable, 1200)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshRunnable)
        activeDialog?.dismiss()
        super.onDestroy()
    }

    private fun render() {
        val queue = UploadQueue.active(this)
        for (item in queue) ProcessStore.ensureForQueueItem(this, item)
        val processes = ProcessStore.load(this)
        val queueIds = queue.map { it.id }.toSet()

        // PROSES: hanya yang benar-benar sedang berjalan (persiapan/upload).
        val active = processes.filter { p ->
            p.status == ProcessInfo.STATUS_PREPARING ||
                p.status == ProcessInfo.STATUS_UPLOADING ||
                (p.status == ProcessInfo.STATUS_QUEUED && p.id !in queueIds)
        }.sortedByDescending { it.updatedAt }

        processList.removeAllViews()
        processEmpty.visibility = if (active.isEmpty()) View.VISIBLE else View.GONE
        for (p in active) {
            val card = itemCard(
                title = p.title.ifBlank { "(tanpa judul)" },
                subtitle = p.statusText(),
                accentColor = getColor(R.color.primary),
                onClick = { showProcessDialog(p.id, p.title, p.steps, p.error) }
            )
            processList.addView(card)
        }

        // GAGAL: proses yang berhenti karena error, ditampilkan terpisah dari PROSES.
        val failed = processes.filter { it.status == ProcessInfo.STATUS_FAILED }
            .sortedByDescending { it.updatedAt }
        failedList.removeAllViews()
        failedEmpty.visibility = if (failed.isEmpty()) View.VISIBLE else View.GONE
        for (p in failed) {
            failedList.addView(itemCard(
                title = p.title.ifBlank { "(tanpa judul)" },
                subtitle = p.statusText(),
                accentColor = getColor(R.color.danger),
                onClick = { showProcessDialog(p.id, p.title, p.steps, p.error) }
            ))
        }

        // ANTRIAN: menunggu upload YouTube.
        queueList.removeAllViews()
        queueEmpty.visibility = if (queue.isEmpty()) View.VISIBLE else View.GONE
        for (item in queue) {
            val info = processes.firstOrNull { it.id == item.id }
            queueList.addView(itemCard(
                title = item.title.ifBlank { "(tanpa judul)" },
                subtitle = info?.statusText() ?: "Menunggu diproses",
                accentColor = getColor(R.color.accent),
                onClick = {
                    val steps = info?.steps ?: ProcessStep.initialSteps(hasPackage = false)
                    showProcessDialog(item.id, item.title, steps, info?.error.orEmpty())
                }
            ))
        }

        // SUDAH TERUPLOAD
        historyList.removeAllViews()
        val h = UploadHistory.load(this)
        historyEmpty.visibility = if (h.isEmpty()) View.VISIBLE else View.GONE
        val dateFormat = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault())
        for (v in h) {
            historyList.addView(itemCard(
                title = v.title.ifBlank { "(tanpa judul)" },
                subtitle = "Terunggah ${dateFormat.format(Date(v.uploadedAt))}",
                accentColor = getColor(R.color.success),
                onClick = { showHistoryPopup(v) }
            ))
        }

        updateActiveDialog()
    }

    private fun itemCard(
        title: String,
        subtitle: String,
        accentColor: Int,
        onClick: () -> Unit
    ): LinearLayout {
        val density = resources.displayMetrics.density
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            val p = (14 * density).toInt()
            setPadding(p, p, p, p)
            isClickable = true
            elevation = 2 * density
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
            setOnClickListener { onClick() }
        }
        val bar = View(this).apply {
            setBackgroundColor(accentColor)
            layoutParams = LinearLayout.LayoutParams((4 * density).toInt(), (40 * density).toInt())
        }
        card.addView(bar)
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { marginStart = (12 * density).toInt() }
        }
        texts.addView(TextView(this).apply {
            text = title.ifBlank { "(tanpa judul)" }
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.text))
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(getColor(R.color.text_muted))
            setPadding(0, (4 * density).toInt(), 0, 0)
        })
        card.addView(texts)
        val chevron = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron)
            setColorFilter(getColor(R.color.text_muted))
            layoutParams = LinearLayout.LayoutParams((20 * density).toInt(), (20 * density).toInt())
                .apply { marginStart = (8 * density).toInt() }
        }
        card.addView(chevron)
        return card
    }

    private fun showProcessDialog(id: String, title: String, steps: List<ProcessStep>, error: String) {
        val density = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (18 * density).toInt()
            setPadding(p, p, p, p)
        }
        val titleView = TextView(this).apply {
            text = title.ifBlank { "(tanpa judul)" }
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.text))
        }
        val statusView = TextView(this).apply {
            val info = ProcessStore.get(this@StatusActivity, id)
            text = info?.statusText() ?: if (error.isNotBlank()) "Gagal: $error" else "Status proses"
            textSize = 12f
            setTextColor(
                if (info?.status == ProcessInfo.STATUS_FAILED) getColor(R.color.danger)
                else getColor(R.color.text_muted)
            )
            setPadding(0, (4 * density).toInt(), 0, (10 * density).toInt())
        }
        val stepsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(titleView)
        container.addView(statusView)
        container.addView(stepsContainer)
        renderSteps(stepsContainer, steps)

        // Tombol aksi khusus item yang masih ada di antrian.
        val queueItem = UploadQueue.load(this).firstOrNull { it.id == id }
        if (queueItem != null) {
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (12 * density).toInt() }
            }
            val processBtn = com.google.android.material.button.MaterialButton(this).apply {
                text = "Proses"
                isAllCaps = false
                setOnClickListener {
                    activeDialog?.dismiss()
                    if (UploadQueue.active(this@StatusActivity).isEmpty()) {
                        Toast.makeText(this@StatusActivity, "Antrian kosong", Toast.LENGTH_SHORT).show()
                    } else {
                        UploadWorker.forceSchedule(this@StatusActivity)
                        Toast.makeText(this@StatusActivity, "Memproses antrian", Toast.LENGTH_SHORT).show()
                    }
                    render()
                }
            }
            val deleteBtn = com.google.android.material.button.MaterialButton(
                this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = "Hapus Antrian"
                isAllCaps = false
                setTextColor(getColor(R.color.danger))
                setOnClickListener {
                    AlertDialog.Builder(this@StatusActivity)
                        .setTitle("Hapus dari antrian?")
                        .setMessage(queueItem.title.ifBlank { "Item ini" })
                        .setPositiveButton("Hapus") { _, _ ->
                            activeDialog?.dismiss()
                            UploadQueue.remove(this@StatusActivity, queueItem.id)
                            UploadQueue.deleteFiles(this@StatusActivity, queueItem)
                            ProcessStore.remove(this@StatusActivity, queueItem.id)
                            if (UploadQueue.count(this@StatusActivity) == 0) {
                                UploadWorker.cancel(this@StatusActivity)
                            }
                            AppLog.log("QUEUE", "Hapus antrian dari status: ${queueItem.title}")
                            Toast.makeText(this@StatusActivity, "Dihapus dari antrian", Toast.LENGTH_SHORT).show()
                            render()
                        }
                        .setNegativeButton("Batal", null)
                        .show()
                }
            }
            actions.addView(deleteBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = (8 * density).toInt() })
            actions.addView(processBtn)
            container.addView(actions)
        }

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setPositiveButton("Tutup", null)
            .create()
        dialogId = id
        activeDialog = dialog
        activeDialogTitle = titleView
        activeDialogStatus = statusView
        activeDialogSteps = stepsContainer
        dialog.setOnDismissListener {
            if (dialogId == id) {
                dialogId = null
                activeDialog = null
                activeDialogTitle = null
                activeDialogStatus = null
                activeDialogSteps = null
            }
        }
        dialog.show()
    }

    private fun updateActiveDialog() {
        val id = dialogId ?: return
        val info = ProcessStore.get(this, id) ?: return
        activeDialogTitle?.text = info.title.ifBlank { "(tanpa judul)" }
        activeDialogStatus?.text = info.statusText()
        activeDialogStatus?.setTextColor(
            if (info.status == ProcessInfo.STATUS_FAILED) getColor(R.color.danger)
            else getColor(R.color.text_muted)
        )
        activeDialogSteps?.let { renderSteps(it, info.steps) }
    }

    private fun renderSteps(container: LinearLayout, steps: List<ProcessStep>) {
        container.removeAllViews()
        if (steps.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "Belum ada data langkah proses."
                textSize = 12f
                setTextColor(getColor(R.color.text_muted))
            })
            return
        }
        for (step in steps) {
            container.addView(stepRow(step))
        }
    }

    private fun stepRow(step: ProcessStep): LinearLayout {
        val density = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val v = (6 * density).toInt()
            setPadding(0, v, 0, v)
        }
        val iconSize = (22 * density).toInt()
        when (step.state) {
            ProcessStep.RUNNING -> {
                val pb = ProgressBar(this).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(getColor(R.color.primary))
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
                }
                row.addView(pb)
            }
            ProcessStep.DONE -> {
                row.addView(android.widget.ImageView(this).apply {
                    setImageResource(R.drawable.ic_check_circle)
                    setColorFilter(getColor(R.color.success))
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
                })
            }
            ProcessStep.FAILED -> {
                row.addView(android.widget.ImageView(this).apply {
                    setImageResource(R.drawable.ic_error_circle)
                    setColorFilter(getColor(R.color.danger))
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
                })
            }
            ProcessStep.SKIPPED -> {
                row.addView(android.widget.ImageView(this).apply {
                    setImageResource(R.drawable.ic_pending_circle)
                    setColorFilter(getColor(R.color.text_muted))
                    alpha = 0.45f
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
                })
            }
            else -> {
                row.addView(android.widget.ImageView(this).apply {
                    setImageResource(R.drawable.ic_pending_circle)
                    setColorFilter(getColor(R.color.text_muted))
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
                })
            }
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { marginStart = (12 * density).toInt() }
        }
        val labelView = TextView(this).apply {
            text = step.label
            textSize = 14f
            setTypeface(
                null,
                if (step.state == ProcessStep.RUNNING || step.state == ProcessStep.DONE)
                    android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
            setTextColor(
                when (step.state) {
                    ProcessStep.FAILED -> getColor(R.color.danger)
                    ProcessStep.SKIPPED -> getColor(R.color.text_muted)
                    ProcessStep.PENDING -> getColor(R.color.text_muted)
                    else -> getColor(R.color.text)
                }
            )
        }
        texts.addView(labelView)
        if (step.detail.isNotBlank()) {
            texts.addView(TextView(this).apply {
                text = step.detail
                textSize = 11f
                setTextColor(
                    if (step.state == ProcessStep.FAILED) getColor(R.color.danger)
                    else getColor(R.color.text_muted)
                )
                setPadding(0, (2 * density).toInt(), 0, 0)
            })
        }
        row.addView(texts)
        return row
    }

    private fun showHistoryPopup(v: UploadedVideo) {
        val density = resources.displayMetrics.density
        val date = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(Date(v.uploadedAt))
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (18 * density).toInt()
            setPadding(p, p, p, p)
        }
        container.addView(TextView(this).apply {
            text = v.title.ifBlank { "(tanpa judul)" }
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.text))
        })
        val details = buildString {
            append("Video ID: ${v.videoId}\n")
            append("Diunggah: $date\n")
            if (!v.shortlink.isNullOrBlank()) append("Shortlink: ${v.shortlink}\n")
            if (v.safelinkClicks >= 0) append("Klik Safelinku: ${v.safelinkClicks}\n")
            append("Link YouTube: https://youtu.be/${v.videoId}")
        }
        container.addView(TextView(this).apply {
            text = details
            textSize = 12f
            setTextColor(getColor(R.color.text_muted))
            setPadding(0, (6 * density).toInt(), 0, (10 * density).toInt())
        })
        if (v.steps.isNotEmpty()) {
            container.addView(TextView(this).apply {
                text = "TAHAPAN PROSES"
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.primary))
                letterSpacing = 0.08f
                setPadding(0, (4 * density).toInt(), 0, (6 * density).toInt())
            })
            val stepsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            renderSteps(stepsContainer, v.steps)
            container.addView(stepsContainer)
        }
        AlertDialog.Builder(this)
            .setView(container)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun setupBottomNav(current: Int) {
        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        nav.selectedItemId = current
        nav.setOnItemSelectedListener { item ->
            if (item.itemId == current) return@setOnItemSelectedListener true
            val intent = when (item.itemId) {
                R.id.nav_dashboard -> Intent(this, DashboardActivity::class.java)
                R.id.nav_addon -> Intent(this, AddonActivity::class.java)
                R.id.nav_status -> Intent(this, StatusActivity::class.java)
                R.id.nav_watermark -> Intent(this, TemplateHubActivity::class.java)
                R.id.nav_description -> Intent(this, RawFeaturesActivity::class.java)
                else -> null
            } ?: return@setOnItemSelectedListener false
            startActivity(intent)
            overridePendingTransition(0, 0)
            finish()
            true
        }
    }
}
