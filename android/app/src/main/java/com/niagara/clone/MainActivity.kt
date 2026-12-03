package com.niagara.clone

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Minimal Niagara-style home screen:
 * live clock + date, alphabetical app list with circular icons,
 * and an A–Z rail that jumps the list to a letter.
 */
class MainActivity : Activity() {

    private lateinit var list: RecyclerView
    private lateinit var az: AzScroller
    private lateinit var bubble: TextView
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var adapter: AppAdapter

    private val apps = ArrayList<AppInfo>()
    private val hideBubble = Runnable { bubble.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Draw behind the status/navigation bars.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        )

        setContentView(R.layout.activity_main)

        list = findViewById(R.id.list)
        az = findViewById(R.id.az)
        bubble = findViewById(R.id.bubble)

        layoutManager = LinearLayoutManager(this)
        list.layoutManager = layoutManager
        adapter = AppAdapter(apps) { info -> launchApp(info) }
        list.adapter = adapter

        az.onLetter = { letter -> jumpTo(letter) }

        loadApps()
    }

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN, null)
                .addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(intent, 0)

            val tmp = ArrayList<AppInfo>()
            val self = packageName
            for (ri in resolved) {
                val pkg = ri.activityInfo.packageName
                if (pkg == self) continue
                val label = ri.loadLabel(pm).toString()
                tmp.add(AppInfo(label, pkg, ri.loadIcon(pm)))
            }
            tmp.sortBy { it.label.lowercase() }
            val letters = tmp.map { firstLetter(it.label) }.distinct()

            runOnUiThread {
                apps.clear()
                apps.addAll(tmp)
                adapter.notifyDataSetChanged()
                az.letters = letters
            }
        }.start()
    }

    private fun firstLetter(s: String): String {
        val c = s.trim().firstOrNull()?.uppercaseChar() ?: '#'
        return if (c.isLetter()) c.toString() else "#"
    }

    private fun jumpTo(letter: String) {
        val idx = apps.indexOfFirst { firstLetter(it.label) == letter }
        if (idx >= 0) {
            layoutManager.scrollToPositionWithOffset(idx, 0)
            bubble.text = letter
            bubble.visibility = View.VISIBLE
            bubble.removeCallbacks(hideBubble)
            bubble.postDelayed(hideBubble, 600)
        }
    }

    private fun launchApp(info: AppInfo) {
        try {
            val i = packageManager.getLaunchIntentForPackage(info.pkg)
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
            }
        } catch (_: Exception) {
            // App may have been uninstalled; ignore.
        }
    }

    /** Pressing Back should keep us on the home screen. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // no-op: stay on the launcher
    }
}
