package com.twig.app.ui

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import com.twig.app.AppTheme
import com.twig.app.Format
import com.twig.app.MediaPrefStore
import com.twig.app.PlaybackStore
import com.twig.app.Prefs
import com.twig.app.Privileged
import com.twig.app.R
import com.twig.app.TwigActivity
import rikka.shizuku.Shizuku
import java.util.Locale

/**
 * NPlore settings hub (hand-written layout, no preference library).
 *
 * Finding a setting is the primary job of this page, so it has three layers:
 *  1. **Sticky search** under the toolbar filters every setting across all categories by title,
 *     description, synonyms (including English/Chinese keywords for the current UI language),
 *     option labels and current values. Matches are grouped by category and every row is live.
 *  2. **Overview tile grid** — eight scannable categories with icon, name and count, plus an
 *     About card — replaces a single long scroll. Tap a tile to open that category's page.
 *  3. **Category pages** keep only the relevant rows, with subsection headings for long groups
 *     (app-icon shortcuts, video player, music).
 *
 * Changes are written to Prefs (or the owning store) immediately; MainActivity re-applies layout
 * changes when it returns to the foreground via [Prefs.uiSignature]. Rows that only make sense
 * while a parent switch is on are indented, dimmed and tagged "Off" instead of merely greyed out.
 */
class SettingsActivity : TwigActivity() {

    private lateinit var toolbar: Toolbar
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var searchInput: EditText
    private lateinit var searchClear: ImageView

    /** Rows of the card currently being filled; [group] swaps it, [addRow] appends to it. */
    private lateinit var group: LinearLayout
    private var skipNextDivider = false
    private val density get() = resources.displayMetrics.density

    private fun dp(v: Int): Int = (v * density).toInt()
    private fun color(id: Int): Int = ContextCompat.getColor(this, id)

    /** A row whose enabled state follows a parent switch, plus its "off" tag. */
    private class Dep(val row: View, val tag: TextView, val parent: () -> Boolean)
    private val deps = ArrayList<Dep>()

    /**
     * One searchable setting. [build] appends its row to the current [group] and returns the row
     * view; [dynamicSearch] contributes option labels / live values to the search index.
     */
    private class RowDef(
        val id: String,
        val title: String,
        val description: String = "",
        val keywords: String = "",
        val subsection: Int? = null,
        val dynamicSearch: () -> String = { "" },
        val build: () -> View,
    )

    private class CategoryDef(
        val id: String,
        val titleRes: Int,
        val iconRes: Int,
        val rows: List<RowDef>,
    )

    private var categories: List<CategoryDef> = emptyList()

    /** null = overview; non-null = that category's page. A non-blank [query] overrides both. */
    private var currentCategoryId: String? = null
    private var query = ""
    private var suppressSearchWatcher = false
    private var restoredScrollY: Int? = null
    private var lastViewKey: String? = null

    /**
     * Upstream and fork homepages. Constants rather than string resources: both URLs are
     * identical in every language, so translating them would only create busywork.
     * The fork's own address is the one this build's source is published at.
     */
    internal companion object {
        /** Shizuku authorisation request code; this page only requests once, any value works. */
        private const val SHIZUKU_REQ = 4001

        /** Same tag as Privileged, `adb logcat -s twig-priv` shows the entire chain at once. */
        private const val PRIV_TAG = "twig-priv"

        const val TWIG_PROJECT_URL = "https://github.com/dev2ex/twig"

        /**
         * Deliberately empty for now: the fork has no public repository yet, so the About
         * dialog shows the label with no address and no copy button. Fill this in when the
         * repository goes public — nothing else needs to change.
         */
        const val NPLORE_PROJECT_URL = ""

        private const val CAT_APPEARANCE = "appearance"
        private const val CAT_LAYOUT = "layout"
        private const val CAT_LIST = "list"
        private const val CAT_GRID = "grid"
        private const val CAT_ACTIONS = "actions"
        private const val CAT_MEDIA = "media"
        private const val CAT_SECURITY = "security"
        private const val CAT_ADVANCED = "advanced"
        private const val CAT_ABOUT = "about"

        private const val STATE_CATEGORY = "settings_category"
        private const val STATE_QUERY = "settings_query"
        private const val STATE_SCROLL = "settings_scroll_y"
        private val WHITESPACE = Regex("\\s+")
    }

    // ---- Pickers and backup launchers (unchanged flows) ----

    /** Terminal font import: after copying into the app's private directory, the entire page rebuilds and the subtitle updates. */
    private val fontPicker =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val uri = r.data?.data ?: return@registerForActivityResult
            val name = TerminalFont.import(this, uri)
            if (name == null) {
                Toast.makeText(this, R.string.msg_font_invalid, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, getString(R.string.msg_font_applied, name), Toast.LENGTH_SHORT).show()
            }
            build()
        }

    private fun fontSubtitle(): String =
        TerminalFont.currentName(this) ?: getString(R.string.settings_term_font_default)

    /** Terminal colour scheme import: termux's colors.properties format, base16 off-the-shelf schemes work directly. */
    private val colorsPicker =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val uri = r.data?.data ?: return@registerForActivityResult
            val name = TermColors.import(this, uri)
            if (name == null) {
                Toast.makeText(this, R.string.msg_colors_invalid, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, getString(R.string.msg_colors_applied, name), Toast.LENGTH_SHORT).show()
            }
            TermColors.applyToSessions()
            build()
        }

    private fun colorsSubtitle(): String =
        TermColors.currentName(this) ?: getString(R.string.settings_term_colors_default)

    /**
     * Backup export: the password is asked for **before** the file is picked (asking
     * afterwards would leave a 0-byte .twigbak if the user cancels midway, since
     * they've already created an empty file by then). Stash it here until we
     * actually write.
     */
    private var exportPassword: CharArray? = null

    /**
     * The destination goes through **Twig's own directory picker**, not SAF — so
     * backups land directly on SMB/WebDAV/S3, exactly matching where the tree can go.
     */
    private val backupExport =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val pw = exportPassword
            exportPassword = null
            pickedFile(r)?.let { SecurityUi.runExport(this, it, pw) }
        }

    private val backupImport =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            pickedFile(r)?.let { SecurityUi.runImport(this, it) { build() } }
        }

    /** PickerActivity's "return path" mode sends back scheme + path, reassembled into an XFile. */
    private fun pickedFile(r: androidx.activity.result.ActivityResult): com.twig.core.XFile? {
        val d = r.data ?: return null
        val scheme = d.getStringExtra(PickerActivity.EXTRA_PICKED_SCHEME) ?: return null
        val path = d.getStringExtra(PickerActivity.EXTRA_PICKED_PATH) ?: return null
        return com.twig.core.XFile(scheme, path, isDir = false)
    }

    // ---- Activity lifecycle ----

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoredScrollY = savedInstanceState?.getInt(STATE_SCROLL, -1)?.takeIf { it >= 0 }
        currentCategoryId = savedInstanceState?.getString(STATE_CATEGORY)
        query = savedInstanceState?.getString(STATE_QUERY).orEmpty()

        toolbar = Toolbar(this).apply {
            setBackgroundColor(color(R.color.toolbar))
            setTitleTextColor(color(R.color.white))
            title = getString(R.string.action_settings)
            navigationIcon = ContextCompat.getDrawable(this@SettingsActivity, R.drawable.ic_up)
            setNavigationOnClickListener { if (!navigateBack()) finish() }
        }

        val searchBar = createSearchBar()
        val searchWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(4))
            addView(searchBar)
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(2), dp(8), dp(20))
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }

        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    toolbar,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, actionBarHeight()),
                )
                addView(
                    searchWrap,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
                addView(
                    scroll,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply { weight = 1f },
                )
            },
        )

        // System Back mirrors the toolbar arrow: clear search, then leave a category, then close.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!navigateBack()) finish()
            }
        })

        registerRows()
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CATEGORY, currentCategoryId)
        outState.putString(STATE_QUERY, searchInput.text?.toString().orEmpty())
        outState.putInt(STATE_SCROLL, scroll.scrollY)
    }

    private fun actionBarHeight(): Int {
        val tv = TypedValue()
        theme.resolveAttribute(androidx.appcompat.R.attr.actionBarSize, tv, true)
        return TypedValue.complexToDimensionPixelSize(tv.data, resources.displayMetrics)
    }

    // ---- Sticky search field ----

    private fun createSearchBar(): View {
        val secondary = color(R.color.text_secondary)
        val primary = color(R.color.text_primary)
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = ColorStateList.valueOf(secondary)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
        }
        searchInput = EditText(this).apply {
            background = null
            hint = getString(R.string.settings_search_hint)
            setHintTextColor(secondary)
            setTextColor(primary)
            textSize = 15f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(10), 0, dp(6), 0)
            includeFontPadding = false
            minimumHeight = dp(40)
            if (query.isNotEmpty()) setText(query)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    hideKeyboard()
                    clearFocus()
                    true
                } else {
                    false
                }
            }
        }
        searchClear = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(secondary)
            contentDescription = getString(R.string.settings_search_clear)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener {
                val hadFocus = searchInput.hasFocus()
                clearSearch()
                if (hadFocus) searchInput.requestFocus()
            }
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressSearchWatcher) return
                val next = s?.toString().orEmpty()
                if (next == query) return
                query = next
                updateSearchClear()
                render()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        updateSearchClear()
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(this@SettingsActivity, R.drawable.bg_settings_search)
            setPadding(dp(14), dp(3), dp(5), dp(3))
            minimumHeight = dp(46)
            addView(icon)
            addView(
                searchInput,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
            addView(searchClear)
        }
    }

    private fun updateSearchClear() {
        if (::searchClear.isInitialized) {
            searchClear.visibility = if (searchInput.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    /** Back/X semantics: clear search first, then return from a category, then let the caller finish. */
    private fun navigateBack(): Boolean {
        if (::searchInput.isInitialized && !searchInput.text.isNullOrEmpty()) {
            clearSearch()
            hideKeyboard()
            searchInput.clearFocus()
            return true
        }
        if (currentCategoryId != null) {
            currentCategoryId = null
            render()
            return true
        }
        return false
    }

    private fun clearSearch() {
        if (searchInput.text.isNotEmpty()) {
            suppressSearchWatcher = true
            searchInput.setText("")
            suppressSearchWatcher = false
        }
        query = ""
        updateSearchClear()
        render()
    }

    /** Open a category page (or the About dialog); done from a tile or a search-result header. */
    private fun openCategory(id: String) {
        if (id == CAT_ABOUT) {
            showAbout()
            return
        }
        if (searchInput.text.isNotEmpty()) {
            suppressSearchWatcher = true
            searchInput.setText("")
            suppressSearchWatcher = false
            updateSearchClear()
        }
        query = ""
        hideKeyboard()
        searchInput.clearFocus()
        currentCategoryId = id
        render()
    }

    // ---- Rendering: overview, category, search ----

    /** Called by picker callbacks after importing a font / colours / backup: refresh in place. */
    private fun build() = render()

    private fun render() {
        val trimmed = query.trim()
        val searching = trimmed.isNotEmpty()
        val key = when {
            searching -> "search:$trimmed"
            currentCategoryId != null -> "cat:$currentCategoryId"
            else -> "overview"
        }
        val sameView = key == lastViewKey
        val oldY = scroll.scrollY
        deps.clear()
        skipNextDivider = false
        content.removeAllViews()

        val category = currentCategoryId?.let { id -> categories.firstOrNull { it.id == id } }
        when {
            searching -> {
                toolbar.title = getString(R.string.action_settings)
                renderSearch(trimmed)
            }
            category != null && category.id != CAT_ABOUT -> {
                toolbar.title = getString(category.titleRes)
                renderCategory(category)
            }
            else -> {
                currentCategoryId = null
                toolbar.title = getString(R.string.action_settings)
                renderOverview()
            }
        }

        lastViewKey = key
        val restored = restoredScrollY
        restoredScrollY = null
        val destY = when {
            restored != null -> restored
            sameView -> oldY
            else -> 0
        }
        scroll.post { scroll.scrollTo(0, destY) }
    }

    private fun applyRipple(view: View) {
        val out = TypedValue()
        if (theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
            view.foreground = ContextCompat.getDrawable(this, out.resourceId)
        }
    }

    private fun renderOverview() {
        content.addView(
            TextView(this).apply {
                text = getString(R.string.settings_overview_hint)
                textSize = 13f
                setTextColor(color(R.color.text_secondary))
                setPadding(dp(8), dp(8), dp(8), dp(12))
            },
        )

        val tiles = categories.filter { it.id != CAT_ABOUT }
        var i = 0
        while (i < tiles.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(
                buildCategoryTile(tiles[i]),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i + 1 < tiles.size) marginEnd = dp(6)
                },
            )
            if (i + 1 < tiles.size) {
                row.addView(
                    buildCategoryTile(tiles[i + 1]),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(6)
                    },
                )
            } else {
                row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(6) })
            }
            content.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (i > 0) topMargin = dp(12)
                },
            )
            i += 2
        }

        categories.firstOrNull { it.id == CAT_ABOUT }?.let { about ->
            content.addView(
                buildAboutCard(about),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(12)
                },
            )
        }
    }

    private fun iconBadge(iconRes: Int, sizeDp: Int, iconDp: Int): LinearLayout {
        val badge = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(this@SettingsActivity, R.drawable.bg_settings_icon)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }
        badge.addView(
            ImageView(this).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(color(R.color.primary))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(dp(iconDp), dp(iconDp)),
        )
        return badge
    }

    private fun settingCount(n: Int): String = getString(
        if (n == 1) R.string.settings_category_count_one else R.string.settings_category_count,
        n,
    )

    private fun buildCategoryTile(cat: CategoryDef): View {
        val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@SettingsActivity, R.drawable.bg_settings_tile)
            setPadding(dp(12), dp(12), dp(12), dp(11))
            minimumHeight = dp(118)
            isClickable = true
            isFocusable = true
            clipToOutline = true
            applyRipple(this)
            setOnClickListener { openCategory(cat.id) }
        }
        tile.addView(iconBadge(cat.iconRes, 36, 20))
        tile.addView(
            TextView(this).apply {
                text = getString(cat.titleRes)
                textSize = 16f
                typeface = medium
                setTextColor(color(R.color.text_primary))
                minLines = 2
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(9), 0, dp(2))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        val countRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        countRow.addView(
            TextView(this).apply {
                text = settingCount(cat.rows.size)
                textSize = 12f
                setTextColor(color(R.color.text_secondary))
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        countRow.addView(chevronView())
        tile.addView(
            countRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        return tile
    }

    private fun buildAboutCard(cat: CategoryDef): View {
        val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(this@SettingsActivity, R.drawable.bg_settings_tile)
            setPadding(dp(12), dp(12), dp(10), dp(12))
            isClickable = true
            isFocusable = true
            clipToOutline = true
            applyRipple(this)
            setOnClickListener { openCategory(cat.id) }
        }
        card.addView(iconBadge(cat.iconRes, 36, 20))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                TextView(this@SettingsActivity).apply {
                    text = getString(cat.titleRes)
                    textSize = 15.5f
                    typeface = medium
                    setTextColor(color(R.color.text_primary))
                },
            )
            addView(
                TextView(this@SettingsActivity).apply {
                    text = versionLine()
                    textSize = 12f
                    setTextColor(color(R.color.text_secondary))
                    setPadding(0, dp(2), 0, 0)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
        }
        card.addView(
            texts,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) },
        )
        card.addView(chevronView())
        return card
    }

    private fun chevronView(): ImageView = ImageView(this).apply {
        setImageResource(R.drawable.ic_chevron_right)
        imageTintList = ColorStateList.valueOf(color(R.color.text_secondary))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
    }

    private fun newCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ContextCompat.getDrawable(this@SettingsActivity, R.drawable.bg_settings_card)
        clipToOutline = true
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun renderCategory(cat: CategoryDef) {
        val card = newCard()
        content.addView(
            card,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )
        renderRows(card, cat.rows, showSubsections = true)
    }

    /** Build [rows] into [card], inserting subsection headings where requested. */
    private fun renderRows(card: LinearLayout, rows: List<RowDef>, showSubsections: Boolean) {
        var previousSubsection: Int? = null
        for (row in rows) {
            group = card
            val sub = row.subsection
            if (sub != null && sub != previousSubsection) {
                if (showSubsections) subsection(getString(sub))
                previousSubsection = sub
            } else if (sub == null) {
                previousSubsection = null
            }
            row.build()
        }
    }

    private fun renderSearch(trimmed: String) {
        val terms = trimmed.lowercase(Locale.ROOT).split(WHITESPACE).filter { it.isNotEmpty() }
        val groups = ArrayList<Pair<CategoryDef, List<RowDef>>>()
        var total = 0
        for (cat in categories) {
            val matched = cat.rows.filter { row -> matches(row, cat, terms) }
            if (matched.isNotEmpty()) {
                groups += cat to matched
                total += matched.size
            }
        }

        content.addView(
            TextView(this).apply {
                text = getString(R.string.search_result_title, total)
                textSize = 13f
                setTextColor(color(R.color.text_secondary))
                setPadding(dp(10), dp(8), dp(10), dp(4))
            },
        )

        if (total == 0) {
            renderEmptySearch()
            return
        }

        var first = true
        for ((cat, rows) in groups) {
            content.addView(
                buildResultHeader(cat, rows.size),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = if (first) dp(4) else dp(12)
                },
            )
            val card = newCard()
            content.addView(
                card,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2)
                },
            )
            renderRows(card, rows, showSubsections = false)
            first = false
        }
    }

    private fun matches(row: RowDef, cat: CategoryDef, terms: List<String>): Boolean {
        val haystack = buildString {
            append(row.title).append(' ')
            append(row.description).append(' ')
            append(row.keywords).append(' ')
            append(getString(cat.titleRes)).append(' ')
            append(row.dynamicSearch())
        }.lowercase(Locale.ROOT)
        return terms.all { haystack.contains(it) }
    }

    private fun buildResultHeader(cat: CategoryDef, count: Int): View {
        val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            isClickable = true
            isFocusable = true
            applyRipple(this)
            setOnClickListener { openCategory(cat.id) }
        }
        header.addView(iconBadge(cat.iconRes, 28, 16))
        header.addView(
            TextView(this).apply {
                text = getString(cat.titleRes)
                textSize = 14.5f
                typeface = medium
                setTextColor(color(R.color.text_primary))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) },
        )
        header.addView(
            TextView(this).apply {
                text = settingCount(count)
                textSize = 12f
                setTextColor(color(R.color.text_secondary))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            },
        )
        header.addView(chevronView())
        return header
    }

    private fun renderEmptySearch() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(52), dp(24), dp(24))
        }
        box.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_search)
                imageTintList = ColorStateList.valueOf(color(R.color.text_secondary))
                imageAlpha = 130
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(dp(44), dp(44)),
        )
        box.addView(
            TextView(this).apply {
                text = getString(R.string.settings_search_empty)
                textSize = 17f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(color(R.color.text_primary))
                gravity = Gravity.CENTER
                setPadding(0, dp(16), 0, 0)
            },
        )
        box.addView(
            TextView(this).apply {
                text = getString(R.string.settings_search_empty_hint)
                textSize = 13f
                setTextColor(color(R.color.text_secondary))
                gravity = Gravity.CENTER
                setLineSpacing(dp(2).toFloat(), 1.1f)
                setPadding(0, dp(8), 0, 0)
            },
        )
        content.addView(
            box,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
    }

    // ---- Setting registry: every row, its category, and its search synonyms ----

    private fun switchDef(
        id: String,
        titleRes: Int,
        desc: String,
        keywords: String = "",
        subsection: Int? = null,
        parent: (() -> Boolean)? = null,
        get: () -> Boolean,
        set: (Boolean) -> Unit,
    ): RowDef {
        val title = getString(titleRes)
        return RowDef(id, title, desc, keywords, subsection, { "" }, {
            switchRow(title, desc, get, set, parent)
        })
    }

    private fun choiceDef(
        id: String,
        titleRes: Int,
        keywords: String = "",
        subsection: Int? = null,
        options: Array<out CharSequence>,
        get: () -> Int,
        set: (Int) -> Unit,
    ): RowDef {
        val title = getString(titleRes)
        return RowDef(id, title, "", keywords, subsection, { options.joinToString(" ") }, {
            choiceRow(title, options, get, set)
        })
    }

    private fun actionDef(
        id: String,
        titleRes: Int,
        desc: String,
        keywords: String = "",
        subsection: Int? = null,
        parent: (() -> Boolean)? = null,
        subtitle: () -> String,
        onClick: (TextView) -> Unit,
    ): RowDef {
        val title = getString(titleRes)
        return RowDef(id, title, desc, keywords, subsection, { "" }, {
            actionRow(title, subtitle(), parent) { sub -> onClick(sub) }
        })
    }

    private fun registerRows() {
        // ---------- Appearance ----------
        val themeModes = intArrayOf(
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            AppCompatDelegate.MODE_NIGHT_NO,
            AppCompatDelegate.MODE_NIGHT_YES,
            AppTheme.MODE_OLED,
            AppTheme.MODE_SYSTEM_OLED,
        )
        val themeLabels = arrayOf(
            getString(R.string.theme_system),
            getString(R.string.theme_light),
            getString(R.string.theme_dark),
            getString(R.string.theme_oled),
            getString(R.string.theme_system_oled),
        )
        val appearance = listOf(
            choiceDef(
                "theme", R.string.action_theme,
                keywords = "主题 外观 深色 浅色 暗色 黑色 夜间 模式 oled dark light night amoled theme appearance",
                options = themeLabels,
                get = { themeModes.indexOf(Prefs.themeMode(this)).coerceAtLeast(0) },
                set = { Prefs.setThemeMode(this, themeModes[it]) },
            ),
            // After picking a language AppCompatDelegate recreates all Activities (including
            // this page) in the new language, so the entire page's text refreshes — and the
            // saved category / search state keeps the user on the same screen.
            choiceDef(
                "language", R.string.action_language,
                keywords = "语言 中文 简体 繁体 英文 多语言 language locale english chinese",
                options = LanguagePref.displayLabels(this),
                get = { LanguagePref.current() },
                set = { LanguagePref.apply(it) },
            ),
            choiceDef(
                "density", R.string.action_density,
                keywords = "行高 密度 紧凑 间距 列表高度 条目高度 row height density spacing compact normal large",
                options = arrayOf(
                    getString(R.string.density_compact),
                    getString(R.string.density_normal),
                    getString(R.string.density_large),
                ),
                get = { Prefs.density(this) },
                set = { Prefs.setDensity(this, it) },
            ),
            // Row height and text size are two independent preferences: row height only
            // controls row height and icon size, text size only controls the font.
            choiceDef(
                "text_size", R.string.action_text_size,
                keywords = "字号 字体大小 文字大小 文本大小 font size text size small normal large",
                options = arrayOf(
                    getString(R.string.text_size_small),
                    getString(R.string.text_size_normal),
                    getString(R.string.text_size_large),
                ),
                get = { Prefs.textSize(this) },
                set = { Prefs.setTextSize(this, it) },
            ),
            switchDef(
                "bold_folders", R.string.settings_bold_folders,
                getString(R.string.settings_bold_folders_desc),
                keywords = "加粗 文件夹 目录 粗体 bold folder directory name",
                get = { Prefs.boldFolders(this) },
                set = { Prefs.setBoldFolders(this, it) },
            ),
            switchDef(
                "row_divider", R.string.settings_row_divider,
                getString(R.string.settings_row_divider_desc),
                keywords = "分割线 分隔线 列表线 divider line separator",
                get = { Prefs.rowDivider(this) },
                set = { Prefs.setRowDivider(this, it) },
            ),
            switchDef(
                "allow_multiple_expanded", R.string.settings_allow_multiple_expanded_nodes,
                getString(R.string.settings_allow_multiple_expanded_nodes_desc),
                keywords = "多分支 展开 保持展开 独立分支 树 目录 accordion multiple expanded nodes branches",
                get = { Prefs.allowMultipleExpandedNodes(this) },
                set = { Prefs.setAllowMultipleExpandedNodes(this, it) },
            ),
        )

        // ---------- Layout (panes, bars, title-bar entries, launcher long-press menu) ----------
        val layout = listOf(
            choiceDef(
                "pane_layout", R.string.settings_pane_layout,
                keywords = "单栏 双栏 窗格 分屏 跟随旋转 pane layout single dual split",
                options = arrayOf(
                    getString(R.string.pane_layout_follow_orientation),
                    getString(R.string.pane_layout_single),
                    getString(R.string.pane_layout_dual),
                ),
                get = { Prefs.paneLayout(this) },
                set = { Prefs.setPaneLayout(this, it) },
            ),
            switchDef(
                "hide_toolbar", R.string.settings_hide_toolbar,
                getString(R.string.settings_hide_toolbar_desc),
                keywords = "隐藏工具栏 标题栏 顶栏 操作条 toolbar title bar hide",
                get = { Prefs.hideTitleBarPortrait(this) },
                set = { Prefs.setHideTitleBarPortrait(this, it); applyEnabled() },
            ),
            switchDef(
                "toolbar_bottom", R.string.settings_toolbar_bottom,
                getString(R.string.settings_toolbar_bottom_desc),
                keywords = "工具栏 底部 单手 底栏 toolbar bottom one hand",
                parent = { !Prefs.hideTitleBarPortrait(this) },
                get = { Prefs.toolbarAtBottom(this) },
                set = { Prefs.setToolbarAtBottom(this, it) },
            ),
            switchDef(
                "hide_path_bar_single", R.string.settings_hide_path_bar_single_pane,
                getString(R.string.settings_hide_path_bar_single_pane_desc),
                keywords = "地址栏 路径栏 单栏 隐藏 address bar path bar hide single pane",
                get = { Prefs.hidePathBarSinglePane(this) },
                set = { Prefs.setHidePathBarSinglePane(this, it) },
            ),
            switchDef(
                "path_bar_bottom", R.string.settings_path_bar_bottom,
                getString(R.string.settings_path_bar_bottom_desc),
                keywords = "地址栏 路径栏 底部 路径 address bar path bottom",
                get = { Prefs.pathBarAtBottom(this) },
                set = { Prefs.setPathBarAtBottom(this, it) },
            ),
            switchDef(
                "show_terminal_entry", R.string.settings_show_terminal_entry,
                getString(R.string.settings_show_entry_desc),
                keywords = "终端 按钮 入口 标题栏 操作栏 terminal button entry shortcut",
                get = { Prefs.showTerminalEntry(this) },
                set = { Prefs.setShowTerminalEntry(this, it) },
            ),
            switchDef(
                "show_music_entry", R.string.settings_show_music_entry,
                getString(R.string.settings_show_entry_desc),
                keywords = "音乐 按钮 入口 标题栏 操作栏 music button entry shortcut",
                get = { Prefs.showMusicEntry(this) },
                set = { Prefs.setShowMusicEntry(this, it) },
            ),
            // Which entries hang off the launcher's long-press app-icon menu (dynamic shortcuts).
            // Separate from the toolbar-entry switches above: different surfaces, different wishes.
            switchDef(
                "launcher_music", R.string.music_menu,
                getString(R.string.settings_launcher_shortcut_desc),
                keywords = "桌面图标 长按 快捷方式 音乐 app icon long press shortcut launcher music",
                subsection = R.string.settings_section_launcher,
                get = { Prefs.launcherShortcut(this, "music") },
                set = { Prefs.setLauncherShortcut(this, "music", it) },
            ),
            switchDef(
                "launcher_terminal", R.string.shortcut_terminal,
                getString(R.string.settings_launcher_shortcut_desc),
                keywords = "桌面图标 长按 快捷方式 终端 app icon long press shortcut launcher terminal",
                subsection = R.string.settings_section_launcher,
                get = { Prefs.launcherShortcut(this, "terminal") },
                set = { Prefs.setLauncherShortcut(this, "terminal", it) },
            ),
            switchDef(
                "launcher_search", R.string.action_search,
                getString(R.string.settings_launcher_shortcut_desc),
                keywords = "桌面图标 长按 快捷方式 搜索 查找 搜索设置 app icon long press shortcut launcher search find",
                subsection = R.string.settings_section_launcher,
                get = { Prefs.launcherShortcut(this, "search") },
                set = { Prefs.setLauncherShortcut(this, "search", it) },
            ),
        )

        // ---------- List contents ----------
        val list = listOf(
            choiceDef(
                "date_format", R.string.settings_date_format,
                keywords = "日期 时间 格式 年月日 date time format system ymd dmy mdy",
                options = arrayOf(
                    getString(R.string.date_format_system),
                    getString(R.string.date_format_ymd),
                    getString(R.string.date_format_dmy),
                    getString(R.string.date_format_mdy),
                ),
                get = { Prefs.dateFormat(this) },
                set = { Prefs.setDateFormat(this, it) },
            ),
            switchDef(
                "show_hidden", R.string.settings_show_hidden,
                getString(R.string.settings_show_hidden_desc),
                keywords = "隐藏文件 点文件 点开头 dotfile hidden file",
                get = { Prefs.showHidden(this) },
                set = { Prefs.setShowHidden(this, it) },
            ),
            switchDef(
                "folder_counts", R.string.settings_folder_counts,
                getString(R.string.settings_folder_counts_desc),
                keywords = "目录 文件夹 数量 计数 个数 folder count item count",
                get = { Prefs.folderCounts(this) },
                set = { Prefs.setFolderCounts(this, it); applyEnabled() },
            ),
            switchDef(
                "folder_counts_local_only", R.string.settings_folder_counts_local_only,
                getString(R.string.settings_folder_counts_local_only_desc),
                keywords = "本地 计数 远程 网络 文件夹 数量 local only count network",
                parent = { Prefs.folderCounts(this) },
                get = { Prefs.folderCountsLocalOnly(this) },
                set = { Prefs.setFolderCountsLocalOnly(this, it) },
            ),
            switchDef(
                "auto_tree_indent", R.string.settings_auto_tree_indent,
                getString(R.string.settings_auto_tree_indent_desc),
                keywords = "缩进 树形 层级 自动 indentation tree indent depth",
                get = { Prefs.autoTreeIndent(this) },
                set = { Prefs.setAutoTreeIndent(this, it) },
            ),
            switchDef(
                "unix_permissions", R.string.settings_unix_permissions,
                getString(R.string.settings_unix_permissions_desc),
                keywords = "unix 权限 权限位 权限 rwx permission mode",
                get = { Prefs.unixPermissions(this) },
                set = { Prefs.setUnixPermissions(this, it); applyEnabled() },
            ),
            switchDef(
                "unix_permissions_octal", R.string.settings_unix_permissions_octal,
                getString(R.string.settings_unix_permissions_octal_desc),
                keywords = "八进制 数字 权限 0755 rwx octal permission",
                parent = { Prefs.unixPermissions(this) },
                get = { Prefs.unixPermissionsOctal(this) },
                set = { Prefs.setUnixPermissionsOctal(this, it) },
            ),
            switchDef(
                "sniff_types", R.string.settings_sniff_types,
                getString(R.string.settings_sniff_types_desc),
                keywords = "识别 类型 无扩展名 扩展名 文件类型 嗅探 sniff detect mime extension",
                get = { Prefs.sniffTypes(this) },
                set = { Prefs.setSniffTypes(this, it) },
            ),
            switchDef(
                "current_user_storage_only", R.string.settings_current_user_internal_storage_only,
                getString(R.string.settings_current_user_internal_storage_only_desc),
                keywords = "内部存储 应用分身 多用户 克隆 隐藏 存储 internal storage user clone hide",
                get = { Prefs.currentUserInternalStorageOnly(this) },
                set = { Prefs.setCurrentUserInternalStorageOnly(this, it) },
            ),
        )

        // ---------- Grid & thumbnails ----------
        val grid = listOf(
            choiceDef(
                "grid_mode", R.string.action_view_mode,
                keywords = "网格 宫格 大图 列表 紧凑 视图 模式 grid view mode list compact media all",
                options = arrayOf(
                    getString(R.string.view_mode_grid_off),
                    getString(R.string.view_mode_grid_media),
                    getString(R.string.view_mode_grid_all),
                    getString(R.string.view_mode_compact),
                ),
                get = { Prefs.thumbsGrid(this) },
                set = { Prefs.setThumbsGrid(this, it) },
            ),
            // Cell size, not column count: the column count is this divided into the pane's width, so one tier
            // reads the same on a phone and on a tablet. Settings page only -- it is set once, and the top-bar
            // menu is reserved for what gets flipped several times a day.
            choiceDef(
                "grid_cell", R.string.settings_grid_cell,
                keywords = "格子 大小 单元格 缩略图 列数 cell size column",
                options = arrayOf(
                    getString(R.string.settings_grid_cell_small),
                    getString(R.string.settings_grid_cell_normal),
                    getString(R.string.settings_grid_cell_large),
                ),
                get = { Prefs.gridCell(this) },
                set = { Prefs.setGridCell(this, it) },
            ),
            switchDef(
                "grid_names", R.string.settings_grid_names,
                getString(R.string.settings_grid_names_desc),
                keywords = "文件名 名称 网格 标签 filename name label grid",
                get = { Prefs.thumbsGridNames(this) },
                set = { Prefs.setThumbsGridNames(this, it) },
            ),
            switchDef(
                "thumbs_switch", R.string.settings_thumbs_switch,
                getString(R.string.settings_thumbs_switch_desc),
                keywords = "缩略图 预览图 封面 thumbnail preview",
                get = { Prefs.thumbs(this) },
                set = { Prefs.setThumbs(this, it); applyEnabled() },
            ),
            switchDef(
                "thumbs_network", R.string.settings_thumbs_network,
                getString(R.string.settings_thumbs_network_desc),
                keywords = "网络 缩略图 远程 流量 thumbnail network remote",
                parent = { Prefs.thumbs(this) },
                get = { Prefs.thumbsNetwork(this) },
                set = { Prefs.setThumbsNetwork(this, it) },
            ),
            switchDef(
                "thumbs_embedded", R.string.settings_thumbs_embedded,
                getString(R.string.settings_thumbs_embedded_desc),
                keywords = "内嵌 exif 缩略图 jpg embedded thumbnail",
                parent = { Prefs.thumbs(this) },
                get = { Prefs.thumbsEmbedded(this) },
                set = { Prefs.setThumbsEmbedded(this, it) },
            ),
            switchDef(
                "thumbs_progress", R.string.settings_thumbs_playback_progress,
                getString(R.string.settings_thumbs_playback_progress_desc),
                keywords = "播放进度 进度条 视频 缩略图 progress playback video",
                parent = { Prefs.thumbs(this) },
                get = { Prefs.thumbsPlaybackProgress(this) },
                set = { Prefs.setThumbsPlaybackProgress(this, it) },
            ),
            // Clean-up actions sit at the end of their group, away from the switches.
            actionDef(
                "clear_thumbs_cache", R.string.settings_clear_thumbs_cache,
                desc = getString(R.string.settings_clear_thumbs_cache),
                keywords = "清理 清除 缓存 缩略图 空间 clear cache thumbnail storage",
                parent = { Prefs.thumbs(this) },
                subtitle = { Format.size(Thumbs.cacheBytes(this)) },
            ) { subtitle ->
                Thumbs.clearCache(this)
                subtitle.text = Format.size(0)
                Toast.makeText(this, R.string.msg_cache_cleared, Toast.LENGTH_SHORT).show()
            },
        )

        // ---------- Actions & feedback ----------
        val actions = listOf(
            switchDef(
                "tap_row_to_select", R.string.settings_tap_row_to_select,
                getString(R.string.settings_tap_row_to_select_desc),
                keywords = "点击 选择 多选 勾选 行 tap select row",
                get = { Prefs.tapRowToSelect(this) },
                set = { Prefs.setTapRowToSelect(this, it) },
            ),
            switchDef(
                "ask_open", R.string.settings_ask_open,
                getString(R.string.settings_ask_open_desc),
                keywords = "打开方式 选择应用 默认 始终 open with ask chooser default always",
                get = { Prefs.askOpenWith(this) },
                set = { Prefs.setAskOpenWith(this, it) },
            ),
            actionDef(
                "entry_menu_items", R.string.settings_entry_menu,
                desc = getString(R.string.settings_entry_menu_desc),
                keywords = "文件菜单 文件夹菜单 长按菜单 条目菜单 自定义 顺序 显示隐藏 file folder entry menu customize visible order",
                subtitle = { getString(R.string.settings_entry_menu_desc) },
            ) { _ -> EntryMenuItemsDialog.show(this) },
            actionDef(
                "clear_open_defaults", R.string.settings_clear_open_defaults,
                desc = getString(R.string.settings_clear_open_defaults),
                keywords = "清除 打开方式 默认 记住 应用 clear remembered defaults open with",
                subtitle = { getString(R.string.settings_open_defaults_count, Prefs.openDefaultCount(this)) },
            ) { subtitle ->
                Prefs.clearOpenDefaults(this)
                subtitle.text = getString(R.string.settings_open_defaults_count, 0)
                Toast.makeText(this, R.string.msg_cache_cleared, Toast.LENGTH_SHORT).show()
            },
            choiceDef(
                "back_action", R.string.settings_back_action,
                keywords = "返回键 主页 退出 上一级 back button exit up close",
                options = arrayOf(
                    getString(R.string.settings_back_close),
                    getString(R.string.settings_back_exit),
                    getString(R.string.settings_back_up),
                    getString(R.string.settings_back_up_exit),
                ),
                get = { Prefs.backAction(this).ordinal },
                set = { Prefs.setBackAction(this, Prefs.BackAction.entries[it]) },
            ),
            switchDef(
                "completion_vibration", R.string.settings_completion_vibration,
                getString(R.string.settings_completion_vibration_desc),
                keywords = "震动 振动 完成 提示 completion vibrate vibration",
                get = { Prefs.vibrateOnCompletion(this) },
                set = { Prefs.setVibrateOnCompletion(this, it) },
            ),
            switchDef(
                "foreground_completion", R.string.settings_foreground_completion,
                getString(R.string.settings_foreground_completion_desc),
                keywords = "通知 前台 完成 提示 notification foreground completion",
                get = { Prefs.foregroundCompletionNotifications(this) },
                set = { on ->
                    Prefs.setForegroundCompletionNotifications(this, on)
                    if (on && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
                    }
                },
            ),
            switchDef(
                "trash_enabled", R.string.settings_trash_enabled,
                getString(R.string.settings_trash_enabled_desc),
                keywords = "回收站 删除 恢复 垃圾箱 trash recycle bin delete",
                get = { Prefs.trashEnabled(this) },
                set = { Prefs.setTrashEnabled(this, it) },
            ),
        )

        // ---------- Media (video player + music) ----------
        val speeds = intArrayOf(150, 200, 300)
        val autoLoopSeconds = listOf(0, 30, 60, 120, 300, 600)
        val autoLoopOptions = arrayOf(
            getString(R.string.common_off), "30s", "60s", "2m", "5m", "10m",
        )
        val media = listOf(
            choiceDef(
                "auto_loop_short_videos", R.string.settings_auto_loop_short_videos,
                keywords = "自动循环 短视频 循环播放 重播 时长 loop short videos",
                subsection = R.string.settings_section_player,
                options = autoLoopOptions,
                get = { autoLoopSeconds.indexOf(Prefs.autoLoopVideoSeconds(this)).coerceAtLeast(0) },
                set = { Prefs.setAutoLoopVideoSeconds(this, autoLoopSeconds[it]) },
            ),
            switchDef(
                "start_without_audio", R.string.settings_start_videos_without_audio,
                getString(R.string.settings_start_videos_without_audio_desc),
                keywords = "静音 视频 音频 关闭声音 mute video audio sound",
                subsection = R.string.settings_section_player,
                get = { Prefs.startVideosWithoutAudio(this) },
                set = { Prefs.setStartVideosWithoutAudio(this, it) },
            ),
            actionDef(
                "subtitle_appearance", R.string.player_subtitle_appearance,
                desc = getString(R.string.player_subtitle_appearance),
                keywords = "字幕 样式 大小 外观 颜色 subtitle size style appearance colour color",
                subsection = R.string.settings_section_player,
                subtitle = { getString(R.string.player_subtitle_size_value, Prefs.subtitleSize(this)) },
            ) { subtitle ->
                AlertDialog.Builder(this)
                    .setTitle(R.string.player_subtitle_appearance)
                    .setView(SubtitleSizeUi.create(this) {
                        subtitle.text = getString(R.string.player_subtitle_size_value, it)
                    })
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            },
            choiceDef(
                "longpress_speed", R.string.settings_longpress_speed,
                keywords = "长按 快进 倍速 速度 按住 speed hold long press fast forward",
                subsection = R.string.settings_section_player,
                options = speeds.map { getString(R.string.settings_speed_n, it / 100f) }.toTypedArray(),
                get = { speeds.indexOf((Prefs.longPressSpeed(this) * 100).toInt()).coerceAtLeast(0) },
                set = { Prefs.setLongPressSpeed(this, speeds[it]) },
            ),
            switchDef(
                "auto_next", R.string.settings_auto_next,
                getString(R.string.settings_auto_next_sum),
                keywords = "自动 下一集 连播 剧集 auto next episode play",
                subsection = R.string.settings_section_player,
                get = { Prefs.autoNextEpisode(this) },
                set = { Prefs.setAutoNextEpisode(this, it) },
            ),
            switchDef(
                "resume_playback", R.string.settings_resume_playback,
                getString(R.string.settings_resume_playback_desc, PlaybackStore.MAX),
                keywords = "续播 播放位置 记忆 进度 继续 resume playback position continue",
                subsection = R.string.settings_section_player,
                get = { Prefs.resumePlayback(this) },
                set = { Prefs.setResumePlayback(this, it) },
            ),
            switchDef(
                "fill_cutout", R.string.settings_fill_cutout,
                getString(R.string.settings_fill_cutout_desc),
                keywords = "挖孔 刘海 摄像头 全屏 视频 cutout notch camera hole fullscreen",
                subsection = R.string.settings_section_player,
                get = { Prefs.fillCutout(this) },
                set = { Prefs.setFillCutout(this, it) },
            ),
            switchDef(
                "remember_media", R.string.settings_remember_media,
                getString(R.string.settings_remember_media_desc, MediaPrefStore.MAX),
                keywords = "记住 音轨 字幕 画面 比例 缩放 选择 track subtitle scaling remember",
                subsection = R.string.settings_section_player,
                get = { Prefs.rememberMediaPrefs(this) },
                set = { Prefs.setRememberMediaPrefs(this, it) },
            ),
            actionDef(
                "clear_playback", R.string.settings_clear_playback,
                desc = getString(R.string.settings_clear_playback),
                keywords = "清除 续播 播放位置 进度 记录 clear playback positions resume",
                subsection = R.string.settings_section_player,
                subtitle = { getString(R.string.settings_playback_count, PlaybackStore.all(this).size) },
            ) { subtitle ->
                PlaybackStore.clear(this)
                subtitle.text = getString(R.string.settings_playback_count, 0)
                Toast.makeText(this, R.string.msg_cache_cleared, Toast.LENGTH_SHORT).show()
            },
            actionDef(
                "clear_media_prefs", R.string.settings_clear_media_prefs,
                desc = getString(R.string.settings_clear_media_prefs),
                keywords = "清除 记住 音轨 字幕 缩放 记录 clear remembered choices media prefs",
                subsection = R.string.settings_section_player,
                subtitle = { getString(R.string.settings_playback_count, MediaPrefStore.count(this)) },
            ) { subtitle ->
                MediaPrefStore.clear(this)
                subtitle.text = getString(R.string.settings_playback_count, 0)
                Toast.makeText(this, R.string.msg_cache_cleared, Toast.LENGTH_SHORT).show()
            },
            choiceDef(
                "audio_cache_count", R.string.settings_audio_cache_count,
                keywords = "音乐 缓存 数量 网络 歌曲 audio music cache count network",
                subsection = R.string.settings_section_music,
                options = intArrayOf(3, 5, 8, 10, 15).map {
                    getString(R.string.settings_audio_cache_n, it)
                }.toTypedArray(),
                get = { intArrayOf(3, 5, 8, 10, 15).indexOf(Prefs.audioCacheCount(this)).coerceAtLeast(0) },
                set = {
                    val n = intArrayOf(3, 5, 8, 10, 15)[it]
                    Prefs.setAudioCacheCount(this, n)
                    AudioCache.setMax(n)
                },
            ),
            actionDef(
                "clear_music_cache", R.string.settings_clear_music_cache,
                desc = getString(R.string.settings_clear_music_cache),
                keywords = "清除 清理 音乐 缓存 clear music cache audio",
                subsection = R.string.settings_section_music,
                subtitle = { Format.size(AudioCache.cacheBytes(this)) },
            ) { subtitle ->
                AudioCache.clearCache(this)
                subtitle.text = Format.size(0)
                Toast.makeText(this, R.string.msg_cache_cleared, Toast.LENGTH_SHORT).show()
            },
        )

        // ---------- Security & backup ----------
        val security = listOf(
            actionDef(
                "master_pw", R.string.settings_master_pw,
                desc = getString(R.string.settings_master_pw),
                keywords = "主密码 应用锁 指纹 密码 加密 安全 master password app lock fingerprint encrypt",
                subtitle = { SecurityUi.masterSubtitle(this) },
            ) { sub ->
                SecurityUi.showMaster(this) { sub.text = SecurityUi.masterSubtitle(this) }
            },
            actionDef(
                "backup_export", R.string.settings_backup_export,
                desc = getString(R.string.settings_backup_export_desc),
                keywords = "导出 备份 配置 导出配置 backup export twigbak",
                subtitle = { getString(R.string.settings_backup_export_desc) },
            ) { _ ->
                SecurityUi.askExportPassword(this) { pw ->
                    exportPassword = pw
                    backupExport.launch(
                        PickerActivity.dirIntent(this, getString(R.string.backup_pick_dir)),
                    )
                }
            },
            actionDef(
                "backup_import", R.string.settings_backup_import,
                desc = getString(R.string.settings_backup_import_desc),
                keywords = "导入 恢复 备份 配置 import restore backup twigbak",
                subtitle = { getString(R.string.settings_backup_import_desc) },
            ) { _ ->
                backupImport.launch(
                    PickerActivity.pathIntentAny(this, getString(R.string.backup_pick_file)),
                )
            },
        )

        // ---------- Advanced & terminal ----------
        val advanced = listOf(
            actionDef(
                "privileged", R.string.settings_privileged,
                desc = getString(R.string.settings_privileged_desc),
                keywords = "root shizuku 提权 高级 权限 超级用户 adb elevated privileged access",
                subtitle = { privilegedSubtitle() },
            ) { sub ->
                val options = arrayOf(
                    getString(R.string.common_off),
                    getString(R.string.priv_mode_root),
                    getString(R.string.priv_mode_shizuku),
                )
                AlertDialog.Builder(this)
                    // ★ The description must go via setCustomTitle, not setMessage — AlertDialog's
                    // content panel only fits one thing; when both message and the choice list
                    // are set, the message wins and **the list is not rendered at all**.
                    .setCustomTitle(dialogHeader(getString(R.string.settings_privileged), getString(R.string.priv_note_shizuku)))
                    .setSingleChoiceItems(options, Privileged.active) { dlg, w ->
                        dlg.dismiss()
                        choosePrivileged(w, sub)
                    }
                    .setNegativeButton(R.string.dialog_cancel, null)
                    .show()
            },
            actionDef(
                "term_font", R.string.settings_term_font,
                desc = getString(R.string.settings_term_font),
                keywords = "终端 字体 导入 字体文件 terminal font typeface",
                subtitle = { fontSubtitle() },
            ) { sub ->
                val custom = TerminalFont.currentName(this)
                val items = if (custom != null) {
                    arrayOf(
                        getString(R.string.settings_term_font_import),
                        getString(R.string.settings_term_font_reset),
                    )
                } else {
                    arrayOf(getString(R.string.settings_term_font_import))
                }
                AlertDialog.Builder(this)
                    .setTitle(R.string.settings_term_font)
                    .setItems(items) { _, w ->
                        if (w == 0) {
                            // MIME uses */*: many file apps don't give ttf the correct MIME, pinning it would
                            // prevent selection
                            fontPicker.launch(PickerActivity.intent(this, getString(R.string.settings_term_font)))
                        } else {
                            TerminalFont.clear(this)
                            sub.text = fontSubtitle()
                        }
                    }
                    .setNegativeButton(R.string.dialog_cancel, null)
                    .show()
            },
            actionDef(
                "term_colors", R.string.settings_term_colors,
                desc = getString(R.string.settings_term_colors),
                keywords = "终端 配色 颜色 主题 termux 颜色方案 terminal colors scheme palette",
                subtitle = { colorsSubtitle() },
            ) { _ ->
                TermColors.showPicker(
                    this,
                    { colorsPicker.launch(PickerActivity.intent(this, getString(R.string.settings_term_colors))) },
                    { build() },
                )
            },
            switchDef(
                "index_properties_use", R.string.index_properties_use,
                getString(R.string.index_use_complete),
                keywords = "索引 属性 使用索引 加速 文件属性 index properties use generate",
                get = { com.twig.app.index.ScanExclusionSettings.propertiesUseIndex(this) },
                set = { com.twig.app.index.ScanExclusionSettings.setPropertiesUseIndex(this, it) },
            ),
            switchDef(
                "index_usage_use", R.string.index_usage_use,
                getString(R.string.index_use_complete),
                keywords = "索引 空间 占用 使用索引 加速 存储分析 index usage storage use",
                get = { com.twig.app.index.ScanExclusionSettings.usageUseIndex(this) },
                set = { com.twig.app.index.ScanExclusionSettings.setUsageUseIndex(this, it) },
            ),
            actionDef(
                "scan_exclusions_common", R.string.scan_exclusions_common,
                desc = getString(R.string.scan_exclusions_settings_desc),
                keywords = "排除 忽略 目录 规则 扫描 全局 exclusions ignore twigignore scan directory",
                subtitle = { getString(R.string.scan_exclusions_settings_desc) },
            ) { _ ->
                showScanExclusions(
                    this, this, listOf(com.twig.core.XFile("file", "/", true)), commonOnly = true,
                )
            },
            switchDef(
                "scan_gitignore", R.string.scan_gitignore,
                getString(R.string.scan_exclusions_files),
                keywords = "gitignore 忽略 排除 目录 扫描 规则 exclusions ignore scan",
                get = { com.twig.app.index.ScanExclusionSettings.gitignore(this) },
                set = { com.twig.app.index.ScanExclusionSettings.setGitignore(this, it) },
            ),
            // The subtitle shows "the current order" rather than a feature description:
            // the description is in the dialog, while the order is the only state for this item.
            actionDef(
                "text_charsets", R.string.settings_text_charsets,
                desc = getString(R.string.settings_text_charsets),
                keywords = "文本 编码 字符集 乱码 解码 encoding charset text",
                subtitle = { TextCharsetPicker.subtitle(this) },
            ) { sub ->
                TextCharsetPicker.show(this) { sub.text = TextCharsetPicker.subtitle(this) }
            },
        )

        // ---------- About ----------
        val about = listOf(
            // The subtitle shows the version directly: this item is probably tapped mostly to
            // see "which version am I on", so it's best visible without tapping.
            actionDef(
                "about", R.string.settings_about,
                desc = getString(R.string.about_fork_statement),
                keywords = "关于 版本 更新 许可 许可证 开源 about version license update",
                subtitle = { versionLine() },
            ) { _ -> showAbout() },
        )

        categories = listOf(
            CategoryDef(CAT_APPEARANCE, R.string.settings_section_appearance, R.drawable.ic_settings_appearance, appearance),
            CategoryDef(CAT_LAYOUT, R.string.settings_section_layout, R.drawable.ic_settings_layout, layout),
            CategoryDef(CAT_LIST, R.string.settings_section_list, R.drawable.ic_settings_list, list),
            CategoryDef(CAT_GRID, R.string.settings_section_grid_thumbs, R.drawable.ic_settings_grid, grid),
            CategoryDef(CAT_ACTIONS, R.string.settings_section_actions, R.drawable.ic_settings_actions, actions),
            CategoryDef(CAT_MEDIA, R.string.settings_section_media, R.drawable.ic_settings_media, media),
            CategoryDef(CAT_SECURITY, R.string.settings_section_security, R.drawable.ic_settings_security, security),
            CategoryDef(CAT_ADVANCED, R.string.settings_section_advanced_terminal, R.drawable.ic_settings_advanced, advanced),
            CategoryDef(CAT_ABOUT, R.string.settings_section_about, R.drawable.ic_settings_about, about),
        )
    }

    // ---- Row construction ----

    /** Dim and disable every row whose parent switch is off, and show it why. */
    private fun applyEnabled() {
        deps.forEach { dep ->
            val on = dep.parent()
            dep.row.alpha = if (on) 1f else 0.4f
            setEnabledDeep(dep.row, on)
            dep.tag.visibility = if (on) View.GONE else View.VISIBLE
        }
    }

    private fun setEnabledDeep(v: View, on: Boolean) {
        v.isEnabled = on
        if (v is ViewGroup) for (i in 0 until v.childCount) setEnabledDeep(v.getChildAt(i), on)
    }

    /** A smaller heading *inside* the current card (app-icon menu, video player, music). */
    private fun subsection(title: String) {
        group.addView(
            TextView(this).apply {
                text = title
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(color(R.color.text_secondary))
                setPadding(dp(16), dp(12), dp(16), dp(2))
            },
        )
        skipNextDivider = true
    }

    /**
     * Rows that only make sense with a parent switch on: indent them, dim them while the
     * parent is off, and put a plain "off" tag in the row (a value that is only greyed out
     * reads as an ordinary unselected setting).
     */
    private fun dependent(row: View, parent: () -> Boolean) {
        row.setPaddingRelative(
            row.paddingStart + dp(18), row.paddingTop, row.paddingEnd, row.paddingBottom,
        )
        val tag = TextView(this).apply {
            text = getString(R.string.settings_dependent_off)
            textSize = 11f
            setTextColor(color(R.color.text_secondary))
        }
        if (row is ViewGroup) {
            // Before the switch (the row's last child), so it reads "title … off [switch]".
            val index = (row.childCount - 1).coerceAtLeast(1)
            row.addView(tag, index, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(6) })
        }
        deps += Dep(row, tag, parent)
    }

    private fun addRow(
        title: String,
        subtitle: CharSequence?,
        end: View? = null,
        onClick: (() -> Unit)? = null,
    ): Pair<LinearLayout, TextView> {
        val subView = TextView(this).apply {
            textSize = 12f
            setTextColor(color(R.color.text_secondary))
            // One line only: long descriptions used to push the title out of the row. The
            // dialog behind a row is where the full explanation lives.
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            if (subtitle == null) visibility = View.GONE else text = subtitle
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(
                LinearLayout(this@SettingsActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        TextView(this@SettingsActivity).apply {
                            text = title
                            textSize = 15f
                            setTextColor(color(R.color.text_primary))
                        },
                    )
                    addView(subView)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT).apply { weight = 1f },
            )
            end?.let {
                addView(it)
                (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8)
            }
            onClick?.let { cb -> setOnClickListener { cb() } }
        }
        // A hairline between rows inside a card, inset to align with the text. Skipped right
        // after a subsection heading so the heading stays attached to its first row.
        if (group.childCount > 0 && !skipNextDivider) {
            group.addView(View(this).apply {
                setBackgroundColor(color(R.color.palette_divider))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1),
                ).apply { marginStart = dp(16) }
            })
        }
        skipNextDivider = false
        group.addView(row)
        return row to subView
    }

    private fun switchRow(
        title: String,
        subtitle: String?,
        get: () -> Boolean,
        set: (Boolean) -> Unit,
        parent: (() -> Boolean)? = null,
    ): View {
        val sw = SwitchCompat(this).apply {
            isChecked = get()
            setOnCheckedChangeListener { _, v -> set(v) }
        }
        val (row, _) = addRow(title, subtitle, sw) { if (sw.isEnabled) sw.toggle() }
        if (parent != null) dependent(row, parent)
        return row
    }

    private fun choiceRow(
        title: String,
        options: Array<out CharSequence>,
        get: () -> Int,
        set: (Int) -> Unit,
    ): View {
        lateinit var subRef: TextView
        val (row, sub) = addRow(title, options[get().coerceIn(0, options.size - 1)], chevronView()) {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(options, get()) { dlg, w ->
                    set(w)
                    subRef.text = options[w]
                    dlg.dismiss()
                }
                .setNegativeButton(R.string.dialog_cancel, null)
                .show()
        }
        subRef = sub
        return row
    }

    // ---- Privileged access (root / Shizuku) ----

    /**
     * Title + a description, used as the custom title for dialogs that need both a
     * description and a choice list. Hand-written layout, consistent with the rest
     * of this page (no preference library, no XML).
     */
    private fun dialogHeader(title: String, note: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(4))
        addView(
            TextView(this@SettingsActivity).apply {
                text = title
                textSize = 19f
                setTextColor(color(R.color.text_primary))
            },
        )
        addView(
            TextView(this@SettingsActivity).apply {
                text = note
                textSize = 13f
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(8), 0, 0)
            },
        )
    }

    /**
     * The status is reported by the **actual uid obtained**, not by the mode the user
     * picked — the Shizuku service itself can be started by adb (shell, uid 2000)
     * or by root (uid 0), so the same "Shizuku" option has completely different
     * capabilities on different devices; hard-coding "runs as shell" would lie.
     */
    private fun privilegedSubtitle(): String = when {
        Privileged.active == Privileged.ROOT -> getString(R.string.priv_state_root)
        Privileged.active == Privileged.SHIZUKU && Privileged.uid == 0 ->
            getString(R.string.priv_state_shizuku_root)
        Privileged.active == Privileged.SHIZUKU ->
            getString(R.string.priv_state_shizuku, Privileged.uid)
        else -> getString(R.string.priv_state_off)
    }

    /**
     * ★ Authorisation must happen here, driven by this user action: Android 10+
     * blocks starting Activities from the background, so Magisk's authorisation
     * dialog cannot pop up from the background and degrades to a notification —
     * appearing as "tapped and nothing happened".
     */
    private fun choosePrivileged(mode: Int, sub: TextView) {
        // Each branch leaves a trace: the cases that exit in the pre-checks used to only
        // show a toast, leaving logcat blank when investigating, so we couldn't tell
        // "user didn't tap" from "tapped but blocked at the first check".
        Log.i(PRIV_TAG, "choose(mode=$mode) ${Privileged.diagnostics(this)}")
        if (mode == Privileged.OFF) {
            Privileged.disable(this)
            sub.text = privilegedSubtitle()
            return
        }
        if (mode == Privileged.SHIZUKU) {
            if (!Privileged.shizukuInstalled(this)) {
                Log.w(PRIV_TAG, "choose: shizuku not installed")
                Toast.makeText(this, R.string.priv_shizuku_not_installed, Toast.LENGTH_LONG).show()
                return
            }
            if (!Privileged.shizukuRunning()) {
                Log.w(PRIV_TAG, "choose: shizuku binder not alive")
                Toast.makeText(this, R.string.priv_err_shizuku_absent, Toast.LENGTH_LONG).show()
                return
            }
            if (!Privileged.shizukuGranted()) {
                Log.i(PRIV_TAG, "choose: not granted yet, requesting")
                requestShizuku(sub)
                return
            }
        }
        connectPrivileged(mode, sub)
    }

    /** Shizuku's authorisation result comes back asynchronously; remove the listener once used to avoid stacking them across settings page visits. */
    private fun requestShizuku(sub: TextView) {
        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                Shizuku.removeRequestPermissionResultListener(this)
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    connectPrivileged(Privileged.SHIZUKU, sub)
                } else {
                    Toast.makeText(this@SettingsActivity, R.string.priv_err_shizuku_denied, Toast.LENGTH_LONG).show()
                }
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        runCatching { Shizuku.requestPermission(SHIZUKU_REQ) }
            .onSuccess { Log.i(PRIV_TAG, "requestPermission sent") }
            .onFailure {
                Log.w(PRIV_TAG, "requestPermission threw", it)
                Shizuku.removeRequestPermissionResultListener(listener)
                Toast.makeText(this, "${getString(R.string.priv_err_shizuku_failed)}\n\n$it", Toast.LENGTH_LONG).show()
            }
    }

    /** [Privileged.enable] blocks until the user finishes the authorisation dialog, so it must run on a background thread. */
    private fun connectPrivileged(mode: Int, sub: TextView) {
        Toast.makeText(this, R.string.priv_connecting, Toast.LENGTH_SHORT).show()
        Thread {
            val err = Privileged.enable(applicationContext, mode)
            val diag = if (err == null) null else Privileged.diagnostics(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                sub.text = privilegedSubtitle()
                if (err == null) {
                    Toast.makeText(this, R.string.priv_granted, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                // On failure use a dialog instead of a toast: the cause may span several lines,
                // and this is the user's only clue to investigate / report to me; a flash
                // that disappears is no clue at all.
                AlertDialog.Builder(this)
                    .setTitle(R.string.settings_privileged)
                    .setMessage("$err\n\n$diag")
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }.apply { isDaemon = true }.start()
    }

    // ---- About ----

    /**
     * The version comes from PackageManager rather than `BuildConfig` — the latter
     * requires explicitly enabling `buildFeatures.buildConfig` to generate an entire
     * class, not worth it for two fields (Connections is the same story).
     * `versionName` is nullable in the framework signature; when missing, only
     * versionCode is shown.
     */
    private fun versionLine(): String = runCatching {
        val pi = packageManager.getPackageInfo(packageName, 0)
        getString(R.string.about_version, pi.versionName ?: "", PackageInfoCompat.getLongVersionCode(pi))
    }.getOrDefault("")

    /**
     * About: version + licence + project URL. The URL can be **both opened and copied**
     * — not every device has a browser installed (the combination of a pure file
     * manager + TV box is not uncommon), so only offering "open" is a dead end.
     */
    private fun showAbout() = AboutDialog.show(this)

    private fun actionRow(
        title: String,
        subtitle: String,
        parent: (() -> Boolean)? = null,
        onClick: (TextView) -> Unit,
    ): View {
        lateinit var subRef: TextView
        val (row, sub) = addRow(title, subtitle, chevronView()) { onClick(subRef) }
        subRef = sub
        if (parent != null) dependent(row, parent)
        return row
    }
}
