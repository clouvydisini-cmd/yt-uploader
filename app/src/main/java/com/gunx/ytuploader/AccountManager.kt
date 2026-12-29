package com.gunx.ytuploader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object AccountManager {

    private const val META = "app_meta"
    private const val KEY_CURRENT = "current_account_id"
    private const val KEY_ACCOUNTS = "accounts_json"
    private const val LEGACY = "prefs"

    data class Account(
        val id: String,
        val title: String,
        val email: String = "",
        val thumbnail: String = ""
    )

    fun metaPrefs(ctx: Context) = ctx.getSharedPreferences(META, Context.MODE_PRIVATE)

    fun currentId(ctx: Context): String = metaPrefs(ctx).getString(KEY_CURRENT, "").orEmpty()

    fun prefsName(id: String): String = "acct_${id.replace(Regex("[^A-Za-z0-9_-]"), "_")}"

    fun accountPrefs(ctx: Context, id: String): android.content.SharedPreferences =
        ctx.getSharedPreferences(prefsName(id), Context.MODE_PRIVATE)

    fun currentAccount(ctx: Context): Account? {
        val id = currentId(ctx)
        if (id.isBlank()) return null
        return listAccounts(ctx).firstOrNull { it.id == id }
            ?: Account(id, id)
    }

    fun listAccounts(ctx: Context): List<Account> {
        val raw = metaPrefs(ctx).getString(KEY_ACCOUNTS, "[]").orEmpty()
        val list = mutableListOf<Account>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(Account(
                    id = o.optString("id"),
                    title = o.optString("title").ifBlank { o.optString("id") },
                    email = o.optString("email"),
                    thumbnail = o.optString("thumbnail")
                ))
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun saveAccounts(ctx: Context, list: List<Account>) {
        val arr = JSONArray()
        for (a in list) {
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("title", a.title)
                put("email", a.email)
                put("thumbnail", a.thumbnail)
            })
        }
        metaPrefs(ctx).edit().putString(KEY_ACCOUNTS, arr.toString()).apply()
    }

    fun setCurrentAccount(ctx: Context, id: String, title: String, email: String = "", thumbnail: String = "") {
        if (id.isBlank()) return
        // Migrasi data lama (akun tunggal) ke akun baru hanya SATU KALI, agar akun
        // berikutnya tidak mewarisi riwayat/kuota/hitungan upload akun sebelumnya.
        val meta = metaPrefs(ctx)
        val alreadyMigrated = meta.getBoolean("legacy_migrated", false)
        val acct = accountPrefs(ctx, id)
        if (!alreadyMigrated && !acct.contains("yt_access_token") && !acct.contains("yt_refresh_token") && !acct.contains("upload_history")) {
            val legacy = ctx.getSharedPreferences(LEGACY, Context.MODE_PRIVATE)
            val edit = acct.edit()
            for ((k, v) in legacy.all) {
                // Hanya migrasikan data per-akun; konfigurasi global tetap di prefs "prefs".
                if (k.startsWith("uploads_") || k == "upload_history" || k == "upload_queue") {
                    // jangan salin hitungan/riwayat/antrean lama ke akun baru
                } else {
                    when (v) {
                        is String -> edit.putString(k, v)
                        is Int -> edit.putInt(k, v)
                        is Long -> edit.putLong(k, v)
                        is Float -> edit.putFloat(k, v)
                        is Boolean -> edit.putBoolean(k, v)
                        is Set<*> -> @Suppress("UNCHECKED_CAST") edit.putStringSet(k, v as Set<String>)
                    }
                }
            }
            edit.apply()
            // Hapus token/riwayat/antrean/hitungan dari legacy agar tidak dipakai ulang.
            val le = ctx.getSharedPreferences(LEGACY, Context.MODE_PRIVATE).edit()
            le.remove("yt_access_token").remove("yt_token_time").remove("yt_refresh_token")
                .remove("upload_history").remove("upload_queue")
            for (k in ctx.getSharedPreferences(LEGACY, Context.MODE_PRIVATE).all.keys.toList()) {
                if (k.startsWith("uploads_")) le.remove(k)
            }
            le.apply()
            meta.edit().putBoolean("legacy_migrated", true).apply()
        }

        val accounts = listAccounts(ctx).toMutableList()
        val idx = accounts.indexOfFirst { it.id == id }
        val acc = Account(id, title.ifBlank { id }, email, thumbnail)
        if (idx >= 0) accounts[idx] = acc else accounts.add(acc)
        saveAccounts(ctx, accounts)

        metaPrefs(ctx).edit().putString(KEY_CURRENT, id).apply()
    }

    fun logoutCurrent(ctx: Context) {
        val id = currentId(ctx)
        if (id.isNotBlank()) {
            accountPrefs(ctx, id).edit()
                .remove("yt_access_token").remove("yt_token_time").remove("yt_refresh_token")
                .apply()
        }
        metaPrefs(ctx).edit().remove(KEY_CURRENT).apply()
    }

    fun switchAccount(ctx: Context, id: String) {
        if (listAccounts(ctx).any { it.id == id }) {
            metaPrefs(ctx).edit().putString(KEY_CURRENT, id).apply()
        }
    }

    fun removeAccount(ctx: Context, id: String) {
        val accounts = listAccounts(ctx).filter { it.id != id }
        saveAccounts(ctx, accounts)
        if (currentId(ctx) == id) metaPrefs(ctx).edit().remove(KEY_CURRENT).apply()
        // Clear that account's prefs.
        accountPrefs(ctx, id).edit().clear().apply()
    }
}
