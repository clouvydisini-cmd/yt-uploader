package com.gunx.ytuploader

import android.content.Context

object AccountPrefs {
    fun get(ctx: Context): android.content.SharedPreferences {
        val id = AccountManager.currentId(ctx)
        val name = if (id.isBlank()) "prefs" else AccountManager.prefsName(id)
        return ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
    }
}
