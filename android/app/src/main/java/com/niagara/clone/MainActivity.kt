package com.niagara.clone

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Niagara-style home screen.
 *
 * HOME mode shows only the user's pinned (favourite) apps, like the real
 * launcher's home. The round button opens ALL mode: the full alphabetical
 * list with the A–Z rail. Long-press any app to pin/unpin it.
 */
class MainActivity : Activity() {

    private enum class Mode { HOME, ALL }

    private lateinit var list: RecyclerView
    private lateinit var az: AzScroller
    private lateinit var bubble: TextView
    private lateinit var hint: TextView
    private lateinit var fab: TextView
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var adapter: AppAdapter
    private lateinit var prefs: SharedPreferences

    private val allApps = ArrayList<AppInfo>()
    private val favorites = ArrayList<String>()   // package names, in order
    private var mode = Mode.HOME

    private val hideBubble = Runnable { bubble.visibility = View.GONE }

    // Sensible first-run pins, matched by package name if installed.
    private val seedPackages = listOf(
        "com.instagram.android",
        "org.telegram.messenger", "org.telegram.messenger.web",
        "com.android.chrome",
        "com.google.android.dialer", "com.android.dialer",
        "com.samsung.android.dialer", "com.android.server.telecom",
        "com.anthropic.claude",
        "com.whatsapp",
        "com.google.android.gm",
        "com.google.android.apps.maps",
        "com.android.vending"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences("niagara", MODE_PRIVATE)
        loadFavorites()

        list = findViewById(R.id.list)
        az = findViewById(R.id.az)
        bubble = findViewById(R.id.bubble)
        hint = findViewById(R.id.hint)
        fab = findViewById(R.id.fab)

        layoutManager = LinearLayoutManager(this)
        list.layoutManager = layoutManager
        adapter = AppAdapter(
            onClick = { info -> launchApp(info) },
            onLongClick = { info -> toggleFavorite(info) }
        )
        list.adapter = adapter

        az.onLetter = { letter -> jumpTo(letter) }
        fab.setOnClickListener { toggleMode() }

        loadApps()
    }

    // ---- data ------------------------------------------------------------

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

            runOnUiThread {
                allApps.clear()
                allApps.addAll(tmp)
                seedFavoritesIfFirstRun()
                render()
            }
        }.start()
    }

    private fun seedFavoritesIfFirstRun() {
        if (prefs.getBoolean("seeded", false)) return
        val picked = ArrayList<String>()
        for (p in seedPackages) {
            if (picked.size >= 8) break
            if (allApps.any { it.pkg == p } && !picked.contains(p)) picked.add(p)
        }
        favorites.clear()
        favorites.addAll(picked)
        prefs.edit().putBoolean("seeded", true).apply()
        saveFavorites()
    }

    private fun loadFavorites() {
        favorites.clear()
        val raw = prefs.getString("fav", "") ?: ""
        if (raw.isNotEmpty()) favorites.addAll(raw.split("\n").filter { it.isNotBlank() })
    }

    private fun saveFavorites() {
        prefs.edit().putString("fav", favorites.joinToString("\n")).apply()
    }

    // ---- rendering -------------------------------------------------------

    private fun currentData(): List<AppInfo> =
        if (mode == Mode.HOME) favorites.mapNotNull { p -> allApps.firstOrNull { it.pkg == p } }
        else allApps

    private fun render() {
        val data = currentData()
        val inAll = mode == Mode.ALL
        adapter.submit(data, favorites.toSet(), showStars = inAll)
        az.visibility = if (inAll) View.VISIBLE else View.GONE
        if (inAll) az.letters = data.map { firstLetter(it.label) }.distinct()
        hint.visibility = if (mode == Mode.HOME && data.isEmpty()) View.VISIBLE else View.GONE
        fab.text = if (inAll) "⌂" else "☰"   // ⌂ home  /  ☰ all apps
    }

    private fun toggleMode() {
        mode = if (mode == Mode.HOME) Mode.ALL else Mode.HOME
        layoutManager.scrollToPosition(0)
        render()
    }

    // ---- actions ---------------------------------------------------------

    private fun toggleFavorite(info: AppInfo) {
        val nowPinned: Boolean
        if (favorites.contains(info.pkg)) {
            favorites.remove(info.pkg); nowPinned = false
        } else {
            favorites.add(info.pkg); nowPinned = true
        }
        saveFavorites()
        render()
        Toast.makeText(
            this,
            (if (nowPinned) "Закреплено: " else "Откреплено: ") + info.label,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun firstLetter(s: String): String {
        val c = s.trim().firstOrNull()?.uppercaseChar() ?: '#'
        return if (c.isLetter()) c.toString() else "#"
    }

    private fun jumpTo(letter: String) {
        val data = currentData()
        val idx = data.indexOfFirst { firstLetter(it.label) == letter }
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
        }
    }

    /** Back returns to the home (favourites) view, or stays put. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (mode == Mode.ALL) {
            mode = Mode.HOME
            layoutManager.scrollToPosition(0)
            render()
        }
        // On HOME: do nothing, stay on the launcher.
    }
}
