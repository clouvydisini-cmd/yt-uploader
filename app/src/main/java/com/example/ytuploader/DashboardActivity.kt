package com.example.ytuploader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.google.android.material.bottomnavigation.BottomNavigationView

class DashboardActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dashboard)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        val scheduleText = findViewById<TextView>(R.id.scheduleText)
        val uploadCountText = findViewById<TextView>(R.id.uploadCountText)
        val nextSlotText = findViewById<TextView>(R.id.nextSlotText)
        val versionText = findViewById<TextView>(R.id.versionText)

        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        scheduleText.text = UploadSchedule.summary(prefs)
        uploadCountText.text = "Upload hari ini: ${UploadSchedule.uploadsToday(prefs)}/${UploadSchedule.slots.size}"
        nextSlotText.text = "Slot berikutnya: ${UploadSchedule.nextSlot()}"
        versionText.text = "Versi: ${packageManager.getPackageInfo(packageName, 0).versionName}"

        setupBottomNav(R.id.nav_dashboard)
        lifecycleScope.launch { AutoUpdater.check(this@DashboardActivity) }
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        findViewById<TextView>(R.id.scheduleText).text = UploadSchedule.summary(prefs)
        findViewById<TextView>(R.id.uploadCountText).text = "Upload hari ini: ${UploadSchedule.uploadsToday(prefs)}/${UploadSchedule.slots.size}"
        findViewById<TextView>(R.id.nextSlotText).text = "Slot berikutnya: ${UploadSchedule.nextSlot()}"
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
