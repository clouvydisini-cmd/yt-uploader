package com.gunx.ytuploader

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class StatusActivity : AppCompatActivity() {
    private lateinit var queueList: LinearLayout
    private lateinit var historyList: LinearLayout
    private lateinit var queueEmpty: TextView
    private lateinit var historyEmpty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_status)
        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)
        queueList = findViewById(R.id.queueList)
        historyList = findViewById(R.id.historyList)
        queueEmpty = findViewById(R.id.queueEmpty)
        historyEmpty = findViewById(R.id.historyEmpty)
        setupBottomNav(R.id.nav_status)
    }

    override fun onResume() {
        super.onResume()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_status
        render()
    }

    private fun render() {
        queueList.removeAllViews()
        val q = UploadQueue.load(this)
        queueEmpty.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
        for (item in q) {
            queueList.addView(itemCard(
                title = item.title,
                subtitle = "Menunggu diproses",
                onClick = { showQueuePopup(item) }
            ))
        }
        historyList.removeAllViews()
        val h = UploadHistory.load(this)
        historyEmpty.visibility = if (h.isEmpty()) View.VISIBLE else View.GONE
        val dateFormat = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault())
        for (v in h) {
            historyList.addView(itemCard(
                title = v.title,
                subtitle = "Terunggah ${dateFormat.format(Date(v.uploadedAt))}",
                onClick = { showHistoryPopup(v) }
            ))
        }
    }

    private fun itemCard(title: String, subtitle: String, onClick: () -> Unit): LinearLayout {
        val density = resources.displayMetrics.density
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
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
        card.addView(TextView(this).apply {
            text = title.ifBlank { "(tanpa judul)" }
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.text))
        })
        card.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(getColor(R.color.text_muted))
            setPadding(0, (4 * density).toInt(), 0, 0)
        })
        return card
    }

    private fun showQueuePopup(item: QueueItem) {
        val msg = buildString {
            append("Judul: ${item.title}\n")
            append("Video: ${item.videoPath}\n")
            if (item.addonLink.isNotBlank()) append("MediaFire: ${item.addonLink}\n")
            if (!item.addonShortlink.isNullOrBlank()) append("Safelinku: ${item.addonShortlink}\n")
            if (!item.thumbPath.isNullOrBlank()) append("Thumbnail: ${item.thumbPath}\n")
            append("Deskripsi: ${item.desc.take(200)}")
        }
        AlertDialog.Builder(this)
            .setTitle("Status proses")
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showHistoryPopup(v: UploadedVideo) {
        val date = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(Date(v.uploadedAt))
        val msg = buildString {
            append("Judul: ${v.title}\n")
            append("Video ID: ${v.videoId}\n")
            append("Diunggah: $date\n")
            if (!v.shortlink.isNullOrBlank()) append("Shortlink: ${v.shortlink}\n")
            if (v.safelinkClicks >= 0) append("Klik Safelinku: ${v.safelinkClicks}\n")
            append("Link YouTube: https://youtu.be/${v.videoId}")
        }
        AlertDialog.Builder(this)
            .setTitle("Detail upload")
            .setMessage(msg)
            .setPositiveButton("OK", null)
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
