package com.niagara.clone

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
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

    private enum class Mode { HOME, ALL, SEARCH }

    private companion object {
        const val HOST_ID = 2048
        const val REQ_PICK = 1
        const val REQ_CONFIGURE = 2
        const val DEF_ICON = 44
        const val DEF_TEXT = 17
        const val STAR = "★"
    }

    private lateinit var list: RecyclerView
    private lateinit var az: AzScroller
    private lateinit var bubble: TextView
    private lateinit var hint: TextView
    private lateinit var gear: TextView
    private lateinit var settingsPanel: View
    private lateinit var widgetContainer: LinearLayout
    private lateinit var searchBar: View
    private lateinit var searchInput: EditText
    private lateinit var searchMenu: TextView
    private lateinit var calcRow: TextView
    private lateinit var clock: TextView
    private lateinit var dateView: TextView
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var adapter: AppAdapter
    private lateinit var prefs: SharedPreferences
    private lateinit var gesture: GestureDetector

    private lateinit var appWidgetManager: AppWidgetManager
    private lateinit var appWidgetHost: AppWidgetHost

    private val allApps = ArrayList<AppInfo>()
    private val favorites = ArrayList<String>()
    private val widgetIds = ArrayList<Int>()
    private var mode = Mode.HOME
    private var query = ""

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
        gear = findViewById(R.id.gear)
        settingsPanel = findViewById(R.id.settingsPanel)
        widgetContainer = findViewById(R.id.widgetContainer)
        searchBar = findViewById(R.id.searchBar)
        searchInput = findViewById(R.id.searchInput)
        searchMenu = findViewById(R.id.searchMenu)
        calcRow = findViewById(R.id.calcRow)
        clock = findViewById(R.id.clock)
        dateView = findViewById(R.id.date)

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
        gear.setOnClickListener { openSettings() }
        setupSettings()
        setupSearch()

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

    private fun currentData(): List<AppInfo> = when (mode) {
        Mode.HOME -> favorites.mapNotNull { p -> allApps.firstOrNull { it.pkg == p } }
        Mode.ALL -> allApps
        Mode.SEARCH -> {
            val q = query.trim().lowercase()
            if (q.isEmpty()) allApps else allApps.filter { it.label.lowercase().contains(q) }
        }
    }

    private fun render() {
        val data = currentData()
        val inAll = mode == Mode.ALL
        val inSearch = mode == Mode.SEARCH
        adapter.submit(data, favorites.toSet(), showStars = inAll || inSearch)
        // The rail starts with ★ (your pinned favourites) and then the alphabet,
        // so you can jump back to the home or into the full list at any letter.
        az.letters = listOf(STAR) + allApps.map { firstLetter(it.label) }.distinct()
        az.visibility = if (inSearch) View.GONE else View.VISIBLE
        searchBar.visibility = if (inSearch) View.VISIBLE else View.GONE
        clock.visibility = if (inSearch) View.GONE else View.VISIBLE
        dateView.visibility = if (inSearch) View.GONE else View.VISIBLE
        gear.visibility = if (inSearch) View.GONE else View.VISIBLE
        hint.visibility = if (mode == Mode.HOME && data.isEmpty()) View.VISIBLE else View.GONE
        widgetContainer.visibility =
            if (inAll || inSearch || widgetIds.isEmpty()) View.GONE else View.VISIBLE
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
        // ★ is the favourites shortcut — it takes you back to the home.
        if (letter == STAR) {
            if (mode != Mode.HOME) {
                mode = Mode.HOME
                layoutManager.scrollToPosition(0)
                render()
            }
            showBubble(STAR, railY)
            return
        }
        // Touching the alphabet from the home opens the full list at that letter.
        if (mode == Mode.HOME) {
            mode = Mode.ALL
            render()
        }
        val data = currentData()
        val idx = data.indexOfFirst { firstLetter(it.label) == letter }
        if (idx >= 0) layoutManager.scrollToPositionWithOffset(idx, 0)
        showBubble(letter, railY)
    }

    private fun showBubble(text: String, railY: Float) {
        bubble.text = text
        val half = 32 * resources.displayMetrics.density
        bubble.translationY = (az.y + railY - half).coerceAtLeast(0f)
        bubble.visibility = View.VISIBLE
        bubble.removeCallbacks(hideBubble)
        bubble.postDelayed(hideBubble, 650)
    }

    private fun launchApp(info: AppInfo) {
        if (mode == Mode.SEARCH) hideKeyboard()
        try {
            packageManager.getLaunchIntentForPackage(info.pkg)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(it)
            }
        } catch (_: Exception) {}
    }

    // ---- settings --------------------------------------------------------

    private fun setupSettings() {
        val seekIcon = findViewById<SeekBar>(R.id.seekIcon)
        val seekText = findViewById<SeekBar>(R.id.seekText)
        seekIcon.progress = (prefs.getInt("iconSize", DEF_ICON) - 32).coerceIn(0, 32)
        seekText.progress = (prefs.getInt("textSize", DEF_TEXT) - 13).coerceIn(0, 7)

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

        findViewById<View>(R.id.settingsClose).setOnClickListener { closeSettings() }
        findViewById<Button>(R.id.btnFavorites).setOnClickListener { chooseFavorites() }
        findViewById<Button>(R.id.btnWall).setOnClickListener { chooseWallpaper() }
        findViewById<Button>(R.id.btnWidget).setOnClickListener { closeSettings(); pickWidget() }
    }

    /** Multi-select list of every app; checked ones become the ★ favourites. */
    private fun chooseFavorites() {
        if (allApps.isEmpty()) {
            Toast.makeText(this, "Приложения ещё загружаются…", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = allApps.map { it.label }.toTypedArray()
        val checked = BooleanArray(allApps.size) { favorites.contains(allApps[it].pkg) }
        AlertDialog.Builder(this)
            .setTitle(R.string.choose_favorites)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(R.string.done) { _, _ ->
                favorites.clear()
                for (i in allApps.indices) if (checked[i]) favorites.add(allApps[i].pkg)
                saveFavorites()
                render()
                Toast.makeText(
                    this, "Избранных: " + favorites.size, Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun openSettings() { settingsPanel.visibility = View.VISIBLE }
    private fun closeSettings() { settingsPanel.visibility = View.GONE }

    // ---- search ----------------------------------------------------------

    private fun setupSearch() {
        // Swipe up on the home opens the app search (as in Niagara).
        gesture = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float
            ): Boolean {
                if (mode == Mode.HOME && e1 != null &&
                    e1.y - e2.y > 140 && vy < -900 && kotlin.math.abs(vy) > kotlin.math.abs(vx)
                ) {
                    openSearch(); return true
                }
                return false
            }
        })

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString() ?: ""
                updateCalc()
                if (mode == Mode.SEARCH) render()
            }
        })
        searchMenu.setOnClickListener { showSearchMenu() }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (mode != Mode.SEARCH && settingsPanel.visibility != View.VISIBLE) {
            try { gesture.onTouchEvent(ev) } catch (_: Exception) {}
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun openSearch() {
        mode = Mode.SEARCH
        query = ""
        searchInput.setText("")
        updateCalc()
        render()
        searchInput.requestFocus()
        try {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
        } catch (_: Exception) {}
    }

    private fun closeSearch() {
        hideKeyboard()
        searchInput.setText("")
        query = ""
        calcRow.visibility = View.GONE
        mode = Mode.HOME
        layoutManager.scrollToPosition(0)
        render()
    }

    private fun hideKeyboard() {
        try {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(searchInput.windowToken, 0)
        } catch (_: Exception) {}
    }

    private fun showSearchMenu() {
        val menu = PopupMenu(this, searchMenu)
        menu.menu.add(0, 1, 0, "Все приложения")
        menu.menu.add(0, 2, 1, "Настройки лаунчера")
        menu.menu.add(0, 3, 2, "Очистить")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { closeSearch(); mode = Mode.ALL; render() }
                2 -> { closeSearch(); openSettings() }
                3 -> searchInput.setText("")
            }
            true
        }
        menu.show()
    }

    private fun updateCalc() {
        val r = evalExpr(query)
        if (r != null) {
            val txt = if (r == r.toLong().toDouble()) r.toLong().toString() else r.toString()
            calcRow.text = "= $txt"
            calcRow.visibility = View.VISIBLE
        } else {
            calcRow.visibility = View.GONE
        }
    }

    /** Tiny, safe calculator: + - * / % and parentheses. */
    private fun evalExpr(input: String): Double? {
        val s = input.trim()
            .replace(" ", "").replace(",", ".").replace("×", "*").replace("÷", "/")
        if (s.length < 3) return null
        if (!s.any { it.isDigit() }) return null
        if (!s.all { it.isDigit() || it == '.' || it in "+-*/%()" }) return null
        if (!s.any { it in "+-*/%" }) return null
        return try {
            val p = Expr(s)
            val v = p.parse()
            if (!p.done() || !v.isFinite()) null else v
        } catch (_: Exception) { null }
    }

    /** Recursive-descent expression parser. */
    private class Expr(private val s: String) {
        private var i = 0
        fun done() = i >= s.length
        fun parse(): Double { val v = addSub(); return v }
        private fun addSub(): Double {
            var v = mulDiv()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) {
                val op = s[i]; i++
                val r = mulDiv()
                v = if (op == '+') v + r else v - r
            }
            return v
        }
        private fun mulDiv(): Double {
            var v = unary()
            while (i < s.length && (s[i] == '*' || s[i] == '/' || s[i] == '%')) {
                val op = s[i]; i++
                val r = unary()
                v = when (op) { '*' -> v * r; '/' -> v / r; else -> v % r }
            }
            return v
        }
        private fun unary(): Double {
            if (i < s.length && s[i] == '-') { i++; return -unary() }
            if (i < s.length && s[i] == '+') { i++; return unary() }
            return atom()
        }
        private fun atom(): Double {
            if (i < s.length && s[i] == '(') {
                i++
                val v = addSub()
                if (i < s.length && s[i] == ')') i++
                return v
            }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (i == start) throw IllegalStateException("num")
            return s.substring(start, i).toDouble()
        }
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
        if (settingsPanel.visibility == View.VISIBLE) {
            closeSettings()
            return
        }
        if (mode == Mode.SEARCH) {
            closeSearch()
            return
        }
        if (mode == Mode.ALL) {
            mode = Mode.HOME
            layoutManager.scrollToPosition(0)
            render()
        }
    }
}
