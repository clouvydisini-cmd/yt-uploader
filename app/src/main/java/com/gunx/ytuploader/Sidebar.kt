package com.gunx.ytuploader

import android.content.Intent
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.navigation.NavigationView

object Sidebar {
    fun setup(activity: AppCompatActivity) {
        val toolbar = activity.findViewById<Toolbar>(R.id.toolbar)
        val drawer = activity.findViewById<DrawerLayout>(R.id.drawerLayout) ?: return
        val nav = activity.findViewById<NavigationView>(R.id.sideNav) ?: return
        toolbar.setNavigationIcon(R.drawable.ic_menu)
        toolbar.setNavigationOnClickListener { drawer.openDrawer(GravityCompat.START) }
        nav.itemIconTintList = androidx.core.content.ContextCompat.getColorStateList(activity, R.color.side_menu_colors)
        nav.itemTextColor = androidx.core.content.ContextCompat.getColorStateList(activity, R.color.side_menu_colors)
        if (nav.headerCount == 0) {
            val density = activity.resources.displayMetrics.density
            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM or Gravity.START
                setBackgroundResource(R.drawable.bg_toolbar)
                val pad = (20 * density).toInt()
                setPadding(pad, (36 * density).toInt(), pad, (20 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (148 * density).toInt()
                )
            }
            header.addView(TextView(activity).apply {
                text = "YT Uploader"
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFFFFFFFF.toInt())
            })
            header.addView(TextView(activity).apply {
                text = "Upload otomatis & downloader YouTube"
                textSize = 12f
                setTextColor(activity.getColor(R.color.hero_text_soft))
                setPadding(0, (4 * density).toInt(), 0, 0)
            })
            nav.addHeaderView(header)
        }
        nav.setNavigationItemSelectedListener { item ->
            when (item.itemId) {
                R.id.action_settings -> activity.startActivity(Intent(activity, SettingsActivity::class.java))
                R.id.action_log -> activity.startActivity(Intent(activity, LogActivity::class.java))
                R.id.action_wa_bot -> activity.startActivity(Intent(activity, WaBotActivity::class.java))
                R.id.action_logout -> {
                    AccountManager.logoutCurrent(activity)
                    Toast.makeText(activity, "Logout akun YouTube berhasil", Toast.LENGTH_SHORT).show()
                }
            }
            drawer.closeDrawer(GravityCompat.START)
            true
        }
    }
}
