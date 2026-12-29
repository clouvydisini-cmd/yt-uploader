package com.gunx.ytuploader

import android.content.Intent
import android.view.Gravity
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
        toolbar.setNavigationIcon(android.R.drawable.ic_menu_sort_by_size)
        toolbar.setNavigationOnClickListener { drawer.openDrawer(GravityCompat.START) }
        nav.setNavigationItemSelectedListener { item ->
            when (item.itemId) {
                R.id.action_settings -> activity.startActivity(Intent(activity, SettingsActivity::class.java))
                R.id.action_log -> activity.startActivity(Intent(activity, LogActivity::class.java))
                R.id.action_queue -> activity.startActivity(Intent(activity, QueueActivity::class.java))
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
