package com.gunx.ytuploader

import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import org.json.JSONArray

class TitleTemplateActivity : AppCompatActivity() {

    private lateinit var templateInput: EditText
    private lateinit var templateContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_title_template)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)
        toolbar.setNavigationOnClickListener { finish() }

        templateInput = findViewById(R.id.templateInput)
        templateContainer = findViewById(R.id.templateListContainer)

        findViewById<Button>(R.id.saveTemplateButton).setOnClickListener {
            val t = templateInput.text.toString().trim()
            if (t.isEmpty()) {
                Toast.makeText(this, "Template judul kosong", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val list = loadTemplates().toMutableList()
            list.add(t)
            saveTemplates(list)
            templateInput.setText("")
            refreshTemplates()
            Toast.makeText(this, "Template judul disimpan", Toast.LENGTH_SHORT).show()
        }

        refreshTemplates()
    }

    override fun onResume() {
        super.onResume()
        refreshTemplates()
    }

    private fun refreshTemplates() {
        templateContainer.removeAllViews()
        val templates = loadTemplates()
        val density = resources.displayMetrics.density
        if (templates.isEmpty()) {
            templateContainer.addView(TextView(this).apply {
                text = "Belum ada template judul. Tambahkan di kolom atas.\nGunakan {nama_addon} untuk mengganti dengan nama addon."
                textSize = 12f
                setTextColor(getColor(R.color.text_muted))
            })
            return
        }
        templates.forEachIndexed { idx, text ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_input)
                val p = (10 * density).toInt()
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * density).toInt() }
            }
            val header = TextView(this).apply {
                this.text = if (idx == 0) "Template utama" else "Template ${idx + 1}"
                textSize = 11f
                setTextColor(getColor(R.color.primary_bright))
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            card.addView(header)
            card.addView(TextView(this).apply {
                this.text = text
                textSize = 13f
                setTextColor(getColor(R.color.text))
                setPadding(0, (4 * density).toInt(), 0, (6 * density).toInt())
            })

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            fun actionButton(label: String, colorRes: Int, onClick: () -> Unit): MaterialButton =
                MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    this.text = label
                    isAllCaps = false
                    textSize = 11f
                    setTextColor(getColor(colorRes))
                    minHeight = 0
                    minimumHeight = 0
                    val padH = (10 * density).toInt()
                    val padV = (4 * density).toInt()
                    setPadding(padH, padV, padH, padV)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = (6 * density).toInt() }
                    setOnClickListener { onClick() }
                }

            if (idx > 0) {
                actions.addView(actionButton("Jadikan utama", R.color.primary_bright) {
                    val updated = loadTemplates().toMutableList()
                    if (idx in updated.indices) {
                        val picked = updated.removeAt(idx)
                        updated.add(0, picked)
                        saveTemplates(updated)
                        refreshTemplates()
                        Toast.makeText(this, "Template utama diperbarui", Toast.LENGTH_SHORT).show()
                    }
                })
            }
            actions.addView(actionButton("Ubah", R.color.text) {
                val edit = EditText(this).apply {
                    setText(loadTemplates().getOrNull(idx).orEmpty())
                }
                AlertDialog.Builder(this)
                    .setTitle("Ubah template judul")
                    .setView(edit)
                    .setPositiveButton("Simpan") { _, _ ->
                        val newText = edit.text.toString().trim()
                        if (newText.isEmpty()) {
                            Toast.makeText(this, "Template judul kosong", Toast.LENGTH_SHORT).show()
                            return@setPositiveButton
                        }
                        val updated = loadTemplates().toMutableList()
                        if (idx in updated.indices) {
                            updated[idx] = newText
                            saveTemplates(updated)
                            refreshTemplates()
                        }
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            })
            actions.addView(actionButton("Hapus", R.color.danger) {
                val updated = loadTemplates().toMutableList()
                if (idx in updated.indices) {
                    updated.removeAt(idx)
                    saveTemplates(updated)
                    refreshTemplates()
                    Toast.makeText(this, "Template dihapus", Toast.LENGTH_SHORT).show()
                }
            })
            card.addView(actions)
            templateContainer.addView(card)
        }
    }

    private fun loadTemplates(): List<String> {
        val raw = AccountPrefs.get(this).getString("title_templates", "[]").orEmpty()
        val list = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) list.add(arr.getString(i))
        } catch (_: Exception) {
        }
        // Migrasi dari setting lama bila daftar masih kosong.
        if (list.isEmpty()) {
            val legacy = AccountPrefs.get(this).getString("title_template", "").orEmpty().trim()
            if (legacy.isNotEmpty()) list.add(legacy)
        }
        return list
    }

    private fun saveTemplates(list: List<String>) {
        val arr = JSONArray()
        for (item in list) arr.put(item)
        AccountPrefs.get(this).edit()
            .putString("title_templates", arr.toString())
            .putString("title_template", list.firstOrNull().orEmpty())
            .apply()
    }
}
