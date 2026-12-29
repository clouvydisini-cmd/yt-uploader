package com.gunx.ytuploader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import kotlin.math.roundToInt

class WatermarkActivity : AppCompatActivity() {

    private val container: LinearLayout by lazy { findViewById(R.id.wmContainer) }
    private var activePreviewView: WatermarkPreviewView? = null
    private var activeSampleBg: Bitmap? = null

    private val pickLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val tmp = File(cacheDir, "wm_pick.png")
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { out -> input.copyTo(out) }
                }
                val check = BitmapFactory.decodeFile(tmp.absolutePath)
                if (check == null) {
                    Toast.makeText(this, "File bukan gambar valid", Toast.LENGTH_SHORT).show()
                    return@registerForActivityResult
                }
                check.recycle()
                val name = "Watermark ${WatermarkManager.load(this).size + 1}"
                val added = WatermarkManager.add(this, name, tmp)
                refresh()
                showEditDialog(added)
            } finally {
                tmp.delete()
            }
        }
    }

    private val sampleThumbLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val bmp = ThumbnailEditor.loadBitmap(this, uri)
            if (bmp == null) {
                Toast.makeText(this, "Gambar thumbnail tidak bisa dibaca", Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            activeSampleBg?.recycle()
            activeSampleBg = bmp
            activePreviewView?.setBackgroundBitmap(bmp)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_watermark)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        findViewById<Button>(R.id.addWmButton).setOnClickListener {
            pickLauncher.launch(arrayOf("image/*"))
        }
        refresh()
        setupBottomNav(R.id.nav_watermark)
    }

    override fun onResume() {
        super.onResume()
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_watermark
    }

    override fun onDestroy() {
        super.onDestroy()
        activeSampleBg?.recycle()
        activeSampleBg = null
    }

    private fun refresh() {
        container.removeAllViews()
        val list = WatermarkManager.load(this)
        val density = resources.displayMetrics.density
        if (list.isEmpty()) {
            val emptyCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                val p = (20 * density).toInt()
                setPadding(p, p, p, p)
                gravity = Gravity.CENTER
            }
            emptyCard.addView(TextView(this).apply {
                text = "Belum ada watermark"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(R.color.text))
                gravity = Gravity.CENTER
            })
            emptyCard.addView(TextView(this).apply {
                text = "Tambahkan logo PNG untuk dipasang di thumbnail 16:9."
                textSize = 12f
                setTextColor(getColor(R.color.text_muted))
                gravity = Gravity.CENTER
                setPadding(0, (6 * density).toInt(), 0, 0)
            })
            container.addView(emptyCard)
            return
        }

        for (w in list) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                val p = (14 * density).toInt()
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * density).toInt() }
            }

            // Mini 16:9 preview yang akurat sesuai posisi/ukuran/transparansi tersimpan
            val wmBmp = BitmapFactory.decodeFile(w.filePath)
            val miniPreview = WatermarkPreviewView(this).apply {
                interactive = false
                showBadge = true
                wmScale = w.scale
                wmXPct = w.xPct
                wmYPct = w.yPct
                wmOpacity = w.opacity
                setWatermarkBitmap(wmBmp)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            card.addView(miniPreview)

            val titleTv = TextView(this).apply {
                text = w.name
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(R.color.text))
                setPadding(0, (10 * density).toInt(), 0, (4 * density).toInt())
            }
            card.addView(titleTv)

            val metaTv = TextView(this).apply {
                val sc = (w.scale * 100).roundToInt()
                val op = (w.opacity * 100).roundToInt()
                val xp = (w.xPct * 100).roundToInt()
                val yp = (w.yPct * 100).roundToInt()
                text = "Ukuran $sc%  •  Transparansi $op%  •  X $xp% · Y $yp%"
                textSize = 12f
                setTextColor(getColor(R.color.text_muted))
            }
            card.addView(metaTv)

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (10 * density).toInt() }
            }
            val editBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonStyle).apply {
                text = "Atur Posisi (16:9)"
                isAllCaps = false
                cornerRadius = (10 * density).toInt()
                setBackgroundColor(getColor(R.color.primary_soft))
                setTextColor(getColor(R.color.text))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { showEditDialog(w) }
            }
            val delBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Hapus"
                isAllCaps = false
                cornerRadius = (10 * density).toInt()
                setTextColor(getColor(R.color.danger))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (8 * density).toInt() }
                setOnClickListener {
                    MaterialAlertDialogBuilder(this@WatermarkActivity)
                        .setTitle("Hapus watermark?")
                        .setMessage("Watermark \"${w.name}\" akan dihapus permanen.")
                        .setPositiveButton("Hapus") { _, _ ->
                            WatermarkManager.remove(this@WatermarkActivity, w.id)
                            refresh()
                        }
                        .setNegativeButton("Batal", null)
                        .show()
                }
            }
            actions.addView(editBtn)
            actions.addView(delBtn)
            card.addView(actions)

            container.addView(card)
        }
    }

    private fun showEditDialog(w: Watermark) {
        val wmBmp = BitmapFactory.decodeFile(w.filePath)
        if (wmBmp == null) {
            Toast.makeText(this, "File watermark tidak ditemukan", Toast.LENGTH_SHORT).show()
            return
        }

        val view = LayoutInflater.from(this).inflate(R.layout.dialog_watermark_editor, null)
        val preview = view.findViewById<WatermarkPreviewView>(R.id.wmPreviewCanvas)
        val scaleLabel = view.findViewById<TextView>(R.id.scaleLabel)
        val opacityLabel = view.findViewById<TextView>(R.id.opacityLabel)
        val posXLabel = view.findViewById<TextView>(R.id.posXLabel)
        val posYLabel = view.findViewById<TextView>(R.id.posYLabel)
        val scaleSeek = view.findViewById<SeekBar>(R.id.scaleSeek)
        val opacitySeek = view.findViewById<SeekBar>(R.id.opacitySeek)
        val posXSeek = view.findViewById<SeekBar>(R.id.posXSeek)
        val posYSeek = view.findViewById<SeekBar>(R.id.posYSeek)
        val nameInput = view.findViewById<EditText>(R.id.wmNameInput)

        var draftScale = w.scale.coerceIn(0.05f, 1.0f)
        var draftOpacity = w.opacity.coerceIn(0.1f, 1.0f)
        var draftX = w.xPct.coerceIn(0f, 1f)
        var draftY = w.yPct.coerceIn(0f, 1f)
        var updatingFromCode = false

        fun syncLabels() {
            scaleLabel.text = "Ukuran: ${(draftScale * 100).roundToInt()}%"
            opacityLabel.text = "Transparansi: ${(draftOpacity * 100).roundToInt()}%"
            posXLabel.text = "Posisi X: ${(draftX * 100).roundToInt()}%"
            posYLabel.text = "Posisi Y: ${(draftY * 100).roundToInt()}%"
        }

        fun syncSeekbars() {
            updatingFromCode = true
            scaleSeek.progress = (draftScale * 100).roundToInt()
            opacitySeek.progress = (draftOpacity * 100).roundToInt()
            posXSeek.progress = (draftX * 100).roundToInt()
            posYSeek.progress = (draftY * 100).roundToInt()
            updatingFromCode = false
            syncLabels()
        }

        nameInput.setText(w.name)
        preview.interactive = true
        preview.showBadge = true
        preview.wmScale = draftScale
        preview.wmOpacity = draftOpacity
        preview.wmXPct = draftX
        preview.wmYPct = draftY
        preview.setWatermarkBitmap(wmBmp)
        preview.setBackgroundBitmap(activeSampleBg)
        activePreviewView = preview

        preview.onPositionChanged = { nx, ny ->
            draftX = nx
            draftY = ny
            updatingFromCode = true
            posXSeek.progress = (draftX * 100).roundToInt()
            posYSeek.progress = (draftY * 100).roundToInt()
            updatingFromCode = false
            syncLabels()
        }

        syncSeekbars()

        scaleSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (updatingFromCode) return
                draftScale = (p / 100f).coerceAtLeast(0.05f)
                preview.wmScale = draftScale
                draftX = preview.wmXPct
                draftY = preview.wmYPct
                syncLabels()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        opacitySeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (updatingFromCode) return
                draftOpacity = (p / 100f).coerceAtLeast(0.1f)
                preview.wmOpacity = draftOpacity
                syncLabels()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        posXSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (updatingFromCode) return
                draftX = p / 100f
                preview.wmXPct = draftX
                syncLabels()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        posYSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (updatingFromCode) return
                draftY = p / 100f
                preview.wmYPct = draftY
                syncLabels()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        view.findViewById<Button>(R.id.pickSampleThumbBtn).setOnClickListener {
            sampleThumbLauncher.launch(arrayOf("image/*"))
        }
        view.findViewById<Button>(R.id.clearSampleThumbBtn).setOnClickListener {
            activeSampleBg?.recycle()
            activeSampleBg = null
            preview.setBackgroundBitmap(null)
        }

        val snapMap = mapOf(
            R.id.snapTL to "tl",
            R.id.snapTC to "tc",
            R.id.snapTR to "tr",
            R.id.snapBL to "bl",
            R.id.snapCenter to "c",
            R.id.snapBR to "br"
        )
        for ((btnId, preset) in snapMap) {
            view.findViewById<Button>(btnId).setOnClickListener {
                preview.snapTo(preset)
                draftX = preview.wmXPct
                draftY = preview.wmYPct
                syncSeekbars()
            }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Atur Watermark (16:9)")
            .setView(view)
            .setPositiveButton("Simpan") { _, _ ->
                val updated = w.copy(
                    name = nameInput.text.toString().trim().ifBlank { w.name },
                    scale = draftScale,
                    xPct = draftX,
                    yPct = draftY,
                    opacity = draftOpacity
                )
                WatermarkManager.update(this, updated)
                refresh()
                Toast.makeText(this, "Watermark disimpan", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .setOnDismissListener {
                activePreviewView = null
                wmBmp.recycle()
            }
            .show()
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
