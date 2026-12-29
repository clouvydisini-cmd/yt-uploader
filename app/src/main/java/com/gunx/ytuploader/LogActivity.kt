package com.gunx.ytuploader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class LogActivity : AppCompatActivity() {

    private lateinit var logText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)
        toolbar.setNavigationOnClickListener { finish() }

        logText = findViewById(R.id.logText)
        val scroll = findViewById<androidx.core.widget.NestedScrollView>(R.id.logScroll)
        logText.text = AppLog.read()
        scroll.post { scroll.fullScroll(android.view.View.FOCUS_DOWN) }

        findViewById<Button>(R.id.copyLogButton).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Log YT Uploader", AppLog.read()))
            Toast.makeText(this, "Log disalin", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.clearLogButton).setOnClickListener {
            AppLog.clear()
            logText.text = AppLog.read()
            Toast.makeText(this, "Log dihapus", Toast.LENGTH_SHORT).show()
        }
    }
}
