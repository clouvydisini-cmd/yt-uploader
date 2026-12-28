package com.gunx.ytuploader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.json.JSONArray

class DescriptionActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_description)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        val input = findViewById<EditText>(R.id.hashtagInput)
        val seed = findViewById<EditText>(R.id.descSeedInput)
        val output = findViewById<TextView>(R.id.hashtagOutput)
        val templateInput = findViewById<EditText>(R.id.templateInput)
        val templateListText = findViewById<TextView>(R.id.templateListText)

        fun refreshTemplates() {
            val templates = loadTemplates()
            templateListText.text = if (templates.isEmpty()) "Belum ada template." else templates.mapIndexed { i, t -> "${i + 1}. ${t.take(80)}" }.joinToString("\n")
        }

        findViewById<Button>(R.id.generateButton).setOnClickListener {
            val kw = input.text.toString()
            val tags = HashtagGenerator.generate(kw)
            output.text = tags.joinToString(" ")
        }
        findViewById<Button>(R.id.copyButton).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("tags", output.text))
            Toast.makeText(this, "Disalin", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.fillButton).setOnClickListener {
            val kw = input.text.toString()
            val desc = seed.text.toString()
            output.text = HashtagGenerator.fillDescription(desc, kw)
        }
        findViewById<Button>(R.id.saveTemplateButton).setOnClickListener {
            val t = templateInput.text.toString().trim()
            if (t.isEmpty()) {
                Toast.makeText(this, "Template kosong", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
            val arr = JSONArray(prefs.getString("desc_templates", "[]").orEmpty())
            arr.put(t)
            prefs.edit().putString("desc_templates", arr.toString()).apply()
            templateInput.setText("")
            refreshTemplates()
            Toast.makeText(this, "Template disimpan", Toast.LENGTH_SHORT).show()
        }

        refreshTemplates()
        setupBottomNav(R.id.nav_description)
    }

    override fun onResume() {
        super.onResume()
        findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_description
    }

    private fun loadTemplates(): List<String> {
        val raw = getSharedPreferences("prefs", Context.MODE_PRIVATE).getString("desc_templates", "[]").orEmpty()
        val list = mutableListOf<String>()
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) list.add(arr.getString(i))
        } catch (_: Exception) {
        }
        return list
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
