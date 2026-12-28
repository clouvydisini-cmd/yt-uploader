package com.gunx.ytuploader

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
        AutoUpdater.resumePendingInstall(this)
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        findViewById<TextView>(R.id.scheduleText).text = UploadSchedule.summary(prefs)
        findViewById<TextView>(R.id.uploadCountText).text = "Upload hari ini: ${UploadSchedule.uploadsToday(prefs)}/${UploadSchedule.slots.size}"
        findViewById<TextView>(R.id.nextSlotText).text = "Slot berikutnya: ${UploadSchedule.nextSlot()}"
        refreshAnalytics()
        findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_dashboard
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

        val sharePct = if (totalViews > 0) "%.1f".format(views * 100.0 / totalViews) else "-"
        val pctTv = TextView(this).apply {
            text = "Bagian tayangan: $sharePct% dari total"
        }
        row.addView(pctTv)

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