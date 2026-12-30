package com.gunx.ytuploader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WaBotActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText
    private lateinit var phoneInput: EditText
    private lateinit var pairButton: Button
    private lateinit var copyPairingCodeButton: Button
    private lateinit var statusButton: Button
    private lateinit var resetSessionButton: Button
    private lateinit var startTermuxButton: Button
    private lateinit var statusText: TextView
    private lateinit var pairingCodeText: TextView
    private lateinit var targetInput: EditText
    private lateinit var addTargetButton: Button
    private lateinit var checkIdButton: Button
    private lateinit var resolveChannelButton: Button
    private lateinit var targetList: LinearLayout
    private lateinit var refreshTargetsButton: Button
    private lateinit var enabledSwitch: SwitchCompat
    private lateinit var templateInput: EditText
    private lateinit var delayInput: EditText
    private lateinit var channelIdInput: EditText
    private lateinit var channelNameInput: EditText
    private lateinit var saveButton: Button
    private lateinit var testButton: Button
    private lateinit var logText: TextView
    private var lastPairingCode: String = "-"
    private var lastResolvedId: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_wa_bot)
        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)

        urlInput = findViewById(R.id.waBotUrlInput)
        phoneInput = findViewById(R.id.waBotPhoneInput)
        pairButton = findViewById(R.id.waBotPairButton)
        copyPairingCodeButton = findViewById(R.id.waBotCopyPairingCodeButton)
        statusButton = findViewById(R.id.waBotStatusButton)
        resetSessionButton = findViewById(R.id.waBotResetSessionButton)
        startTermuxButton = findViewById(R.id.waBotStartTermuxButton)
        statusText = findViewById(R.id.waBotStatusText)
        pairingCodeText = findViewById(R.id.waBotPairingCodeText)
        targetInput = findViewById(R.id.waBotTargetInput)
        addTargetButton = findViewById(R.id.waBotAddTargetButton)
        checkIdButton = findViewById(R.id.waBotCheckIdButton)
        resolveChannelButton = findViewById(R.id.waBotResolveChannelButton)
        targetList = findViewById(R.id.waBotTargetList)
        refreshTargetsButton = findViewById(R.id.waBotRefreshTargetsButton)
        enabledSwitch = findViewById(R.id.waBotEnabled)
        templateInput = findViewById(R.id.waBotTemplateInput)
        delayInput = findViewById(R.id.waBotDelayInput)
        channelIdInput = findViewById(R.id.waBotChannelIdInput)
        channelNameInput = findViewById(R.id.waBotChannelNameInput)
        saveButton = findViewById(R.id.waBotSaveButton)
        testButton = findViewById(R.id.waBotTestButton)
        logText = findViewById(R.id.waBotLogText)

        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        urlInput.setText(prefs.getString("wa_bot_url", "http://127.0.0.1:3001").orEmpty())
        enabledSwitch.isChecked = prefs.getBoolean("wa_bot_enabled", false)
        templateInput.setText(prefs.getString("wa_bot_template", "Link Download : {link}").orEmpty())
        delayInput.setText(prefs.getString("wa_bot_delay", "5").orEmpty())
        channelIdInput.setText(prefs.getString("wa_bot_channel_id", "").orEmpty())
        channelNameInput.setText(prefs.getString("wa_bot_channel_name", "").orEmpty())

        pairButton.setOnClickListener {
            val phone = phoneInput.text.toString().trim()
            if (phone.isBlank()) { toast("Nomor wajib diisi"); return@setOnClickListener }
            WaBotClient.setBotUrl(this, urlInput.text.toString())
            lifecycleScope.launch {
                log("Meminta kode pairing...")
                val res = withContext(Dispatchers.IO) { WaBotClient.pair(this@WaBotActivity, phone) }
                if (res == null) { log("Gagal minta kode pairing"); toast("Gagal"); return@launch }
                if (res.has("error")) {
                    val err = res.optString("error")
                    val msg = if (err.contains("rate-overlimit", ignoreCase = true))
                        "Terlalu banyak permintaan. Tunggu beberapa menit, lalu coba lagi."
                    else err
                    log("Gagal minta kode: $msg")
                    toast(msg)
                    return@launch
                }
                val code = res.optString("code", "-")
                lastPairingCode = code
                pairingCodeText.text = "Kode pairing: $code"
                log("Kode pairing: $code. Tautkan di WhatsApp, lalu tunggu.")
                lifecycleScope.launch {
                    for (i in 1..12) {
                        kotlinx.coroutines.delay(5000)
                        val st = withContext(Dispatchers.IO) { WaBotClient.status(this@WaBotActivity) }
                        val c = st?.optBoolean("connected", false) == true
                        if (c) {
                            statusText.text = "Status: terhubung"
                            log("WhatsApp terhubung")
                            toast("Terhubung")
                            return@launch
                        }
                    }
                    log("Belum terhubung. Cek status manual.")
                }
            }
        }

        startTermuxButton.setOnClickListener {
            val cmd = "pkg install -y git nodejs openssh 2>/dev/null; npm config set allow-git all; if [ ! -d ~/yt-uploader-bot ]; then git clone https://github.com/clouvydisini-cmd/yt-uploader.git ~/yt-uploader-tmp && mv ~/yt-uploader-tmp/bot ~/yt-uploader-bot && rm -rf ~/yt-uploader-tmp; fi; cd ~/yt-uploader-bot && curl -sL -o index.js https://raw.githubusercontent.com/clouvydisini-cmd/yt-uploader/main/bot/index.js && curl -sL -o package.json https://raw.githubusercontent.com/clouvydisini-cmd/yt-uploader/main/bot/package.json && npm install --allow-git=all && npm start"
            // Salin perintah ke clipboard supaya bisa ditempel manual.
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("bot", cmd))
            var ok = false
            // Metode 1: RunCommandService (Termux baru).
            try {
                val i1 = Intent().apply {
                    setClassName("com.termux", "com.termux.app.RunCommandService")
                    action = "com.termux.RUN_COMMAND"
                    putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                    putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", cmd))
                    putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                    putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                }
                startService(i1)
                ok = true
            } catch (_: Exception) {
            }
            // Metode 2: TermuxActivity dengan extra execute (Termux lama).
            if (!ok) {
                try {
                    val i2 = Intent().apply {
                        setClassName("com.termux", "com.termux.app.TermuxActivity")
                        putExtra("com.termux.execute", cmd)
                        putExtra("com.termux.execute_background", true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(i2)
                    ok = true
                } catch (_: Exception) {
                }
            }
            // Metode 3: buka aplikasi Termux saja.
            if (!ok) {
                try {
                    val pm = packageManager
                    val launch = pm.getLaunchIntentForPackage("com.termux")
                    if (launch != null) { startActivity(launch); ok = true }
                } catch (_: Exception) {
                }
            }
            if (ok) {
                toast("Perintah disalin. Tempel di Termux jika tidak otomatis jalan.")
                log("Perintah: $cmd (disalin ke clipboard)")
            } else {
                toast("Termux tidak terpasang")
                log("Termux tidak ditemukan. Pasang dari F-Droid.")
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://f-droid.org/packages/com.termux/")))
                } catch (_: Exception) {
                }
            }
        }

        copyPairingCodeButton.setOnClickListener {
            if (lastPairingCode.isBlank() || lastPairingCode == "-") {
                toast("Belum ada kode pairing")
                return@setOnClickListener
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("pairing", lastPairingCode))
            toast("Kode pairing disalin")
        }

        resetSessionButton.setOnClickListener {
            WaBotClient.setBotUrl(this, urlInput.text.toString())
            lifecycleScope.launch {
                log("Menghapus session...")
                val ok = withContext(Dispatchers.IO) { WaBotClient.resetSession(this@WaBotActivity) }
                if (ok) {
                    lastPairingCode = "-"
                    pairingCodeText.text = "Kode pairing: -"
                    log("Session dihapus. Coba minta kode lagi.")
                    toast("Session dihapus")
                } else {
                    log("Gagal hapus session")
                    toast("Gagal")
                }
            }
        }

        statusButton.setOnClickListener {
            WaBotClient.setBotUrl(this, urlInput.text.toString())
            lifecycleScope.launch {
                log("Cek status...")
                val res = withContext(Dispatchers.IO) { WaBotClient.status(this@WaBotActivity) }
                if (res == null) { log("Bot tidak terjangkau"); toast("Bot tidak terjangkau"); return@launch }
                val connected = res.optBoolean("connected", false)
                val code = res.optString("pairingCode", "-")
                lastPairingCode = if (code.isBlank()) "-" else code
                statusText.text = "Status: ${if (connected) "terhubung" else "belum terhubung"}"
                pairingCodeText.text = "Kode pairing: ${if (code.isBlank()) "-" else code}"
                log("Status: connected=$connected pairingCode=$code")
                renderTargets(res.optJSONArray("targets"))
            }
        }

        refreshTargetsButton.setOnClickListener { loadTargets() }
        addTargetButton.setOnClickListener {
            val raw = targetInput.text.toString().trim()
            if (raw.isBlank()) { toast("Link atau ID target wajib diisi"); return@setOnClickListener }
            WaBotClient.setBotUrl(this, urlInput.text.toString())
            lifecycleScope.launch {
                log("Resolve target...")
                val res = withContext(Dispatchers.IO) { WaBotClient.resolve(this@WaBotActivity, raw) }
                val id = res?.optString("id", "").orEmpty().trim().ifEmpty { raw }
                if (id.isBlank()) { log("Gagal resolve: ${res?.optString("error") ?: "tidak terhubung"}"); toast("Gagal"); return@launch }
                val name = res?.optString("name", "").orEmpty()
                log("Tambah target $id${if (name.isNotBlank()) " ($name)" else ""}")
                val list = withContext(Dispatchers.IO) { WaBotClient.addTarget(this@WaBotActivity, id) }
                renderTargetsList(list)
                targetInput.setText("")
                log("Target sekarang: ${list.size}")
                if (name.isNotBlank()) toast("Ditambahkan: $name")
            }
        }

        checkIdButton.setOnClickListener {
            val raw = targetInput.text.toString().trim()
            if (raw.isBlank()) { toast("Link atau ID wajib diisi"); return@setOnClickListener }
            WaBotClient.setBotUrl(this, urlInput.text.toString())
            lifecycleScope.launch {
                log("Cek ID...")
                val res = withContext(Dispatchers.IO) { WaBotClient.resolve(this@WaBotActivity, raw) }
                if (res == null || res.has("error")) {
                    val err = res?.optString("error") ?: "bot tidak terjangkau"
                    log("Gagal cek ID: $err")
                    toast(err)
                    return@launch
                }
                val id = res.optString("id", "-")
                val name = res.optString("name", "")
                val type = res.optString("type", "")
                lastResolvedId = id
                log("ID: $id${if (name.isNotBlank()) "  Nama: $name" else ""}  Tipe: $type")
                // Salin ID ke clipboard.
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("id", id))
                toast("ID disalin: $id")
            }
        }

        resolveChannelButton.setOnClickListener {
            val raw = channelIdInput.text.toString().trim()
            if (raw.isBlank()) { toast("Link atau ID saluran wajib diisi"); return@setOnClickListener }
            WaBotClient.setBotUrl(this, urlInput.text.toString())
            lifecycleScope.launch {
                log("Resolve saluran...")
                val res = withContext(Dispatchers.IO) { WaBotClient.resolve(this@WaBotActivity, raw) }
                if (res == null || res.has("error")) {
                    val err = res?.optString("error") ?: "bot tidak terjangkau"
                    log("Gagal resolve saluran: $err")
                    toast(err)
                    return@launch
                }
                val id = res.optString("id", "")
                val name = res.optString("name", "")
                if (id.isNotBlank()) channelIdInput.setText(id)
                if (name.isNotBlank()) channelNameInput.setText(name)
                log("Saluran: $id${if (name.isNotBlank()) " ($name)" else ""}")
                toast("ID saluran diisi")
            }
        }

        saveButton.setOnClickListener {
            val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean("wa_bot_enabled", enabledSwitch.isChecked)
                .putString("wa_bot_url", urlInput.text.toString().trim().ifEmpty { "http://127.0.0.1:3001" })
                .putString("wa_bot_template", templateInput.text.toString())
                .putString("wa_bot_delay", delayInput.text.toString().trim().ifEmpty { "5" })
                .putString("wa_bot_channel_id", channelIdInput.text.toString().trim())
                .putString("wa_bot_channel_name", channelNameInput.text.toString().trim())
                .apply()
            WaBotClient.setBotUrl(this, urlInput.text.toString())
            toast("Pengaturan disimpan")
            log("Pengaturan disimpan")
        }

        testButton.setOnClickListener {
            WaBotClient.setBotUrl(this, urlInput.text.toString())
            lifecycleScope.launch {
                log("Test kirim...")
                val ok = withContext(Dispatchers.IO) {
                    WaBotClient.send(this@WaBotActivity, "Test dari YT Uploader")
                }
                log(if (ok) "Test terkirim" else "Test gagal")
                toast(if (ok) "Terkirim" else "Gagal")
            }
        }

        loadTargets()
    }

    private fun loadTargets() {
        WaBotClient.setBotUrl(this, urlInput.text.toString())
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { WaBotClient.targets(this@WaBotActivity) }
            renderTargetsList(list)
            log("Target dimuat: ${list.size}")
        }
    }

    private fun renderTargets(arr: org.json.JSONArray?) {
        val list = mutableListOf<String>()
        if (arr != null) for (i in 0 until arr.length()) list.add(arr.getString(i))
        renderTargetsList(list)
    }

    private fun renderTargetsList(list: List<String>) {
        targetList.removeAllViews()
        val density = resources.displayMetrics.density
        for (id in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * density).toInt() }
            }
            row.addView(TextView(this).apply {
                text = id
                textSize = 13f
                setTextColor(getColor(R.color.text))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val btn = Button(this).apply {
                text = "Hapus"
                setOnClickListener {
                    WaBotClient.setBotUrl(this@WaBotActivity, urlInput.text.toString())
                    lifecycleScope.launch {
                        val newList = withContext(Dispatchers.IO) { WaBotClient.removeTarget(this@WaBotActivity, id) }
                        renderTargetsList(newList)
                        log("Hapus target $id")
                    }
                }
            }
            row.addView(btn)
            targetList.addView(row)
        }
        if (list.isEmpty()) {
            targetList.addView(TextView(this).apply {
                text = "Belum ada target."
                textSize = 12f
                setTextColor(getColor(R.color.text_muted))
            })
        }
    }

    private fun log(msg: String) {
        logText.text = "Log: $msg"
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}