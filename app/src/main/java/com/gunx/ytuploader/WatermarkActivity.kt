package com.gunx.ytuploader

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.setPadding
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.io.File

class WatermarkActivity : AppCompatActivity() {

    private val container: LinearLayout by lazy { findViewById(R.id.wmContainer) }
    private val pickLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val tmp = File(cacheDir, "wm_pick.png")
            contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            }
            val name = "Watermark ${System.currentTimeMillis() % 1000}"
            WatermarkManager.add(this, name, tmp)
            tmp.delete()
            refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_watermark)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        findViewById<Button>(R.id.addWmButton).setOnClickListener { pickLauncher.launch(arrayOf("image/*")) }
        refresh()
        setupBottomNav(R.id.nav_watermark)
    }

    override fun onResume() {
        super.onResume()
        findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_watermark
    }

    private fun refresh() {
        container.removeAllViews()
        val list = WatermarkManager.load(this)
        if (list.isEmpty()) {
            val tv = TextView(this).apply { text = "Belum ada watermark. Tekan Tambah." }
            container.addView(tv)
            return
        }
        for (w in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(8)
            }
            val img = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(120, 120)
                val bmp = BitmapFactory.decodeFile(w.filePath)
                if (bmp != null) setImageBitmap(bmp)
            }
            val info = TextView(this).apply {
                text = "${w.name}\nscale=${"%.2f".format(w.scale)} x=${"%.2f".format(w.xPct)} y=${"%.2f".format(w.yPct)} opacity=${"%.2f".format(w.opacity)}"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val editBtn = Button(this).apply { text = "Atur" }
            val delBtn = Button(this).apply { text = "Hapus" }
            editBtn.setOnClickListener { showEditDialog(w) }
            delBtn.setOnClickListener {
                WatermarkManager.remove(this, w.id)
                refresh()
            }
            row.addView(img)
            row.addView(info)
            row.addView(editBtn)
            row.addView(delBtn)
            container.addView(row)
        }
    }

    private fun showEditDialog(w: Watermark) {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16) }
        fun seek(label: String, value: Float, max: Int, on: (Float) -> Unit): SeekBar {
            val tv = TextView(this).apply { text = "$label: ${"%.2f".format(value)}" }
            val sb = SeekBar(this).apply {
                this.max = max
                progress = (value * max).toInt()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = p / max.toFloat()
                        tv.text = "$label: ${"%.2f".format(v)}"
                        on(v)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }
            layout.addView(tv)
            layout.addView(sb)
            return sb
        }
        seek("Ukuran (scale)", w.scale, 100) { w.scale = it.coerceAtLeast(0.05f) }
        seek("Posisi X", w.xPct, 100) { w.xPct = it }
        seek("Posisi Y", w.yPct, 100) { w.yPct = it }
        seek("Transparansi", w.opacity, 100) { w.opacity = it.coerceAtLeast(0.1f) }

        val nameEdit = android.widget.EditText(this).apply { setText(w.name) }
        layout.addView(TextView(this).apply { text = "Nama" })
        layout.addView(nameEdit)

        AlertDialog.Builder(this)
            .setTitle("Atur Watermark")
            .setView(layout)
            .setPositiveButton("Simpan") { _, _ ->
                val updated = w.copy(name = nameEdit.text.toString().ifBlank { w.name })
                WatermarkManager.update(this, updated)
                refresh()
            }
            .setNegativeButton("Batal", null)
            .show()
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
