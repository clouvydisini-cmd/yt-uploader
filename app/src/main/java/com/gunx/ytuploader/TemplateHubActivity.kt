package com.gunx.ytuploader

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView

class TemplateHubActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_template_hub)
        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)
        findViewById<android.widget.Button>(R.id.wmButton).setOnClickListener {
            startActivity(Intent(this, WatermarkActivity::class.java))
        }
        findViewById<android.widget.Button>(R.id.titleButton).setOnClickListener {
            startActivity(Intent(this, TitleTemplateActivity::class.java))
        }
        findViewById<android.widget.Button>(R.id.descButton).setOnClickListener {
            startActivity(Intent(this, DescriptionActivity::class.java))
        }
        setupBottomNav(R.id.nav_watermark)
    }

    override fun onResume() {
        super.onResume()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_watermark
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
