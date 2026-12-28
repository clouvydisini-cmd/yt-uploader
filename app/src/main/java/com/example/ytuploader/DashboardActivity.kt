package com.example.ytuploader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dashboard)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        val scheduleText = findViewById<TextView>(R.id.scheduleText)
        val uploadCountText = findViewById<TextView>(R.id.uploadCountText)
        val nextSlotText = findViewById<TextView>(R.id.nextSlotText)
        val versionText = findViewById<TextView>(R.id.versionText)
        totalViewsText = findViewById(R.id.totalViewsText)
        videoListContainer = findViewById(R.id.videoListContainer)

        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        scheduleText.text = UploadSchedule.summary(prefs)
        uploadCountText.text = "Upload hari ini: ${UploadSchedule.uploadsToday(prefs)}/${UploadSchedule.slots.size}"
        nextSlotText.text = "Slot berikutnya: ${UploadSchedule.nextSlot()}"
        versionText.text = "Versi: ${packageManager.getPackageInfo(packageName, 0).versionName}"

        setupBottomNav(R.id.nav_dashboard)
        lifecycleScope.launch { AutoUpdater.check(this@DashboardActivity) }
        refreshAnalytics()
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        findViewById<TextView>(R.id.scheduleText).text = UploadSchedule.summary(prefs)
        findViewById<TextView>(R.id.uploadCountText).text = "Upload hari ini: ${UploadSchedule.uploadsToday(prefs)}/${UploadSchedule.slots.size}"
        findViewById<TextView>(R.id.nextSlotText).text = "Slot berikutnya: ${UploadSchedule.nextSlot()}"
        refreshAnalytics()
    }

    private fun refreshAnalytics() {
        videoListContainer.removeAllViews()
        val history = UploadHistory.load(this)
        if (history.isEmpty()) {
            val empty = TextView(this).apply { text = "Belum ada video yang diunggah." }
            videoListContainer.addView(empty)
            totalViewsText.text = "Total tayangan: 0"
            return
        }

        val token = getStoredToken()
        lifecycleScope.launch {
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
                Toast.makeText(this@DashboardActivity, "Login Google diperlukan untuk lihat tayangan", Toast.LENGTH_SHORT).show()
            }

            var totalViews = 0L
            for (v in history) totalViews += (viewsMap[v.videoId] ?: 0L)
            videoListContainer.removeAllViews()
            for (v in history) {
                val views = viewsMap[v.videoId] ?: 0L
                addVideoRow(v, views, totalViews)
            }
            totalViewsText.text = "Total tayangan: $totalViews"
        }
    }

    private fun getStoredToken(): String? {
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val t = prefs.getString("yt_access_token", "").orEmpty()
        val time = prefs.getLong("yt_token_time", 0L)
        if (t.isNotEmpty() && System.currentTimeMillis() - time < 50L * 60 * 1000) return t
        return null
    }

    private fun addVideoRow(v: UploadedVideo, views: Long, totalViews: Long) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 8)
        }

        val titleTv = TextView(this).apply {
            text = v.title
            textStyleBold()
        }
        row.addView(titleTv)

        val viewsTv = TextView(this).apply {
            text = "Tayangan YouTube: $views"
        }
        row.addView(viewsTv)

        val shortlinkTv = TextView(this).apply {
            text = "Safelinku: ${v.shortlink ?: "-"}"
            textSize = 12f
        }
        row.addView(shortlinkTv)

        val clicks = v.safelinkClicks
        val sharePct = if (totalViews > 0 && views >= 0) "%.1f".format(views * 100.0 / totalViews) else "-"
        val ctrText = if (clicks >= 0 && views > 0) "%.1f".format(clicks * 100.0 / views) else "-"
        val pctText = "Bagian tayangan: $sharePct% dari total  |  CTR klik/tayangan: $ctrText%"
        val pctTv = TextView(this).apply { text = pctText }
        row.addView(pctTv)

        val clicksTv = TextView(this).apply {
            text = "Klik Safelinku: ${if (clicks >= 0) clicks else "- (manual)"}"
        }
        row.addView(clicksTv)

        val setClicksBtn = Button(this).apply {
            text = "Set klik"
            setOnClickListener {
                val input = EditText(this@DashboardActivity)
                input.inputType = android.text.InputType.TYPE_CLASS_NUMBER
                if (clicks >= 0) input.setText(clicks.toString())
                AlertDialog.Builder(this@DashboardActivity)
                    .setTitle("Klik Safelinku: ${v.title}")
                    .setView(input)
                    .setPositiveButton("Simpan") { _, _ ->
                        val c = input.text.toString().trim().toLongOrNull()
                        if (c != null && c >= 0) {
                            UploadHistory.updateClicks(this@DashboardActivity, v.id, c)
                            refreshAnalytics()
                        }
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }
        }
        row.addView(setClicksBtn)

        // divider
        val divider = android.view.View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(0x33000000)
        }
        row.addView(divider)

        videoListContainer.addView(row)
    }

    private fun TextView.textStyleBold() {
        setTypeface(null, android.graphics.Typeface.BOLD)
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