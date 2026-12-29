package com.gunx.ytuploader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import org.json.JSONArray

class DescriptionActivity : AppCompatActivity() {

    private lateinit var templateContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_description)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        val input = findViewById<EditText>(R.id.hashtagInput)
        val seed = findViewById<EditText>(R.id.descSeedInput)
        val output = findViewById<TextView>(R.id.hashtagOutput)
        val templateInput = findViewById<EditText>(R.id.templateInput)
        templateContainer = findViewById(R.id.templateListContainer)

        findViewById<Button>(R.id.generateButton).setOnClickListener {
            val kw = input.text.toString()
            if (kw.isBlank()) {
                Toast.makeText(this, "Isi kata kunci dulu", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val tags = HashtagGenerator.generate(kw)
            output.text = tags.joinToString(" ")
        }
        findViewById<Button>(R.id.copyButton).setOnClickListener {
            val txt = output.text.toString()
            if (txt.isBlank()) return@setOnClickListener
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("tags", txt))
            Toast.makeText(this, "Disalin ke clipboard", Toast.LENGTH_SHORT).show()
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
            val list = loadTemplates().toMutableList()
            list.add(t)
            saveTemplates(list)
            templateInput.setText("")
            refreshTemplates()
            Toast.makeText(this, "Template disimpan", Toast.LENGTH_SHORT).show()
        }

        refreshTemplates()
        setupBottomNav(R.id.nav_description)
    }

    override fun onResume() {
        super.onResume()
        refreshTemplates()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_description
    }

    private fun refreshTemplates() {
        templateContainer.removeAllViews()
        val templates = loadTemplates()
        val density = resources.displayMetrics.density
        if (templates.isEmpty()) {
            templateContainer.addView(TextView(this).apply {
                text = "Belum ada template tersimpan."
                textSize = 12f
                setTextColor(getColor(R.color.text_muted))
            })
            return
        }
        templates.forEachIndexed { idx, text ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_input)
                val p = (10 * density).toInt()
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * density).toInt() }
            }
            row.addView(TextView(this).apply {
                this.text = text.take(120)
                textSize = 12f
                setTextColor(getColor(R.color.text))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val delBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                this.text = "Hapus"
                isAllCaps = false
                textSize = 11f
                setTextColor(getColor(R.color.danger))
                minHeight = 0
                minimumHeight = 0
                val padH = (10 * density).toInt()
                val padV = (4 * density).toInt()
                setPadding(padH, padV, padH, padV)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (8 * density).toInt() }
                setOnClickListener {
                    val updated = loadTemplates().toMutableList()
                    if (idx in updated.indices) {
                        updated.removeAt(idx)
                        saveTemplates(updated)
                        refreshTemplates()
                    }
                }
            }
            row.addView(delBtn)
            templateContainer.addView(row)
        }
    }

    private fun loadTemplates(): List<String> {
        val raw = AccountPrefs.get(this).getString("desc_templates", "[]").orEmpty()
        val list = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) list.add(arr.getString(i))
        } catch (_: Exception) {
        }
        return list
    }

    private fun saveTemplates(list: List<String>) {
        val arr = JSONArray()
        for (item in list) arr.put(item)
        AccountPrefs.get(this).edit()
            .putString("desc_templates", arr.toString()).apply()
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
