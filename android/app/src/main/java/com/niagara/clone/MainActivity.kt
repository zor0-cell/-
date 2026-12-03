package com.niagara.clone

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Niagara-style launcher: favourites home + full app list, system wallpaper,
 * adjustable icon/text size and hosted Android app widgets.
 */
class MainActivity : Activity() {

    private enum class Mode { HOME, ALL }

    private companion object {
        const val HOST_ID = 2048
        const val REQ_PICK = 1
        const val REQ_CONFIGURE = 2
        const val DEF_ICON = 44
        const val DEF_TEXT = 17
    }

    private lateinit var list: RecyclerView
    private lateinit var az: AzScroller
    private lateinit var bubble: TextView
    private lateinit var hint: TextView
    private lateinit var fab: TextView
    private lateinit var widgetContainer: LinearLayout
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var adapter: AppAdapter
    private lateinit var prefs: SharedPreferences

    private lateinit var appWidgetManager: AppWidgetManager
    private lateinit var appWidgetHost: AppWidgetHost

    private val allApps = ArrayList<AppInfo>()
    private val favorites = ArrayList<String>()
    private val widgetIds = ArrayList<Int>()
    private var mode = Mode.HOME

    private val hideBubble = Runnable { bubble.visibility = View.GONE }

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
        loadWidgetIds()

        list = findViewById(R.id.list)
        az = findViewById(R.id.az)
        bubble = findViewById(R.id.bubble)
        hint = findViewById(R.id.hint)
        fab = findViewById(R.id.fab)
        widgetContainer = findViewById(R.id.widgetContainer)

        layoutManager = LinearLayoutManager(this)
        list.layoutManager = layoutManager
        adapter = AppAdapter(
            onClick = { info -> launchApp(info) },
            onLongClick = { info -> toggleFavorite(info) }
        )
        adapter.setSizes(
            prefs.getInt("iconSize", DEF_ICON),
            prefs.getInt("textSize", DEF_TEXT).toFloat()
        )
        list.adapter = adapter

        az.onLetter = { letter, y -> jumpTo(letter, y) }
        fab.setOnClickListener { toggleMode() }

        // Long-press on the clock or date opens settings.
        val openSettings = View.OnLongClickListener { showSettings(); true }
        findViewById<View>(R.id.clock).setOnLongClickListener(openSettings)
        findViewById<View>(R.id.date).setOnLongClickListener(openSettings)

        appWidgetManager = AppWidgetManager.getInstance(this)
        appWidgetHost = AppWidgetHost(this, HOST_ID)
        restoreWidgets()

        loadApps()
    }

    override fun onStart() {
        super.onStart()
        try { appWidgetHost.startListening() } catch (_: Exception) {}
    }

    override fun onStop() {
        super.onStop()
        try { appWidgetHost.stopListening() } catch (_: Exception) {}
    }

    // ---- apps ------------------------------------------------------------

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
                tmp.add(AppInfo(ri.loadLabel(pm).toString(), pkg, ri.loadIcon(pm)))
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
        // The A–Z rail is always visible and always lists every app, so you can
        // jump straight into the full list from the favourites home.
        az.letters = allApps.map { firstLetter(it.label) }.distinct()
        hint.visibility = if (mode == Mode.HOME && data.isEmpty()) View.VISIBLE else View.GONE
        widgetContainer.visibility = if (inAll || widgetIds.isEmpty()) View.GONE else View.VISIBLE
        fab.text = if (inAll) "⌂" else "☰"   // ⌂ / ☰
    }

    private fun toggleMode() {
        mode = if (mode == Mode.HOME) Mode.ALL else Mode.HOME
        layoutManager.scrollToPosition(0)
        render()
    }

    // ---- favourites ------------------------------------------------------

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

    private fun jumpTo(letter: String, railY: Float) {
        // Touching the alphabet from the home opens the full list at that letter.
        if (mode == Mode.HOME) {
            mode = Mode.ALL
            render()
        }
        val data = currentData()
        val idx = data.indexOfFirst { firstLetter(it.label) == letter }
        if (idx >= 0) layoutManager.scrollToPositionWithOffset(idx, 0)

        bubble.text = letter
        val half = 32 * resources.displayMetrics.density
        bubble.translationY = (az.y + railY - half).coerceAtLeast(0f)
        bubble.visibility = View.VISIBLE
        bubble.removeCallbacks(hideBubble)
        bubble.postDelayed(hideBubble, 650)
    }

    private fun launchApp(info: AppInfo) {
        try {
            packageManager.getLaunchIntentForPackage(info.pkg)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(it)
            }
        } catch (_: Exception) {}
    }

    // ---- settings --------------------------------------------------------

    private fun showSettings() {
        val v = layoutInflater.inflate(R.layout.dialog_settings, null)
        val seekIcon = v.findViewById<SeekBar>(R.id.seekIcon)
        val seekText = v.findViewById<SeekBar>(R.id.seekText)
        val curIcon = prefs.getInt("iconSize", DEF_ICON)
        val curText = prefs.getInt("textSize", DEF_TEXT)
        seekIcon.progress = (curIcon - 32).coerceIn(0, 32)      // 32..64 dp
        seekText.progress = (curText - 13).coerceIn(0, 7)       // 13..20 sp

        seekIcon.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, u: Boolean) {
                val size = 32 + p
                prefs.edit().putInt("iconSize", size).apply()
                adapter.setSizes(size, prefs.getInt("textSize", DEF_TEXT).toFloat())
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        seekText.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, u: Boolean) {
                val size = 13 + p
                prefs.edit().putInt("textSize", size).apply()
                adapter.setSizes(prefs.getInt("iconSize", DEF_ICON), size.toFloat())
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.settings)
            .setView(v)
            .setPositiveButton(R.string.done, null)
            .create()

        v.findViewById<Button>(R.id.btnWall).setOnClickListener {
            dialog.dismiss(); chooseWallpaper()
        }
        v.findViewById<Button>(R.id.btnWidget).setOnClickListener {
            dialog.dismiss(); pickWidget()
        }
        dialog.show()
    }

    private fun chooseWallpaper() {
        try {
            startActivity(
                Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), getString(R.string.choose_wallpaper))
            )
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть выбор обоев", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- widgets ---------------------------------------------------------

    private fun loadWidgetIds() {
        widgetIds.clear()
        val raw = prefs.getString("widgets", "") ?: ""
        if (raw.isNotEmpty()) raw.split(",").forEach { s -> s.trim().toIntOrNull()?.let { widgetIds.add(it) } }
    }

    private fun saveWidgetIds() {
        prefs.edit().putString("widgets", widgetIds.joinToString(",")).apply()
    }

    private fun restoreWidgets() {
        val ids = ArrayList(widgetIds)
        widgetIds.clear()
        for (id in ids) {
            if (appWidgetManager.getAppWidgetInfo(id) != null) addWidgetView(id, persist = false)
        }
        saveWidgetIds()
    }

    private fun pickWidget() {
        try {
            val id = appWidgetHost.allocateAppWidgetId()
            val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_PICK)
            intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            intent.putParcelableArrayListExtra(
                AppWidgetManager.EXTRA_CUSTOM_INFO, ArrayList<android.os.Parcelable>()
            )
            intent.putParcelableArrayListExtra(
                AppWidgetManager.EXTRA_CUSTOM_EXTRAS, ArrayList<android.os.Parcelable>()
            )
            startActivityForResult(intent, REQ_PICK)
        } catch (_: Exception) {
            Toast.makeText(this, "Виджеты недоступны на этом устройстве", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val id = data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1) ?: -1
        if (resultCode == RESULT_OK && id != -1) {
            when (requestCode) {
                REQ_PICK -> configureOrAdd(id)
                REQ_CONFIGURE -> addWidgetView(id, persist = true)
            }
        } else if (id != -1) {
            try { appWidgetHost.deleteAppWidgetId(id) } catch (_: Exception) {}
        }
    }

    private fun configureOrAdd(id: Int) {
        val info = appWidgetManager.getAppWidgetInfo(id)
        if (info?.configure != null) {
            try {
                appWidgetHost.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIGURE, null)
            } catch (_: Exception) {
                addWidgetView(id, persist = true)
            }
        } else {
            addWidgetView(id, persist = true)
        }
    }

    private fun addWidgetView(id: Int, persist: Boolean) {
        try {
            val info = appWidgetManager.getAppWidgetInfo(id) ?: return
            val hostView: AppWidgetHostView = appWidgetHost.createView(applicationContext, id, info)
            hostView.setAppWidget(id, info)
            val density = resources.displayMetrics.density
            var h = info.minHeight
            if (h <= 0) h = (90 * density).toInt()
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h)
            lp.bottomMargin = (8 * density).toInt()
            hostView.layoutParams = lp
            hostView.setOnLongClickListener { confirmRemoveWidget(id, hostView); true }
            widgetContainer.addView(hostView)
            if (!widgetIds.contains(id)) widgetIds.add(id)
            if (persist) saveWidgetIds()
            if (mode == Mode.HOME) widgetContainer.visibility = View.VISIBLE
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось добавить виджет", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmRemoveWidget(id: Int, view: View) {
        AlertDialog.Builder(this)
            .setMessage("Удалить виджет?")
            .setPositiveButton("Удалить") { _, _ ->
                widgetContainer.removeView(view)
                widgetIds.remove(id)
                saveWidgetIds()
                try { appWidgetHost.deleteAppWidgetId(id) } catch (_: Exception) {}
                if (widgetIds.isEmpty()) widgetContainer.visibility = View.GONE
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (mode == Mode.ALL) {
            mode = Mode.HOME
            layoutManager.scrollToPosition(0)
            render()
        }
    }
}
