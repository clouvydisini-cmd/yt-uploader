package com.gunx.ytuploader

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView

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
            val tv = TextView(this).apply {
                text = "${item.title}\nStatus: terjadwal/proses"
                setPadding(0, 8, 0, 8)
                setTextColor(getColor(R.color.text))
            }
            queueList.addView(tv)
        }
        historyList.removeAllViews()
        val h = UploadHistory.load(this)
        historyEmpty.visibility = if (h.isEmpty()) View.VISIBLE else View.GONE
        for (v in h) {
            val tv = TextView(this).apply {
                text = "${v.title}\nvideoId: ${v.videoId}"
                setPadding(0, 8, 0, 8)
                setTextColor(getColor(R.color.text))
            }
            historyList.addView(tv)
        }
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
                R.id.nav_description -> Intent(this, DescriptionActivity::class.java)
                else -> null
            } ?: return@setOnItemSelectedListener false
            startActivity(intent)
            overridePendingTransition(0, 0)
            finish()
            true
        }
    }
}
