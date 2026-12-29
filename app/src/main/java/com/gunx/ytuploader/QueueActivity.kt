package com.gunx.ytuploader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView

class QueueActivity : AppCompatActivity() {

    private lateinit var queueList: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var processButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_queue)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        queueList = findViewById(R.id.queueList)
        statusText = findViewById(R.id.statusText)
        processButton = findViewById(R.id.processButton)

        processButton.setOnClickListener {
            val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
            if (UploadSchedule.uploadsToday(prefs) >= UploadSchedule.slots.size) {
                Toast.makeText(this, "Limit upload hari ini habis", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            UploadWorker.schedule(this)
            Toast.makeText(this, "Antrian diproses sesuai jadwal", Toast.LENGTH_SHORT).show()
        }
        setupBottomNav()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        queueList.removeAllViews()
        val items = UploadQueue.load(this)
        statusText.text = if (items.isEmpty()) {
            "Antrian kosong."
        } else {
            "${items.size} video di antrian. Klik Hapus untuk membuang dari antrian."
        }
        if (items.isEmpty()) return
        val density = resources.displayMetrics.density
        for (item in items) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                val p = (14 * density).toInt()
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * density).toInt() }
            }
            card.addView(TextView(this).apply {
                text = item.title.ifBlank { File(item.videoPath).name }
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.text))
            })
            card.addView(TextView(this).apply {
                text = "Dibuat: ${java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.US).format(java.util.Date(item.createdAt))}" +
                    "  •  ${java.io.File(item.videoPath).name}"
                textSize = 11f
                setTextColor(getColor(R.color.text_muted))
                setPadding(0, (4 * density).toInt(), 0, 0)
            })
            val btn = Button(this).apply {
                text = "Hapus dari Antrian"
                setOnClickListener {
                    AlertDialog.Builder(this@QueueActivity)
                        .setTitle("Hapus dari antrian?")
                        .setMessage(item.title.ifBlank { "Item ini" })
                        .setPositiveButton("Hapus") { _, _ ->
                            UploadQueue.remove(this@QueueActivity, item.id)
                            UploadQueue.deleteFiles(this@QueueActivity, item)
                            AppLog.log("QUEUE", "Hapus antrian: ${item.title}")
                            Toast.makeText(this@QueueActivity, "Dihapus dari antrian", Toast.LENGTH_SHORT).show()
                            refresh()
                        }
                        .setNegativeButton("Batal", null)
                        .show()
                }
            }
            card.addView(btn)
            queueList.addView(card)
        }
    }

    private fun setupBottomNav() {
        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        nav.setOnItemSelectedListener { item ->
            if (item.itemId == R.id.nav_dashboard) {
                startActivity(Intent(this, DashboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                return@setOnItemSelectedListener true
            }
            if (item.itemId == R.id.nav_addon) {
                startActivity(Intent(this, AddonActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                return@setOnItemSelectedListener true
            }
            false
        }
    }
}
