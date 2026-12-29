package com.gunx.ytuploader

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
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

class DashboardActivity : AppCompatActivity() {

    private lateinit var videoListContainer: LinearLayout
    private lateinit var totalViewsText: TextView
    private lateinit var uploadCountText: TextView
    private lateinit var nextSlotText: TextView
    private lateinit var scheduleText: TextView
    private lateinit var queueSummaryText: TextView
    private lateinit var dailyQuotaBar: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dashboard)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)

        scheduleText = findViewById(R.id.scheduleText)
        uploadCountText = findViewById(R.id.uploadCountText)
        nextSlotText = findViewById(R.id.nextSlotText)
        queueSummaryText = findViewById(R.id.queueSummaryText)
        dailyQuotaBar = findViewById(R.id.dailyQuotaBar)
        totalViewsText = findViewById(R.id.totalViewsText)
        videoListContainer = findViewById(R.id.videoListContainer)

        val versionName = packageManager.getPackageInfo(packageName, 0).versionName
        findViewById<TextView>(R.id.versionText).text = "v$versionName"

        updateSummary()
        setupBottomNav(R.id.nav_dashboard)
        lifecycleScope.launch { AutoUpdater.check(this@DashboardActivity) }
        if (!StoragePaths.hasExternalAccess()) {
            AlertDialog.Builder(this)
                .setTitle("Izin storage")
                .setMessage("Agar file tersimpan di /storage/emulated/0/yt-uploader, aktifkan izin kelola semua file.")
                .setPositiveButton("Buka Pengaturan") { _, _ -> StoragePaths.requestExternalAccess(this) }
                .setNegativeButton("Nanti", null)
                .show()
        }
        refreshAnalytics()
    }

    override fun onResume() {
        super.onResume()
        AutoUpdater.resumePendingInstall(this)
        updateSummary()
        refreshAnalytics()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_dashboard
    }

    private fun updateSummary() {
        val prefs = AccountPrefs.get(this)
        val used = UploadSchedule.uploadsToday(prefs)
        val max = UploadSchedule.slots.size
        uploadCountText.text = "$used / $max"
        dailyQuotaBar.max = max
        dailyQuotaBar.progress = used.coerceAtMost(max)
        nextSlotText.text = "Slot berikutnya: ${UploadSchedule.nextSlot()}"
        scheduleText.text = UploadSchedule.slots.joinToString("  •  ") + " WIB"
        val qCount = UploadQueue.count(this)
        queueSummaryText.text = "Antrian: $qCount video"
    }

    private fun refreshAnalytics() {
        videoListContainer.removeAllViews()
        val history = UploadHistory.load(this)
        val density = resources.displayMetrics.density
        if (history.isEmpty()) {
            val emptyCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                val p = (18 * density).toInt()
                setPadding(p, p, p, p)
            }
            emptyCard.addView(TextView(this).apply {
                text = "Belum ada video terunggah"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(R.color.text))
            })
            emptyCard.addView(TextView(this).apply {
                text = "Upload manual atau jadwalkan dari tab Addon."
                textSize = 12f
                setTextColor(getColor(R.color.text_muted))
                setPadding(0, (4 * density).toInt(), 0, 0)
            })
            videoListContainer.addView(emptyCard)
            totalViewsText.text = "0"
            return
        }

        lifecycleScope.launch {
            val token = withContext(Dispatchers.IO) {
                TokenManager.getStoredToken(this@DashboardActivity)
            }
            val viewsMap = if (token != null) {
                withContext(Dispatchers.IO) {
                    try {
                        Uploader.fetchViewCounts(token, history.map { it.videoId })
                    } catch (_: Exception) {
                        emptyMap()
                    }
                }
            } else {
                emptyMap()
            }

            if (token == null) {
                Toast.makeText(this@DashboardActivity, "Login Google di Pengaturan untuk update tayangan", Toast.LENGTH_SHORT).show()
            }

            var totalViews = 0L
            for (v in history) totalViews += (viewsMap[v.videoId] ?: 0L)
            videoListContainer.removeAllViews()
            for (v in history) {
                val views = viewsMap[v.videoId] ?: 0L
                addVideoCard(v, views, totalViews)
            }
            totalViewsText.text = formatCompact(totalViews)
        }
    }

    private fun formatCompact(n: Long): String = when {
        n >= 1_000_000L -> String.format("%.1fM", n / 1_000_000.0)
        n >= 1_000L -> String.format("%.1fK", n / 1_000.0)
        else -> n.toString()
    }

    private fun addVideoCard(v: UploadedVideo, views: Long, totalViews: Long) {
        val density = resources.displayMetrics.density
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            val p = (14 * density).toInt()
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
        }

        card.addView(TextView(this).apply {
            text = v.title
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(getColor(R.color.text))
        })

        val sharePct = if (totalViews > 0) String.format("%.1f%%", views * 100.0 / totalViews) else "-"
        card.addView(TextView(this).apply {
            text = "Tayangan: $views  •  Porsi: $sharePct"
            textSize = 12f
            setTextColor(getColor(R.color.text_muted))
            setPadding(0, (4 * density).toInt(), 0, 0)
        })
        val clicks = v.safelinkClicks
        if (clicks >= 0) {
            val ratio = if (views > 0) String.format("%.1f%%", clicks * 100.0 / views) else "-"
            card.addView(TextView(this).apply {
                text = "Download (Safelink/MediaFire): $clicks  •  Rasio download/tayangan: $ratio"
                textSize = 11f
                setTextColor(getColor(R.color.text_muted))
                setPadding(0, (2 * density).toInt(), 0, 0)
            })
        }

        if (!v.shortlink.isNullOrBlank()) {
            card.addView(TextView(this).apply {
                text = v.shortlink
                textSize = 11f
                setTextColor(getColor(R.color.primary_bright))
                setPadding(0, (4 * density).toInt(), 0, 0)
            })
        }

        videoListContainer.addView(card)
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