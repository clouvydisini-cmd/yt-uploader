package com.gunx.ytuploader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

class SettingsActivity : AppCompatActivity() {

    private lateinit var loginButton: Button
    private lateinit var logoutButton: Button
    private lateinit var googleSignInClient: GoogleSignInClient
    private var pendingRecoveryEmail: String = ""

    private val signInLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result -> handleSignInResult(result.data) }

    private val recoveryLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        if (pendingRecoveryEmail.isNotBlank()) {
            lifecycleScope.launch {
                try {
                    val token = withContext(Dispatchers.IO) {
                        GoogleAuthUtil.getToken(this@SettingsActivity, pendingRecoveryEmail, oauthScopes())
                    }
                    finishNativeLogin(pendingRecoveryEmail, token)
                } catch (e: Exception) {
                    loginStatus.text = "Login gagal: ${e.message.orEmpty()}"
                }
            }
            pendingRecoveryEmail = ""
        }
    }
    private lateinit var loginStatus: TextView
    private lateinit var loginShaInfo: TextView
    private lateinit var mfEmailInput: EditText
    private lateinit var mfPasswordInput: EditText
    private lateinit var mfAppIdInput: EditText
    private lateinit var mfSaveButton: Button
    private lateinit var apiTokenInput: EditText
    private lateinit var saveTokenButton: Button
    private lateinit var versionInfo: TextView
    private lateinit var checkUpdateButton: Button
    private lateinit var oauthClientIdInput: EditText
    private lateinit var getRefreshTokenButton: Button
    private lateinit var refreshTokenInput: EditText
    private lateinit var saveRefreshTokenButton: Button
    private lateinit var addonListUrlInput: EditText
    private lateinit var dlcBaseUrlInput: EditText
    private lateinit var snapFormatSpinner: Spinner
    private lateinit var dlcLangSpinner: Spinner
    private lateinit var dlcApiKeyInput: EditText
    private lateinit var addonSaveButton: Button
    private lateinit var themeToggleButton: Button
    private lateinit var waBotEnabled: androidx.appcompat.widget.SwitchCompat
    private lateinit var waBotUrlInput: EditText
    private lateinit var waBotTemplateInput: EditText
    private lateinit var waBotDelayInput: EditText
    private lateinit var waBotChannelIdInput: EditText
    private lateinit var waBotChannelNameInput: EditText
    private lateinit var waBotResolveChannelButton: Button
    private lateinit var waBotSaveButton: Button

    private var pendingTokenCallback: ((String) -> Unit)? = null

    private val authorizationLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            try {
                val authResult: AuthorizationResult = Identity.getAuthorizationClient(this)
                    .getAuthorizationResultFromIntent(result.data)
                val token = authResult.accessToken
                if (token == null) {
                    loginStatus.text = "Login gagal: token kosong"
                    pendingTokenCallback = null
                    return@registerForActivityResult
                }
                val callback = pendingTokenCallback
                pendingTokenCallback = null
                callback?.invoke(token)
            } catch (e: ApiException) {
                pendingTokenCallback = null
                loginStatus.text = "Login gagal: ${e.message}"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(com.google.android.gms.common.api.Scope("https://www.googleapis.com/auth/youtube.upload"),
                           com.google.android.gms.common.api.Scope("https://www.googleapis.com/auth/youtube.readonly"))
            .build()
        googleSignInClient = GoogleSignIn.getClient(this, gso)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        Sidebar.setup(this)

        loginButton = findViewById(R.id.loginButton)
        logoutButton = findViewById(R.id.logoutButton)
        loginStatus = findViewById(R.id.loginStatus)
        loginShaInfo = findViewById(R.id.loginShaInfo)
        loginShaInfo.text = "Jika login gagal UNREGISTERED_ON_API_CONSOLE: daftarkan SHA-1 DCF995C75043AC3683BABDD1841C3CEB1D46AA7E dan paket com.gunx.ytuploader di Google Cloud Console (OAuth Android)."
        mfEmailInput = findViewById(R.id.mfEmailInput)
        mfPasswordInput = findViewById(R.id.mfPasswordInput)
        mfAppIdInput = findViewById(R.id.mfAppIdInput)
        mfSaveButton = findViewById(R.id.mfSaveButton)
        apiTokenInput = findViewById(R.id.apiTokenInput)
        saveTokenButton = findViewById(R.id.saveTokenButton)
        versionInfo = findViewById(R.id.versionInfo)
        checkUpdateButton = findViewById(R.id.checkUpdateButton)
        oauthClientIdInput = findViewById(R.id.oauthClientIdInput)
        getRefreshTokenButton = findViewById(R.id.getRefreshTokenButton)
        refreshTokenInput = findViewById(R.id.refreshTokenInput)
        saveRefreshTokenButton = findViewById(R.id.saveRefreshTokenButton)
        addonListUrlInput = findViewById(R.id.addonListUrlInput)
        dlcBaseUrlInput = findViewById(R.id.dlcBaseUrlInput)
        snapFormatSpinner = findViewById(R.id.snapFormatSpinner)
        dlcLangSpinner = findViewById(R.id.dlcLangSpinner)
        dlcApiKeyInput = findViewById(R.id.dlcApiKeyInput)
        addonSaveButton = findViewById(R.id.addonSaveButton)
        themeToggleButton = findViewById(R.id.themeToggleButton)
        waBotEnabled = findViewById(R.id.waBotEnabled)
        waBotUrlInput = findViewById(R.id.waBotUrlInput)
        waBotTemplateInput = findViewById(R.id.waBotTemplateInput)
        waBotDelayInput = findViewById(R.id.waBotDelayInput)
        waBotChannelIdInput = findViewById(R.id.waBotChannelIdInput)
        waBotChannelNameInput = findViewById(R.id.waBotChannelNameInput)
        waBotResolveChannelButton = findViewById(R.id.waBotResolveChannelButton)
        waBotSaveButton = findViewById(R.id.waBotSaveButton)

        val formatLabels = SnapAnyApi.SUPPORTED_FORMATS.map { SnapAnyApi.formatLabel(it) }
        snapFormatSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            formatLabels
        )
        dlcLangSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            MineIdClient.LANGUAGES.map { "${it.label} (${it.code})" }
        )

        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        mfEmailInput.setText(prefs.getString("mf_email", "").orEmpty())
        mfPasswordInput.setText(prefs.getString("mf_password", "").orEmpty())
        mfAppIdInput.setText(prefs.getString("mf_app_id", "42511").orEmpty())
        apiTokenInput.setText(prefs.getString("safelink_api_token", "").orEmpty())
        oauthClientIdInput.setText(prefs.getString("oauth_client_id", "").orEmpty())
        refreshTokenInput.setText(AccountPrefs.get(this).getString("yt_refresh_token", "").orEmpty())
        addonListUrlInput.setText(prefs.getString("addon_list_url", "").orEmpty())
        dlcBaseUrlInput.setText(
            MineIdClient.normalizeBaseUrl(prefs.getString("addon_dlc_base_url", ""))
        )
        dlcApiKeyInput.setText(prefs.getString("addon_dlc_api_key", "").orEmpty())

        waBotEnabled.isChecked = prefs.getBoolean("wa_bot_enabled", false)
        waBotUrlInput.setText(prefs.getString("wa_bot_url", "http://127.0.0.1:3001").orEmpty())
        waBotTemplateInput.setText(prefs.getString("wa_bot_template", "Link Download : {link}").orEmpty())
        waBotDelayInput.setText(prefs.getString("wa_bot_delay", "5").orEmpty())
        waBotChannelIdInput.setText(prefs.getString("wa_bot_channel_id", "").orEmpty())
        waBotChannelNameInput.setText(prefs.getString("wa_bot_channel_name", "").orEmpty())

        val savedLang = MineIdClient.normalizeLang(prefs.getString("addon_dlc_lang", ""))
        dlcLangSpinner.setSelection(
            MineIdClient.LANGUAGES.indexOfFirst { it.code == savedLang }.coerceAtLeast(0)
        )
        // Simpan bahasa katalog langsung saat dipilih.
        dlcLangSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selected = MineIdClient.LANGUAGES.getOrNull(position)?.code ?: MineIdClient.DEFAULT_LANG
                getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
                    .putString("addon_dlc_lang", selected).apply()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        val savedFormat = SnapAnyApi.normalizeFormat(prefs.getString("snapany_format", "best"))
        val formatIndex = SnapAnyApi.SUPPORTED_FORMATS.indexOf(savedFormat).coerceAtLeast(0)
        snapFormatSpinner.setSelection(formatIndex)
        // Simpan resolusi langsung saat dipilih supaya tidak lupa menekan tombol simpan.
        snapFormatSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selected = SnapAnyApi.SUPPORTED_FORMATS.getOrElse(position) { "best" }
                getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
                    .putString("snapany_format", selected).apply()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        versionInfo.text = "Versi app: ${packageManager.getPackageInfo(packageName, 0).versionName}"

        val accountPrefs = AccountPrefs.get(this)
        val token = accountPrefs.getString("yt_access_token", "").orEmpty()
        val account = AccountManager.currentAccount(this)
        loginStatus.text = if (token.isNotEmpty()) {
            "Sudah login: ${account?.title ?: "YouTube"}"
        } else "Belum login"

        loginButton.setOnClickListener {
            loginStatus.text = "Memilih akun Google..."
            googleSignInClient.signOut().addOnCompleteListener {
                signInLauncher.launch(googleSignInClient.signInIntent)
            }
        }
        logoutButton.setOnClickListener {
            AccountManager.logoutCurrent(this)
            loginStatus.text = "Belum login"
            Toast.makeText(this, "Logout berhasil", Toast.LENGTH_SHORT).show()
        }
        mfSaveButton.setOnClickListener { saveMf() }
        saveTokenButton.setOnClickListener { saveSafelinkToken() }
        checkUpdateButton.setOnClickListener {
            lifecycleScope.launch { AutoUpdater.check(this@SettingsActivity, manual = true) }
        }
        getRefreshTokenButton.setOnClickListener { startRefreshTokenFlow() }
        saveRefreshTokenButton.setOnClickListener { saveRefreshToken() }
        addonSaveButton.setOnClickListener { saveAddonConfig() }
        waBotSaveButton.setOnClickListener { saveWaBotConfig() }
        waBotResolveChannelButton.setOnClickListener {
            val raw = waBotChannelIdInput.text.toString().trim()
            if (raw.isBlank()) { Toast.makeText(this, "Tempel link atau ID saluran", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            WaBotClient.setBotUrl(this, waBotUrlInput.text.toString())
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) { WaBotClient.resolve(this@SettingsActivity, raw) }
                if (res == null || res.has("error")) {
                    val err = res?.optString("error") ?: "bot tidak terjangkau"
                    Toast.makeText(this@SettingsActivity, err, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val id = res.optString("id", "")
                val name = res.optString("name", "")
                if (id.isNotBlank()) waBotChannelIdInput.setText(id)
                if (name.isNotBlank()) waBotChannelNameInput.setText(name)
                Toast.makeText(this@SettingsActivity, "ID saluran diisi: $id", Toast.LENGTH_SHORT).show()
            }
        }
        themeToggleButton.setOnClickListener {
            val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
            val now = prefs.getBoolean("dark_mode", false)
            prefs.edit().putBoolean("dark_mode", !now).apply()
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                if (!now) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            )
            recreate()
        }
    }

    override fun onResume() {
        super.onResume()
        AutoUpdater.resumePendingInstall(this)
        refreshLoginStatus()
    }

    private fun refreshLoginStatus() {
        val token = AccountPrefs.get(this).getString("yt_access_token", "").orEmpty()
        val account = AccountManager.currentAccount(this)
        loginStatus.text = if (token.isNotEmpty()) {
            "Sudah login: ${account?.title ?: "YouTube"}"
        } else "Belum login"
    }


    private fun oauthScopes(): String =
        "oauth2:https://www.googleapis.com/auth/youtube.upload https://www.googleapis.com/auth/youtube.readonly"

    private fun handleSignInResult(data: android.content.Intent?) {
        val task = GoogleSignIn.getSignedInAccountFromIntent(data)
        try {
            val account = task.getResult(ApiException::class.java)
            val email = account.email.orEmpty()
            if (email.isBlank()) {
                loginStatus.text = "Login gagal: email kosong"
                return
            }
            loginStatus.text = "Mengambil token untuk $email..."
            lifecycleScope.launch {
                try {
                    val token = withContext(Dispatchers.IO) {
                        GoogleAuthUtil.getToken(this@SettingsActivity, email, oauthScopes())
                    }
                    finishNativeLogin(email, token, account.displayName.orEmpty(), account.photoUrl?.toString().orEmpty())
                } catch (e: UserRecoverableAuthException) {
                    pendingRecoveryEmail = email
                    val recoveryIntent = e.intent
                    if (recoveryIntent != null) recoveryLauncher.launch(recoveryIntent)
                    else loginStatus.text = "Login gagal: butuh izin tambahan"
                } catch (e: Exception) {
                    loginStatus.text = "Login gagal: ${e.message.orEmpty()}"
                    AppLog.log("LOGIN", "getToken error: ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
                }
            }
        } catch (e: ApiException) {
            loginStatus.text = "Login gagal: ${e.message.orEmpty()}"
        }
    }

    private fun finishNativeLogin(email: String, token: String, displayName: String = "", photoUrl: String = "") {
        lifecycleScope.launch {
            val (channelId, channelTitle, thumb) = withContext(Dispatchers.IO) {
                fetchYouTubeChannel(token)
            }
            val id = channelId.ifBlank { email }
            val title = channelTitle.ifBlank { displayName.ifBlank { email } }
            val finalThumb = thumb.ifBlank { photoUrl }
            AccountManager.setCurrentAccount(this@SettingsActivity, id, title, email, finalThumb)
            TokenManager.saveAccessToken(this@SettingsActivity, token)
            AccountPrefs.get(this@SettingsActivity).edit().putString("yt_account_email", email).apply()
            refreshLoginStatus()
            Toast.makeText(this@SettingsActivity, "Login berhasil: $title", Toast.LENGTH_SHORT).show()
        }
    }

    private fun doGoogleLogin() {
        loginStatus.text = "Meminta izin upload ke YouTube..."
        requestToken { token ->
            lifecycleScope.launch {
                val (channelId, channelTitle, thumb) = withContext(Dispatchers.IO) {
                    fetchYouTubeChannel(token)
                }
                val id = channelId.ifBlank { "yt_${System.currentTimeMillis()}" }
                val title = channelTitle.ifBlank { "YouTube" }
                AccountManager.setCurrentAccount(this@SettingsActivity, id, title, "", thumb)
                TokenManager.saveAccessToken(this@SettingsActivity, token)
                loginStatus.text = "Sudah login: $title"
                Toast.makeText(this@SettingsActivity, "Login berhasil: $title", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun fetchYouTubeChannel(token: String): Triple<String, String, String> {
        return try {
            val client = okhttp3.OkHttpClient()
            val req = okhttp3.Request.Builder()
                .url("https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true")
                .header("Authorization", "Bearer $token")
                .build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = org.json.JSONObject(text)
                val item = json.optJSONArray("items")?.optJSONObject(0)
                val id = item?.optString("id").orEmpty()
                val title = item?.optJSONObject("snippet")?.optString("title").orEmpty()
                val thumb = item?.optJSONObject("snippet")?.optJSONObject("thumbnails")
                    ?.optJSONObject("default")?.optString("url").orEmpty()
                Triple(id, title, thumb)
            }
        } catch (e: Exception) {
            AppLog.log("LOGIN", "Gagal ambil channel: ${e.message.orEmpty()}")
            Triple("", "", "")
        }
    }

    private val defaultOAuthClientId = "478683413695-f49nrhq4ef8dhaingnjp6q7calhiviom.apps.googleusercontent.com"

    private fun startRefreshTokenFlow() {
        var clientId = oauthClientIdInput.text.toString().trim()
        if (clientId.isEmpty()) {
            clientId = defaultOAuthClientId
            oauthClientIdInput.setText(clientId)
        }
        getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
            .putString("oauth_client_id", clientId).apply()

        val verifierBytes = ByteArray(32)
        SecureRandom().nextBytes(verifierBytes)
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(verifierBytes)
        val challengeBytes = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(challengeBytes)

        getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
            .putString("pkce_verifier", verifier).apply()

        val scope = "https://www.googleapis.com/auth/youtube.upload https://www.googleapis.com/auth/youtube.readonly"
        val url = "https://accounts.google.com/o/oauth2/v2/auth" +
            "?client_id=${Uri.encode(clientId)}" +
            "&redirect_uri=${Uri.encode("com.gunx.ytuploader://oauth2redirect")}" +
            "&response_type=code" +
            "&scope=${Uri.encode(scope)}" +
            "&code_challenge=${Uri.encode(challenge)}" +
            "&code_challenge_method=S256" +
            "&access_type=offline" +
            "&prompt=select_account%20consent"
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    private fun saveRefreshToken() {
        val rt = refreshTokenInput.text.toString().trim()
        AccountPrefs.get(this).edit()
            .putString("yt_refresh_token", rt).apply()
        Toast.makeText(this, "Refresh token disimpan", Toast.LENGTH_SHORT).show()
    }

    private fun saveMf() {
        val email = mfEmailInput.text.toString().trim()
        val password = mfPasswordInput.text.toString()
        val appId = mfAppIdInput.text.toString().trim().ifEmpty { "42511" }
        getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
            .putString("mf_email", email)
            .putString("mf_password", password)
            .putString("mf_app_id", appId)
            .apply()
        Toast.makeText(this, "Akun MediaFire disimpan", Toast.LENGTH_SHORT).show()
    }

    private fun saveAddonConfig() {
        val selectedFormat = SnapAnyApi.SUPPORTED_FORMATS.getOrElse(
            snapFormatSpinner.selectedItemPosition
        ) { "best" }
        val dlcBase = MineIdClient.normalizeBaseUrl(dlcBaseUrlInput.text.toString())
        dlcBaseUrlInput.setText(dlcBase)
        val selectedLang = MineIdClient.LANGUAGES.getOrNull(dlcLangSpinner.selectedItemPosition)?.code
            ?: MineIdClient.DEFAULT_LANG

        getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
            .putString("addon_list_url", addonListUrlInput.text.toString().trim())
            .putString("addon_dlc_base_url", dlcBase)
            .putString("snapany_format", selectedFormat)
            .putString("addon_dlc_api_key", dlcApiKeyInput.text.toString().trim())
            .putString("addon_dlc_lang", selectedLang)
            .apply()
        Toast.makeText(this, "Konfigurasi MineID & downloader disimpan", Toast.LENGTH_SHORT).show()
    }

    private fun saveWaBotConfig() {
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("wa_bot_enabled", waBotEnabled.isChecked)
            .putString("wa_bot_url", waBotUrlInput.text.toString().trim().ifEmpty { "http://127.0.0.1:3001" })
            .putString("wa_bot_template", waBotTemplateInput.text.toString())
            .putString("wa_bot_delay", waBotDelayInput.text.toString().trim().ifEmpty { "5" })
            .putString("wa_bot_channel_id", waBotChannelIdInput.text.toString().trim())
            .putString("wa_bot_channel_name", waBotChannelNameInput.text.toString().trim())
            .apply()
        Toast.makeText(this, "Pengaturan bot WhatsApp disimpan", Toast.LENGTH_SHORT).show()
    }

    private fun saveSafelinkToken() {
        val token = apiTokenInput.text.toString().trim()
        getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
            .putString("safelink_api_token", token).apply()
        Toast.makeText(this, "Token Safelinku disimpan", Toast.LENGTH_SHORT).show()
    }

    private fun requestToken(onToken: (String) -> Unit) {
        val scopes = listOf(
            Scope("https://www.googleapis.com/auth/youtube.upload"),
            Scope("https://www.googleapis.com/auth/youtube.readonly")
        )
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(scopes)
            .build()

        Identity.getAuthorizationClient(this).authorize(request)
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    pendingTokenCallback = onToken
                    val pendingIntent = result.pendingIntent
                    if (pendingIntent == null) {
                        pendingTokenCallback = null
                        loginStatus.text = "Login gagal: tidak ada layar izin"
                    } else {
                        authorizationLauncher.launch(
                            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                        )
                    }
                } else {
                    val token = result.accessToken
                    if (token == null) {
                        loginStatus.text = "Login gagal: token kosong"
                    } else {
                        onToken(token)
                    }
                }
            }
            .addOnFailureListener { e ->
                loginStatus.text = "Login gagal: ${e.message}"
            }
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean = true
}
