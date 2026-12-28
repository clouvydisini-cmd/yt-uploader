package com.example.ytuploader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class HashtagActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_hashtag)
        val input = findViewById<EditText>(R.id.hashtagInput)
        val output = findViewById<TextView>(R.id.hashtagOutput)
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
            val desc = findViewById<EditText>(R.id.descSeedInput).text.toString()
            output.text = HashtagGenerator.fillDescription(desc, kw)
        }
    }
}