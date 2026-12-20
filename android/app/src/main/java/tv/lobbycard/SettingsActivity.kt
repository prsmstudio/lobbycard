package tv.lobbycard

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.os.SystemClock
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

import tv.lobbycard.Cinema.orange
import tv.lobbycard.Cinema.charcoal
import tv.lobbycard.Cinema.muted
import tv.lobbycard.Cinema.white

// Replace with the public repository URL before publishing.
private const val PROJECT_URL = "https://github.com/OWNER/lobbycard"
private const val SUPPORT_URL = "https://example.org/lobbycard/ko-fi"

private fun Activity.immersive() {
    window.setFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
        android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
    @Suppress("DEPRECATION")
    window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
}

private fun Activity.showFile(image: ImageView, file: File, displayWidth: Int) {
    image.tag = file.name
    Wallpapers.previews.execute {
        if (image.tag != file.name) return@execute
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        options.apply {
            inJustDecodeBounds = false
            inSampleSize = 1
            while (outWidth / (inSampleSize * 2) >= displayWidth) inSampleSize *= 2
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeFile(file.path, options)
        runOnUiThread { if (!isDestroyed && bitmap != null && image.tag == file.name) image.setImageBitmap(bitmap) }
    }
}

class SettingsActivity : Activity() {
    private var refreshListsUi: (() -> Unit)? = null
    private val inter by lazy { resources.getFont(R.font.inter_medium) }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    /** Orange-on-grey QR frame: rounded grey tile, no white card. */
    private fun qrImage(side: Int): ImageView = ImageView(this).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Pairing.qrLight)
            cornerRadius = dp(12).toFloat()
        }
        clipToOutline = true
    }.also { it.layoutParams = LinearLayout.LayoutParams(side, side) }
    private fun LinearLayout.put(view: View, height: Int, gap: Int = 0) {
        addView(view, LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(gap) })
    }
    private fun label(value: String, size: Int, color: Int = white) = TextView(this).apply {
        typeface = inter
        textSize = size.toFloat()
        text = value
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun button(value: CharSequence) = Button(this).apply {
        text = value
        isAllCaps = false
        typeface = inter
        textSize = 15f
        setPadding(0,0,0,0)
        Cinema.button(this)
    }
    private fun navigation() = button("").apply {
        Cinema.button(this, true)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(dp(12), 0, dp(8), 0)
    }
    private fun section(value: String) = label(value, 12, Color.rgb(200, 191, 192)).apply {
        setPadding(dp(12), 0, 0, 0)
    }
    private fun roundedBox(fill: Int, radius: Int, strokeColor: Int? = null) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }
    private fun linkRow(value: String, icon: Int = 0, action: () -> Unit) = button(value).apply {
        Cinema.button(this, true)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        textSize = 15f
        setPadding(dp(12), 0, dp(8), 0)
        setTextColor(android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_pressed),
                intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(charcoal, charcoal, orange)))
        if (icon != 0) icons(icon)
        setOnClickListener { action() }
    }
    private fun openUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }.onFailure {
            Toast.makeText(this, "No browser available to open the link.", Toast.LENGTH_SHORT).show()
        }
    }

    /** Draw remote-key tokens (arrows and OK) as small circular keycaps inline. */
    private fun navHint(value: String): CharSequence {
        val out = android.text.SpannableStringBuilder()
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch in "←→↑↓") {
                val start = out.length
                out.append(ch)
                out.setSpan(KeySpan(ch.toString()), start, out.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                i++
            } else if (value.startsWith("OK", i) &&
                (i == 0 || !value[i - 1].isLetterOrDigit()) &&
                (i + 2 >= value.length || !value[i + 2].isLetterOrDigit())) {
                val start = out.length
                out.append("OK")
                out.setSpan(KeySpan("OK"), start, out.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                i += 2
            } else {
                out.append(ch)
                i++
            }
        }
        return out
    }

    private fun providerIcon(provider: String) = when (provider) {
        "TMDB" -> R.drawable.service_tmdb
        "Trakt" -> R.drawable.service_trakt
        "Simkl" -> R.drawable.service_simkl
        "Jellyfin" -> R.drawable.service_jellyfin
        "MDBList" -> R.drawable.service_mdblist
        "Letterboxd" -> R.drawable.service_letterboxd
        "Plex" -> R.drawable.service_plex
        else -> R.drawable.wallpaper
    }

    private fun Button.service(source: Source, arrow: Int = 0) {
        icons(providerIcon(source.provider), arrow)
    }
    private fun Button.icons(icon: Int, arrow: Int = 0) {
        compoundDrawablePadding = dp(10)
        compoundDrawableTintList = textColors
        setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, arrow, 0)
    }

    @SuppressLint("GestureBackNavigation")
    private inner class Menu(title: String)
        : android.app.Dialog(this@SettingsActivity) {
        var onBack: (() -> Unit)? = null
        private var backCallback: Any? = null
        /** Rounded card that stays a fixed size; the header and footer never scroll. */
        private val card = CinemaColumn(this@SettingsActivity).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(charcoal)
                cornerRadius = dp(15).toFloat()
            }
            setPadding(dp(24), dp(18), dp(24), dp(24))
            clipChildren = true
            clipToPadding = true
            put(label(title, 21), 38)
        }
        private val scroll = ScrollView(this@SettingsActivity).apply {
            isFillViewport = true
            clipChildren = true
            clipToPadding = true
        }
        /** Scrollable body; callers add options here with [put]. */
        val panel = CinemaColumn(this@SettingsActivity).apply {
            clipChildren = false
            clipToPadding = false
        }
        /** Fixed footer for hints and Done/action buttons. */
        val footer = CinemaColumn(this@SettingsActivity).apply {
            visibility = View.GONE
        }
        init {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.apply {
                setBackgroundDrawableResource(android.R.color.transparent)
                setElevation(0f)
                addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                    addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            }
            scroll.addView(panel, FrameLayout.LayoutParams(-1, -2))
            card.addView(scroll, LinearLayout.LayoutParams(-1, -2))
            card.addView(footer, LinearLayout.LayoutParams(-1, -2))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                setOnKeyListener { _, keyCode, event ->
                    if (keyCode != android.view.KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
                    if (event.action == android.view.KeyEvent.ACTION_UP) {
                        if (onBack != null) goBack() else dismiss()
                    }
                    true
                }
            }
        }
        /** Pin a view below the scrolling body so it never scrolls out of view. */
        fun pin(view: View, height: Int, gap: Int = 0) {
            footer.visibility = View.VISIBLE
            footer.addView(view, LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(gap) })
        }
        fun goBack() {
            val action = onBack
            onBack = null
            dismiss()
            action?.invoke()
        }
        override fun dismiss() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                (backCallback as? android.window.OnBackInvokedCallback)?.let {
                    onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
                }
                backCallback = null
            }
            super.dismiss()
        }
        fun open(initial: View?, width: Int = 380, height: Int = -2) {
            val metrics = resources.displayMetrics
            val widthPx = minOf(dp(width), metrics.widthPixels - dp(32))
            val maxHeight = (metrics.heightPixels * 0.88f).toInt()
            setContentView(card)
            val fixed = when {
                height > 0 -> height.coerceAtMost(maxHeight)
                else -> {
                    scroll.layoutParams = LinearLayout.LayoutParams(-1, -2)
                    card.measure(
                        View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
                    if (card.measuredHeight >= maxHeight) maxHeight else 0
                }
            }
            if (fixed > 0) scroll.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            show()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val callback = android.window.OnBackInvokedCallback {
                    if (onBack != null) goBack() else dismiss()
                }
                onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
                backCallback = callback
            }
            window?.apply {
                setLayout(widthPx, if (fixed > 0) fixed else ViewGroup.LayoutParams.WRAP_CONTENT)
                attributes = attributes.apply {
                    dimAmount = 0.58f
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) blurBehindRadius = dp(24)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setBackgroundBlurRadius(dp(24))
            }
            card.requestLayout()
            initial?.requestFocus()
        }
    }

    private val providerNames get() = Source.entries.map { it.provider }.distinct()
    private fun sourcesFor(provider: String) = Source.entries.filter { it.provider == provider }
    private fun sourceFor(provider: String) = sourcesFor(provider).first()
    private fun sourceLabel(source: Source): String =
        if (source == Source.LETTERBOXD_LIST)
            Wallpapers.prefs(this).getString("letterboxdListTitle", "").orEmpty().ifBlank { "Letterboxd list" }
        else source.label
    private fun mediaOptions(provider: String) =
        MediaFilter.entries.joinToString(", ") { it.labelFor(provider) }

    private fun loadLetterboxdLists(callback: (List<LetterboxdListRef>) -> Unit) {
        Wallpapers.worker.execute {
            val lists = runCatching {
                val c = applicationContext
                if (!Vault.configured(c)) emptyList() else {
                    val keys = Vault.load(c)
                    if (keys.letterboxd == null) emptyList() else Catalog(keys).letterboxdLists()
                }
            }.onFailure {
                android.util.Log.w("Lobbycard", "Letterboxd lists failed: ${it.javaClass.simpleName} ${it.message}")
            }.getOrDefault(emptyList())
            runOnUiThread { if (!isDestroyed) callback(lists) }
        }
    }

    private fun accountState(provider: String, saved: Boolean) = if (!saved) when (provider) {
        "TMDB" -> "Set up"
        "Trakt", "Simkl" -> "Connect"
        "Jellyfin", "Plex" -> "Sign in"
        "MDBList" -> "Set key"
        "Letterboxd" -> "Set username"
        else -> "Set up"
    } else when (provider) {
        "TMDB" -> "Saved"
        "Trakt", "Simkl", "Plex" -> "Connected"
        "Jellyfin" -> "Signed in"
        "MDBList" -> "Saved"
        "Letterboxd" -> "Username saved"
        else -> "Saved"
    }

    private fun loadSaved(callback: (Set<String>) -> Unit) {
        val names = providerNames
        Wallpapers.worker.execute {
            val saved = runCatching {
                val c = applicationContext
                if (!Vault.configured(c)) emptySet() else {
                    val keys = Vault.load(c)
                    names.mapNotNull { provider ->
                        val source = Source.entries.firstOrNull { it.provider == provider } ?: return@mapNotNull null
                        if (keys.account(source) != null) provider else null
                    }.toSet()
                }
            }.getOrElse { setOf(Source.TRENDING.provider) }
            runOnUiThread { if (!isDestroyed) callback(saved) }
        }
    }

    private fun manageAccountFor(provider: String, saved: Boolean, done: (String) -> Unit,
                                 onBack: (() -> Unit)? = null) {
        when (provider) {
            "Trakt", "Simkl" -> trackingAccount(provider, saved, done, onBack)
            "Plex" -> plexAccount(saved, done, onBack)
            else -> providerAccess(provider, saved, done, onBack)
        }
    }

    private fun chooseSource(current: Source, currentMedia: MediaFilter,
                             focusProvider: String? = null,
                             select: (Source, MediaFilter) -> Unit) {
        val dialog = Menu("Library source")
        val panel = dialog.panel
        var initial: View? = null
        val preferred = focusProvider ?: current.provider
        for (provider in providerNames) {
            val options = sourcesFor(provider)
            val summary = if (provider == current.provider) sourceLabel(current) else options.first().label
            val row = navigation().apply {
                text = boxed(provider, summary)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                icons(providerIcon(provider), R.drawable.arrow_right)
            }
            panel.put(row, 48, 6)
            if (provider == preferred) initial = row
            row.setOnClickListener {
                dialog.onBack = null
                dialog.dismiss()
                providerMenu(provider, current, currentMedia, select, back = {
                    chooseSource(current, currentMedia, provider, select)
                })
            }
        }
        dialog.pin(label("", 12, muted).apply { text = navHint("OK  Open service lists") }, 30, 12)
        dialog.open(initial)
    }

    private fun providerMenu(provider: String, current: Source, currentMedia: MediaFilter,
                             select: (Source, MediaFilter) -> Unit, notice: String? = null,
                             back: (() -> Unit)? = null, focusAccount: Boolean = false) {
        loadSaved { saved ->
            if (isFinishing || isDestroyed) return@loadSaved
            val dialog = Menu(provider)
            dialog.onBack = back
            val panel = dialog.panel
            val hint = label("", 12, muted)
            val ready = Source.TRENDING.provider in saved
            val connected = provider in saved
            val available = ready || provider == Source.TRENDING.provider
            val account = navigation().apply {
                text = boxed("Account", if (!available) "Needs TMDB" else accountState(provider, connected))
                icons(R.drawable.account, R.drawable.arrow_right)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            panel.put(account, 46, 8)
            val accountHint = if (!available) "Set up TMDB first for artwork and metadata."
                else "Manage $provider access on this TV or from the lobby."
            account.setOnFocusChangeListener { _, focused -> if (focused) hint.text = navHint(accountHint) }
            account.setOnClickListener {
                if (!available) {
                    hint.text = navHint(accountHint)
                    return@setOnClickListener
                }
                dialog.onBack = null
                dialog.dismiss()
                manageAccountFor(provider, connected, { message ->
                    providerMenu(provider, current, currentMedia, select, message, back)
                }, onBack = {
                    providerMenu(provider, current, currentMedia, select, back = back,
                        focusAccount = true)
                })
            }
            var initial: View? = account
            var locked = 0
            val listHint = navHint("← → Choose ${mediaOptions(provider)}. OK selects the list.")
            val navigationHint = navHint("OK  Open lists")
            val lists = sourcesFor(provider).filter {
                it != Source.LETTERBOXD_LIST && it != Source.LETTERBOXD_TOP
            }
            for (source in lists) {
                val rowAvailable = available && (!source.requiresAccount || connected)
                val stored = runCatching {
                    MediaFilter.valueOf(Wallpapers.prefs(this@SettingsActivity)
                        .getString("media_${source.name}", MediaFilter.BOTH.name)!!)
                }.getOrDefault(MediaFilter.BOTH)
                val currentChoice = if (source == current) currentMedia else stored
                val row = ChoiceRow(this, source.label, MediaFilter.entries, currentChoice) { it.labelFor(provider) }
                if (!rowAvailable) {
                    locked++
                    row.isEnabled = false
                    row.isFocusable = false
                    row.isClickable = false
                    row.alpha = 0.38f
                    row.contentDescription = "${source.label}, needs $provider access"
                } else {
                    if (!focusAccount && source == current) initial = row
                    row.setOnFocusChangeListener { _, focused ->
                        if (focused) hint.text = listHint
                    }
                    row.changed = { hint.text = listHint }
                    row.setOnClickListener {
                        val chosen = row.choice
                        Wallpapers.prefs(this@SettingsActivity).edit()
                            .putString("media_${source.name}", chosen.name).apply()
                        dialog.onBack = null
                        dialog.dismiss()
                        select(source, chosen)
                    }
                }
                panel.put(row, 48, 6)
            }
            if (provider == "Letterboxd") {
                val activeList = LetterboxdLists.active(this@SettingsActivity)
                val officialNow = LetterboxdLists.official(this@SettingsActivity)
                val selectedOfficial = current == Source.LETTERBOXD_LIST && activeList != null &&
                    officialNow.any { it.path == activeList.path }
                val selectedMine = current == Source.LETTERBOXD_LIST && activeList != null &&
                    !selectedOfficial
                val officialRow = navigation().apply {
                    textSize = 14f
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    text = boxed("Official lists",
                        if (selectedOfficial) activeList.title else "${officialNow.size} lists")
                    icons(R.drawable.service_letterboxd, R.drawable.arrow_right)
                }
                val addedCount = LetterboxdLists.custom(this@SettingsActivity).size
                val myRow = navigation().apply {
                    textSize = 14f
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    text = boxed("My lists", when {
                        selectedMine -> activeList.title
                        addedCount > 0 -> "$addedCount added"
                        else -> "Add by URL"
                    })
                    icons(R.drawable.service_letterboxd, R.drawable.arrow_right)
                }
                if (!available) {
                    officialRow.isEnabled = false; myRow.isEnabled = false
                    officialRow.alpha = 0.38f; myRow.alpha = 0.38f
                } else {
                    officialRow.setOnFocusChangeListener { _, focused ->
                        if (focused) hint.text = navigationHint
                    }
                    myRow.setOnFocusChangeListener { _, focused ->
                        if (focused) hint.text = navigationHint
                    }
                    if (selectedOfficial && !focusAccount) initial = officialRow
                    if (selectedMine && !focusAccount) initial = myRow
                    officialRow.setOnClickListener {
                        dialog.onBack = null
                        dialog.dismiss()
                        officialListsMenu(current, currentMedia, select) {
                            providerMenu(provider, current, currentMedia, select, back = back)
                        }
                    }
                    myRow.setOnClickListener {
                        dialog.onBack = null
                        dialog.dismiss()
                        myListsMenu(current, currentMedia, connected, select) {
                            providerMenu(provider, current, currentMedia, select, back = back)
                        }
                    }
                }
                panel.put(officialRow, 48, 6)
                panel.put(myRow, 48, 6)
            }
            val defaultHint = if (locked > 0)
                "Greyed lists need $provider access. Connect above or from Manage accounts."
            else "← → Choose ${mediaOptions(provider)}. OK selects the list."
            if (initial == null || initial == account) hint.text = navHint(notice ?: defaultHint)
            dialog.pin(hint, 40, 10)
            dialog.open(initial, 430, (resources.displayMetrics.heightPixels * 0.82).toInt())
        }
    }

    /** Select from Letterboxd's cached official list feed, refreshing it in the background. */
    private fun officialListsMenu(current: Source, currentMedia: MediaFilter,
                                  select: (Source, MediaFilter) -> Unit, back: () -> Unit) {
        val dialog = Menu("Official lists")
        dialog.onBack = back
        val panel = dialog.panel
        val hint = label("", 12, muted)
        val listHint = navHint("← → Choose ${mediaOptions("Letterboxd")}. OK selects the list.")
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(rows, LinearLayout.LayoutParams(-1, -2))
        var initial: View? = null
        fun fill(lists: List<LetterboxdList>, focus: Boolean) {
            rows.removeAllViews()
            initial = null
            val active = if (current == Source.LETTERBOXD_LIST) LetterboxdLists.active(this) else null
            for (list in lists) {
                val selected = active?.path == list.path
                val saved = LetterboxdLists.media(this, list.path)
                val row = ChoiceRow(this, list.title, MediaFilter.entries, saved) {
                    it.labelFor("Letterboxd")
                }
                row.textSize = 14f
                row.setOnFocusChangeListener { _, focused -> if (focused) hint.text = listHint }
                row.changed = { hint.text = listHint }
                row.setOnClickListener {
                    val chosen = row.choice
                    LetterboxdLists.setMedia(this, list.path, chosen)
                    LetterboxdLists.select(this, list)
                    dialog.onBack = null
                    dialog.dismiss()
                    select(Source.LETTERBOXD_LIST, chosen)
                }
                rows.addView(row, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
                if (selected) initial = row
            }
            if (initial == null) initial = rows.getChildAt(0)
            if (focus) initial?.requestFocus()
        }
        fill(LetterboxdLists.official(this), false)
        dialog.pin(hint, 40, 10)
        dialog.open(initial, 480, (resources.displayMetrics.heightPixels * 0.84).toInt())
        val age = System.currentTimeMillis() - LetterboxdLists.officialUpdatedAt(this)
        if (age < 0 || age > 24 * 3600_000L) {
            Wallpapers.worker.execute {
                val fresh = runCatching {
                    val c = applicationContext
                    if (!Vault.configured(c)) emptyList() else Catalog(Vault.load(c)).officialLetterboxdLists()
                }.onFailure {
                    android.util.Log.w("Lobbycard", "Official lists refresh failed: ${it.javaClass.simpleName}")
                }.getOrDefault(emptyList())
                if (fresh.isNotEmpty()) {
                    LetterboxdLists.saveOfficial(applicationContext, fresh)
                    runOnUiThread {
                        if (!isDestroyed && dialog.isShowing) fill(LetterboxdLists.official(applicationContext), true)
                    }
                }
            }
        }
    }

    private fun shortenListTitle(title: String) =
        if (title.length > 38) title.take(37).trimEnd() + "…" else title

    /** Profile lists and URL-added lists, with an add form and phone management address. */
    private fun myListsMenu(current: Source, currentMedia: MediaFilter, hasProfile: Boolean,
                            select: (Source, MediaFilter) -> Unit, back: () -> Unit) {
        val dialog = Menu("My lists")
        dialog.onBack = back
        val panel = dialog.panel
        val footerHint = label("", 12, muted)
        val listHint = navHint("← → Choose ${mediaOptions("Letterboxd")}. OK selects the list.")
        val formHint = navHint("Paste a Letterboxd list link, then choose Add.")
        val rowTitleHint = navHint("OK  Remove this list")

        fun listRow(list: LetterboxdList): ChoiceRow<MediaFilter> {
            val active = LetterboxdLists.active(this)
            val selected = current == Source.LETTERBOXD_LIST && active?.path == list.path
            val saved = LetterboxdLists.media(this, list.path)
            val row = ChoiceRow(this, shortenListTitle(list.title), MediaFilter.entries, saved) {
                it.labelFor("Letterboxd")
            }
            row.textSize = 14f
            row.setOnFocusChangeListener { _, focused -> if (focused) footerHint.text = listHint }
            row.changed = { footerHint.text = listHint }
            row.setOnClickListener {
                val chosen = row.choice
                LetterboxdLists.setMedia(this, list.path, chosen)
                LetterboxdLists.select(this, list)
                dialog.onBack = null
                dialog.dismiss()
                select(Source.LETTERBOXD_LIST, chosen)
            }
            return row
        }

        val urlField = EditText(this).apply {
            typeface = inter
            textSize = 14f
            setTextColor(white)
            setHintTextColor(muted)
            hint = "letterboxd.com/user/list/..."
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_DONE
            Cinema.field(this)
            setSelectAllOnFocus(true)
            setOnFocusChangeListener { _, focused -> if (focused) footerHint.text = formHint }
        }
        val add = button("Add").apply {
            textSize = 14f
            setPadding(dp(8), 0, dp(8), 0)
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addView(urlField, LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(add, LinearLayout.LayoutParams(dp(84), dp(44)).apply { leftMargin = dp(8) })
        }
        panel.addView(form, LinearLayout.LayoutParams(-1, -2))
        val statusLine = label("", 12, muted).apply { maxLines = 2 }
        panel.put(statusLine, 28, 2)

        val address = ListWebServer.address(this)
        val qrSide = dp(126)
        val qr = ImageView(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val phoneInfo = CinemaColumn(this).apply {
            setPadding(dp(16), 0, 0, 0)
        }
        phoneInfo.put(label("Manage on phone", 16, white), 28)
        phoneInfo.put(label(address ?: "Not connected to Wi-Fi",
            15, if (address != null) orange else muted).apply {
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, 30, 2)
        phoneInfo.put(label(if (address != null)
            "Scan this QR code on your phone to open list management."
        else "Connect the TV to Wi-Fi to manage lists on your phone.", 12, muted).apply {
            maxLines = 2
        }, 42, 4)
        val boxFill = Color.rgb(30, 29, 37)
        val phoneBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(boxFill)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.rgb(60, 57, 68))
            }
            if (address != null) addView(qr, LinearLayout.LayoutParams(qrSide, qrSide))
            addView(phoneInfo, LinearLayout.LayoutParams(0, -2, 1f))
        }
        panel.put(phoneBox, 150, 10)
        if (address != null) {
            Wallpapers.worker.execute {
                val result = runCatching {
                    // Encode the TV's management address so a phone can scan it.
                    Bitmap.createBitmap(
                        Pairing("manage", address, "", "", 0, 0)
                            .qrPixels(qrSide, Pairing.qrDark, boxFill),
                        qrSide, qrSide, Bitmap.Config.ARGB_8888)
                }
                runOnUiThread {
                    if (!isDestroyed && dialog.isShowing) {
                        result.onSuccess { qr.setImageBitmap(it) }
                        result.onFailure {
                            android.util.Log.w("Lobbycard", "QR code failed: ${it.javaClass.simpleName}")
                        }
                    }
                }
            }
        }

        panel.put(section("Your lists"), 26, 4)
        val profileRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(profileRows, LinearLayout.LayoutParams(-1, -2))

        panel.put(section("Added lists"), 26, 8)
        val customRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(customRows, LinearLayout.LayoutParams(-1, -2))

        val removeRow = navigation().apply {
            textSize = 14f
            text = boxed("Remove a list")
            icons(R.drawable.service_letterboxd, R.drawable.arrow_right)
        }
        panel.put(removeRow, 46, 8)

        fun rebuildCustom() {
            customRows.removeAllViews()
            val custom = LetterboxdLists.custom(this@SettingsActivity)
            if (custom.isEmpty()) {
                customRows.addView(label("No added lists yet. Paste a link above.", 12, muted),
                    LinearLayout.LayoutParams(-1, dp(26)))
            } else {
                for (list in custom) {
                    customRows.addView(listRow(list), LinearLayout.LayoutParams(-1, dp(48)).apply {
                        topMargin = dp(6)
                    })
                }
            }
            removeRow.visibility = if (custom.isEmpty()) View.GONE else View.VISIBLE
        }
        rebuildCustom()

        fun confirmRemove(list: LetterboxdList, done: () -> Unit) {
            val confirm = Menu("Remove list")
            val confirmPanel = confirm.panel
            confirmPanel.put(label("Remove “${list.title}” from My lists?", 14, muted).apply {
                maxLines = 3
            }, 64, 12)
            val cancel = button("Cancel")
            val remove = button("Remove").apply { Cinema.exclude(this) }
            confirm.pin(cancel, 46, 6)
            confirm.pin(remove, 46, 6)
            cancel.setOnClickListener { confirm.dismiss() }
            remove.setOnClickListener {
                confirm.onBack = null
                confirm.dismiss()
                done()
            }
            confirm.open(cancel, 460)
        }

        removeRow.setOnFocusChangeListener { _, focused -> if (focused) footerHint.text = rowTitleHint }
        removeRow.setOnClickListener {
            val custom = LetterboxdLists.custom(this)
            if (custom.isEmpty()) return@setOnClickListener
            val removeDialog = Menu("Remove list")
            val removePanel = removeDialog.panel
            val removeHint = label("", 12, muted)
            var removeInitial: View? = null
            for (list in custom) {
                val row = navigation().apply {
                    textSize = 14f
                    text = shortenListTitle(list.title)
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    icons(R.drawable.service_letterboxd, R.drawable.arrow_right)
                }
                removePanel.put(row, 46, 6)
                if (removeInitial == null) removeInitial = row
                row.setOnFocusChangeListener { _, focused -> if (focused) removeHint.text = rowTitleHint }
                row.setOnClickListener {
                    confirmRemove(list) {
                        LetterboxdLists.removeCustom(applicationContext, list.path)
                        removeDialog.dismiss()
                        rebuildCustom()
                        statusLine.text = "Removed “${list.title}”."
                        if (dialog.isShowing) {
                            if (removeRow.visibility == View.VISIBLE) removeRow.requestFocus()
                            else add.requestFocus()
                        }
                    }
                }
            }
            removeDialog.pin(removeHint, 36, 10)
            removeDialog.setOnDismissListener {
                if (!isDestroyed && dialog.isShowing && removeRow.visibility == View.VISIBLE) {
                    removeRow.post { if (dialog.isShowing) removeRow.requestFocus() }
                }
            }
            removeDialog.open(removeInitial, 460, (resources.displayMetrics.heightPixels * 0.7).toInt())
        }

        if (hasProfile) {
            val loading = label("Loading your lists…", 12, muted)
            profileRows.addView(loading, LinearLayout.LayoutParams(-1, dp(26)))
            loadLetterboxdLists { refs ->
                if (isDestroyed || !dialog.isShowing) return@loadLetterboxdLists
                profileRows.removeAllViews()
                if (refs.isEmpty()) {
                    profileRows.addView(label("No public lists found on your profile.", 12, muted),
                        LinearLayout.LayoutParams(-1, dp(26)))
                } else {
                    for (ref in refs) {
                        val list = LetterboxdList(ref.title, ref.path)
                        val row = listRow(list)
                        profileRows.addView(row, LinearLayout.LayoutParams(-1, dp(48)).apply {
                            topMargin = dp(6)
                        })
                    }
                }
            }
        } else {
            profileRows.addView(label("Set a Letterboxd username to load your profile lists.",
                12, muted), LinearLayout.LayoutParams(-1, dp(26)))
        }

        add.setOnClickListener {
            val link = urlField.text.toString().trim()
            if (link.isEmpty()) {
                statusLine.text = "Paste a Letterboxd list URL first."
                urlField.requestFocus()
                return@setOnClickListener
            }
            add.isEnabled = false
            statusLine.text = "Checking list…"
            Wallpapers.worker.execute {
                val result = runCatching {
                    val c = applicationContext
                    if (!Vault.configured(c)) throw SourceError("Set up TMDB first.")
                    val ref = Catalog(Vault.load(c)).resolveLetterboxdList(link)
                    val list = LetterboxdList(ref.title, ref.path)
                    if (!LetterboxdLists.addCustom(c, list))
                        throw SourceError("That list is already in My lists.")
                    list
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    add.isEnabled = true
                    if (!dialog.isShowing) return@runOnUiThread
                    result.onSuccess { list ->
                        urlField.setText("")
                        statusLine.text = "Added “${list.title}”."
                        rebuildCustom()
                        footerHint.text = listHint
                    }.onFailure {
                        statusLine.text = if (it is SourceError) it.message
                        else "Couldn’t add that list. Check the URL and Wi-Fi."
                    }
                }
            }
        }
        urlField.setOnEditorActionListener { _, _, _ -> add.performClick(); true }

        refreshListsUi = {
            if (!isDestroyed && dialog.isShowing) {
                rebuildCustom()
                statusLine.text = "Lists updated from your phone."
            }
        }
        dialog.setOnDismissListener {
            if (refreshListsUi != null) refreshListsUi = null
        }
        footerHint.text = listHint
        dialog.pin(footerHint, 32, 8)
        dialog.open(urlField, 500, (resources.displayMetrics.heightPixels * 0.88).toInt())
    }

    private fun manageAccounts(current: Source, saved: Set<String>,
                               focusProvider: String? = null, done: (String) -> Unit) {
        val dialog = Menu("Accounts")
        val ready = Source.TRENDING.provider in saved
        val hint = label("", 12, muted)
        var initial: View? = null
        val preferred = focusProvider ?: if (ready) current.provider else Source.TRENDING.provider
        for (provider in providerNames) {
            val source = sourceFor(provider)
            val stored = provider in saved
            val available = ready || provider == Source.TRENDING.provider
            val state = when {
                !available -> "Needs TMDB"
                else -> accountState(provider, stored)
            }
            val row = ChoiceRow(this, provider, listOf(state), state) { it }
            row.service(source)
            dialog.panel.put(row, 48, 6)
            if (preferred == provider) initial = row
            row.setOnFocusChangeListener { _, focused ->
                if (!focused) return@setOnFocusChangeListener
                hint.text = navHint(when {
                    !available -> "Set up TMDB first for artwork and metadata."
                    provider == "TMDB" -> "TMDB artwork and metadata. MDBList is a separate account."
                    stored -> "OK  Manage saved access on this TV"
                    provider == "Trakt" || provider == "Simkl" ->
                        "OK  Connect $provider on this TV" + if (BuildConfig.AUTH_ORIGIN.isNotEmpty()) " or by phone." else "."
                    provider == "Jellyfin" -> "OK  Sign in to Jellyfin on this TV."
                    provider == "Plex" -> "OK  Sign in with Plex on this TV."
                    provider == "MDBList" -> "OK  Save MDBList API key for ratings and lists."
                    provider == "Letterboxd" -> "OK  Set public Letterboxd username."
                    else -> "OK  Set up $provider."
                })
            }
            row.setOnClickListener {
                if (!available) {
                    initial?.requestFocus()
                    return@setOnClickListener
                }
                dialog.dismiss()
                manageAccountFor(provider, stored, done, onBack = {
                    manageAccounts(current, saved, provider, done)
                })
            }
        }
        dialog.pin(hint, 32, 12)
        dialog.open(initial)
    }

    private fun trackingAccount(provider: String, saved: Boolean, done: (String) -> Unit,
                                onBack: (() -> Unit)? = null) {
        val source = sourceFor(provider)
        if (!saved && BuildConfig.AUTH_ORIGIN.isNotEmpty()) {
            pair(provider, done, onBack)
            return
        }
        val menu = Menu(provider)
        menu.onBack = onBack
        val connect = button(if (saved) "Reconnect" else "Connect")
        val message = label(if (BuildConfig.AUTH_ORIGIN.isEmpty())
            "Phone activation isn’t configured in this build. Manual setup is still available."
            else "Reconnect by phone or remove this account from the TV.", 14, muted)
        menu.panel.put(message, 58)
        if (BuildConfig.AUTH_ORIGIN.isEmpty()) connect.text = "Manual setup"
        menu.pin(connect, 46, 10)
        connect.setOnClickListener {
            val reopen: () -> Unit = { trackingAccount(provider, saved, done, onBack) }
            menu.onBack = null
            menu.dismiss()
            if (BuildConfig.AUTH_ORIGIN.isEmpty()) providerAccess(provider, saved, done, reopen)
            else pair(provider, done, reopen)
        }
        if (saved) {
            val remove = button("Disconnect from TV")
            menu.pin(remove, 46, 10)
            remove.setOnClickListener {
                if (remove.text != "Confirm disconnect") {
                    remove.text = "Confirm disconnect"
                    message.text = "Remove local access? Revoke the app in $provider to end its session."
                    return@setOnClickListener
                }
                menu.setCancelable(false)
                connect.isEnabled = false
                remove.isEnabled = false
                Wallpapers.worker.execute {
                    val result = runCatching {
                        val c = applicationContext
                        Vault.save(c, Vault.load(c).replace(source, null)!!)
                        if (provider == "Simkl") simklCache(c).delete()
                    }
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        menu.dismiss()
                        done(if (result.isSuccess) "$provider disconnected from this TV." else "Couldn’t remove access.")
                    }
                }
            }
        }
        menu.open(connect)
    }

    private fun pair(provider: String, done: (String) -> Unit, onBack: (() -> Unit)? = null) {
        val source = sourceFor(provider)
        val api = Activation()
        val menu = Menu("Connect to $provider")
        menu.onBack = onBack
        menu.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val qr = qrImage(dp(146))
        val details = CinemaColumn(this)
        val url = label("", 16)
        val code = label("", 26, orange)
        val message = label("Requesting a code…", 14, muted)
        details.put(label("Scan with your phone or visit", 14, muted), 26)
        details.put(url, 28)
        details.put(label("Enter this code and approve", 14, muted), 26, 10)
        details.put(code, 44)
        menu.panel.put(LinearLayout(this).apply {
            addView(qr, LinearLayout.LayoutParams(dp(146), dp(146)))
            addView(details, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(22) })
        }, 146, 12)
        menu.panel.put(message, 48, 8)
        val retry = button("Get a new code").apply { visibility = View.GONE }
        val cancel = button("Cancel")
        menu.pin(retry, 46, 6)
        menu.pin(cancel, 46, 6)
        var active = true
        fun failed(error: Throwable) {
            code.text = ""
            qr.setImageDrawable(null)
            message.text = if (error is SourceError) error.message else "Couldn’t connect. Check your network and try again."
            retry.visibility = View.VISIBLE
            retry.requestFocus()
        }
        fun save(account: Account) {
            menu.setCancelable(false)
            cancel.isEnabled = false
            message.text = "Saving on this TV…"
            Wallpapers.worker.execute {
                val result = runCatching {
                    val c = applicationContext
                    if (provider == "Simkl") simklCache(c).delete()
                    Vault.save(c, Vault.load(c).replace(source, account)!!)
                }
                runOnUiThread {
                    if (isDestroyed || !active) return@runOnUiThread
                    menu.dismiss()
                    done(if (result.isSuccess) "$provider connected." else "Couldn’t save access on this TV.")
                }
            }
        }
        lateinit var poll: Runnable
        menu.setOnDismissListener {
            active = false
            message.removeCallbacks(poll)
            code.text = ""
        }
        retry.setOnClickListener {
            menu.onBack = null
            menu.dismiss()
            pair(provider, done, onBack)
        }
        cancel.setOnClickListener { menu.goBack() }
        var session: Pairing? = null
        var deadline = 0L
        fun waitFor(pair: Pairing) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) return failed(SourceError("Code expired. Request a new one."))
            message.text = "Waiting for approval. Code expires in ${(remaining + 59999) / 60000} min."
            message.postDelayed(poll, minOf(remaining, pair.interval * 1000L))
        }
        poll = Runnable {
            if (!active || isDestroyed || !menu.isShowing) return@Runnable
            val current = session ?: return@Runnable
            if (SystemClock.elapsedRealtime() >= deadline) return@Runnable waitFor(current)
            Wallpapers.worker.execute {
                val result = runCatching { api.poll(current) }
                runOnUiThread {
                    if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                    result.onSuccess { if (it == null) waitFor(current) else save(it) }.onFailure(::failed)
                }
            }
        }
        menu.open(cancel, 474, (resources.displayMetrics.heightPixels * 0.78).toInt())
        Wallpapers.worker.execute {
            val result = runCatching {
                val started = api.start(provider == "Trakt")
                val side = dp(146)
                started to Bitmap.createBitmap(
                    started.qrPixels(side, Pairing.qrDark, Pairing.qrLight),
                    side, side, Bitmap.Config.ARGB_8888)
            }
            runOnUiThread {
                if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                result.onSuccess { (started, bitmap) ->
                    session = started
                    deadline = SystemClock.elapsedRealtime() + started.lifetime * 1000L
                    qr.setImageBitmap(bitmap)
                    url.text = started.url.removePrefix("https://")
                    code.text = started.code
                    waitFor(started)
                }.onFailure(::failed)
            }
        }
    }

    private fun plexClientId(): String {
        val prefs = Wallpapers.prefs(this)
        prefs.getString("plexClientId", null)?.takeIf { it.isNotBlank() }?.let { return it }
        val id = UUID.randomUUID().toString()
        prefs.edit().putString("plexClientId", id).apply()
        return id
    }

    private fun plexAccount(saved: Boolean, done: (String) -> Unit,
                            onBack: (() -> Unit)? = null) {
        if (!saved) {
            pairPlex(done, onBack)
            return
        }
        val menu = Menu("Plex")
        menu.onBack = onBack
        val connect = button("Reconnect")
        val message = label("Sign in with Plex again, or remove this account from the TV.", 14, muted)
        menu.panel.put(message, 58)
        menu.pin(connect, 46, 10)
        connect.setOnClickListener {
            val reopen: () -> Unit = { plexAccount(true, done, onBack) }
            menu.onBack = null
            menu.dismiss()
            pairPlex(done, reopen)
        }
        val remove = button("Disconnect from TV")
        menu.pin(remove, 46, 10)
        remove.setOnClickListener {
            if (remove.text != "Confirm disconnect") {
                remove.text = "Confirm disconnect"
                message.text = "Remove local Plex access? Revoke the device in Plex to end its session."
                return@setOnClickListener
            }
            menu.setCancelable(false)
            connect.isEnabled = false
            remove.isEnabled = false
            Wallpapers.worker.execute {
                val result = runCatching {
                    val c = applicationContext
                    Vault.save(c, Vault.load(c).replace(Source.PLEX_LIBRARY, null)!!)
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    menu.dismiss()
                    done(if (result.isSuccess) "Plex disconnected from this TV." else "Couldn’t remove access.")
                }
            }
        }
        menu.open(connect)
    }

    private fun pairPlex(done: (String) -> Unit, onBack: (() -> Unit)? = null) {
        val api = Plex()
        val clientId = plexClientId()
        val menu = Menu("Connect to Plex")
        menu.onBack = onBack
        menu.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val qr = qrImage(dp(146))
        val details = CinemaColumn(this)
        val url = label("plex.tv/link", 16)
        val code = label("", 32, orange).apply {
            isSingleLine = true
            maxLines = 1
            letterSpacing = 0.08f
            setTextIsSelectable(false)
        }
        val message = label("Requesting a code…", 14, muted)
        details.put(label("Scan with your phone or visit", 14, muted), 26)
        details.put(url, 28)
        details.put(label("Enter this code and approve", 14, muted), 26, 10)
        details.put(code, 46)
        menu.panel.put(LinearLayout(this).apply {
            addView(qr, LinearLayout.LayoutParams(dp(146), dp(146)))
            addView(details, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(22) })
        }, 146, 12)
        menu.panel.put(message, 48, 8)
        val retry = button("Get a new code").apply { visibility = View.GONE }
        val cancel = button("Cancel")
        menu.pin(retry, 46, 6)
        menu.pin(cancel, 46, 6)
        var active = true
        fun failed(error: Throwable) {
            code.text = ""
            qr.setImageDrawable(null)
            message.text = if (error is SourceError) error.message else "Couldn’t connect. Check your network and try again."
            retry.visibility = View.VISIBLE
            retry.requestFocus()
        }
        fun save(token: String) {
            menu.setCancelable(false)
            cancel.isEnabled = false
            retry.isEnabled = false
            message.text = "Finding your Plex server…"
            Wallpapers.worker.execute {
                val result = runCatching {
                    val c = applicationContext
                    val account = api.account(clientId, token)
                    Vault.save(c, Vault.load(c).replace(Source.PLEX_LIBRARY, account)!!)
                }
                runOnUiThread {
                    if (isDestroyed || !active) return@runOnUiThread
                    result.onSuccess {
                        menu.dismiss()
                        done("Plex connected.")
                    }.onFailure {
                        menu.setCancelable(true)
                        cancel.isEnabled = true
                        retry.isEnabled = true
                        code.text = ""
                        qr.setImageDrawable(null)
                        message.text = if (it is SourceError) it.message
                            else "Couldn’t find your Plex server. Check your network and try again."
                        retry.visibility = View.VISIBLE
                        retry.requestFocus()
                    }
                }
            }
        }
        lateinit var poll: Runnable
        menu.setOnDismissListener {
            active = false
            message.removeCallbacks(poll)
            code.text = ""
        }
        retry.setOnClickListener {
            menu.onBack = null
            menu.dismiss()
            pairPlex(done, onBack)
        }
        cancel.setOnClickListener { menu.goBack() }
        var pin: PlexPin? = null
        var deadline = 0L
        fun waitFor(status: String = "") {
            if (!active || isDestroyed || !menu.isShowing) return
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) return failed(SourceError("Code expired. Request a new one."))
            message.text = if (status.isNotEmpty()) status
                else "Waiting for approval. Code expires in ${(remaining + 59999) / 60000} min."
            message.removeCallbacks(poll)
            message.postDelayed(poll, minOf(remaining, 3000L))
        }
        poll = Runnable {
            if (!active || isDestroyed || !menu.isShowing) return@Runnable
            val current = pin ?: return@Runnable
            if (SystemClock.elapsedRealtime() >= deadline) return@Runnable waitFor()
            Wallpapers.worker.execute {
                val result = runCatching { api.pollPin(clientId, current) }
                runOnUiThread {
                    if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                    result.onSuccess { token ->
                        if (token == null) waitFor() else save(token)
                    }.onFailure {
                        waitFor("Couldn’t check approval. Retrying…")
                    }
                }
            }
        }
        menu.open(cancel, 474, (resources.displayMetrics.heightPixels * 0.78).toInt())
        Wallpapers.worker.execute {
            val result = runCatching {
                val started = api.startPin(clientId)
                val side = dp(146)
                val qrPair = Pairing(started.code, started.url, "", clientId, 600, 3)
                started to Bitmap.createBitmap(
                    qrPair.qrPixels(side, Pairing.qrDark, Pairing.qrLight),
                    side, side, Bitmap.Config.ARGB_8888)
            }
            runOnUiThread {
                if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                result.onSuccess { (started, bitmap) ->
                    pin = started
                    deadline = SystemClock.elapsedRealtime() + 600_000L
                    qr.setImageBitmap(bitmap)
                    code.text = started.code
                    waitFor()
                }.onFailure(::failed)
            }
        }
    }

    private fun pairJellyfin(address: String, done: (String) -> Unit, onBack: (() -> Unit)? = null) {
        val http = okhttp3.OkHttpClient.Builder()
            .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
        val api = Jellyfin { req ->
            http.newCall(req).execute().use { response ->
                if (response.code in 401..403) throw IOException("Check the provider credentials.")
                if (!response.isSuccessful) throw IOException("Provider returned HTTP ${response.code}.")
                val body = response.body?.string() ?: throw IOException("Empty response.")
                if (body.length > 4 * 1024 * 1024) throw IOException("Response too large.")
                if (body.isBlank()) JSONObject() else JSONObject(body)
            }
        }
        val device = UUID.randomUUID().toString()
        val menu = Menu("Connect to Jellyfin")
        menu.onBack = onBack
        menu.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val code = label("", 32, orange).apply {
            isSingleLine = true
            maxLines = 1
            letterSpacing = 0.08f
            setTextIsSelectable(false)
        }
        val message = label("Requesting a code…", 14, muted)
        menu.panel.put(label("In Jellyfin on a signed-in device, open", 14, muted), 26)
        menu.panel.put(label("Settings → Quick Connect and enter", 14, muted), 26)
        menu.panel.put(code, 46)
        menu.panel.put(message, 48, 8)
        val retry = button("Get a new code").apply { visibility = View.GONE }
        val cancel = button("Cancel")
        menu.pin(retry, 46, 6)
        menu.pin(cancel, 46, 6)
        var active = true
        fun failed(error: Throwable) {
            code.text = ""
            message.text = if (error is SourceError) error.message
                else "Couldn’t reach Jellyfin. Check the URL and network, then try again."
            retry.visibility = View.VISIBLE
            retry.requestFocus()
        }
        fun save(secret: String) {
            menu.setCancelable(false)
            cancel.isEnabled = false
            retry.isEnabled = false
            message.text = "Signing in…"
            Wallpapers.worker.execute {
                val result = runCatching {
                    val account = api.loginQuickConnect(address, secret, device)
                    val c = applicationContext
                    if (!Vault.configured(c)) throw SourceError("Set up TMDB first.")
                    Vault.save(c, Vault.load(c).replace(Source.JELLYFIN, account)!!)
                }
                runOnUiThread {
                    if (isDestroyed || !active) return@runOnUiThread
                    result.onSuccess {
                        menu.dismiss()
                        done("Jellyfin connected.")
                    }.onFailure {
                        menu.setCancelable(true)
                        cancel.isEnabled = true
                        retry.isEnabled = true
                        code.text = ""
                        message.text = if (it is SourceError) it.message
                            else "Couldn’t sign in with Quick Connect. Check the server and try again."
                        retry.visibility = View.VISIBLE
                        retry.requestFocus()
                    }
                }
            }
        }
        lateinit var poll: Runnable
        menu.setOnDismissListener {
            active = false
            message.removeCallbacks(poll)
        }
        retry.setOnClickListener {
            menu.onBack = null
            menu.dismiss()
            pairJellyfin(address, done, onBack)
        }
        cancel.setOnClickListener { menu.goBack() }
        var secret: String? = null
        var deadline = 0L
        fun waitFor(status: String = "") {
            if (!active || isDestroyed || !menu.isShowing) return
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) return failed(SourceError("Code expired. Request a new one."))
            message.text = if (status.isNotEmpty()) status
                else "Waiting for approval. Code expires in ${(remaining + 59999) / 60000} min."
            message.removeCallbacks(poll)
            message.postDelayed(poll, minOf(remaining, 3000L))
        }
        poll = Runnable {
            if (!active || isDestroyed || !menu.isShowing) return@Runnable
            val current = secret ?: return@Runnable
            if (SystemClock.elapsedRealtime() >= deadline) return@Runnable waitFor()
            Wallpapers.worker.execute {
                val result = runCatching { api.pollQuickConnect(address, current, device) }
                runOnUiThread {
                    if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                    result.onSuccess { approved -> if (!approved) waitFor() else save(current) }
                        .onFailure {
                            if (it is SourceError) failed(it)
                            else waitFor("Couldn’t check approval. Retrying…")
                        }
                }
            }
        }
        menu.open(cancel, 440, (resources.displayMetrics.heightPixels * 0.78).toInt())
        Wallpapers.worker.execute {
            val result = runCatching { api.startQuickConnect(address, device) }
            runOnUiThread {
                if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                result.onSuccess { started ->
                    secret = started.secret
                    deadline = SystemClock.elapsedRealtime() + 600_000L
                    code.text = started.code
                    waitFor()
                }.onFailure(::failed)
            }
        }
    }

    private fun aboutMenu() {
        val dialog = Menu("About")
        val panel = dialog.panel
        val boxFill = Color.rgb(30, 29, 37)
        val boxStroke = Color.rgb(60, 57, 68)

        fun toast(text: String) {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        }

        val icon = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Lobbycard icon"
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(16).toFloat())
                }
            }
            clipToOutline = true
        }
        val badge = label("Up to date", 13, white).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            background = roundedBox(Color.rgb(42, 42, 48), 15)
        }
        val whatsNew = button("What’s new").apply {
            textSize = 13f
            setPadding(dp(10), 0, dp(12), 0)
            icons(R.drawable.sparkles)
            compoundDrawablePadding = dp(6)
            setOnClickListener { toast("Release notes are coming soon.") }
        }
        val pills = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(badge, LinearLayout.LayoutParams(-2, dp(30)))
            addView(whatsNew, LinearLayout.LayoutParams(-2, dp(30)).apply { leftMargin = dp(8) })
        }
        val heroText = CinemaColumn(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label("Lobbycard", 26, white), LinearLayout.LayoutParams(-1, dp(32)))
            addView(label("Version ${BuildConfig.VERSION_NAME}", 14, muted),
                LinearLayout.LayoutParams(-1, dp(22)))
            addView(pills, LinearLayout.LayoutParams(-1, dp(30)).apply { topMargin = dp(8) })
        }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = roundedBox(boxFill, 14, boxStroke)
            addView(icon, LinearLayout.LayoutParams(dp(68), dp(68)))
            addView(heroText, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(16) })
        }
        panel.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        panel.put(label(
            "Cinematic movie and TV wallpapers for Android TV. Render on your TV or connect to your own Lobbycard server.",
            13, muted).apply { maxLines = 2 }, 42, 12)

        val heart = ImageView(this).apply {
            setImageResource(R.drawable.heart)
            imageTintList = android.content.res.ColorStateList.valueOf(orange)
            contentDescription = null
        }
        val supportTitle = label("Support the project /\nRequest a feature", 17, white).apply {
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        val supportHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            addView(heart, LinearLayout.LayoutParams(dp(22), dp(22)).apply { topMargin = dp(2) })
            addView(supportTitle, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        }
        val starHint = label("", 13, muted)
        val supportLeft = CinemaColumn(this).apply {
            gravity = Gravity.TOP
            addView(supportHead, LinearLayout.LayoutParams(-1, -2))
            addView(starHint, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        fun option(name: String, symbol: Int) = label(name, 12).apply {
            setPadding(dp(6), 0, dp(6), 0)
            compoundDrawablePadding = dp(4)
            setCompoundDrawablesRelativeWithIntrinsicBounds(symbol, 0, 0, 0)
        }
        val supportOption = option("Support", R.drawable.heart)
        val githubOption = option("GitHub", R.drawable.star)
        val actionBox = CinemaColumn(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = roundedBox(boxFill, 20, boxStroke)
            addView(supportOption, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(githubOption, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val qrSide = dp(92)
        val qr = ImageView(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = roundedBox(white, 12)
            clipToOutline = true
        }
        val supportRight = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(actionBox, LinearLayout.LayoutParams(dp(100), qrSide))
            addView(qr, LinearLayout.LayoutParams(qrSide, qrSide).apply { leftMargin = dp(10) })
        }
        val support = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(supportLeft, LinearLayout.LayoutParams(0, -2, 1f))
            addView(supportRight, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
        }
        var github = false
        fun drawSelection() {
            val focused = support.isFocused
            support.background = roundedBox(if (focused) orange else Color.TRANSPARENT, 10)
            heart.imageTintList = android.content.res.ColorStateList.valueOf(if (focused) charcoal else orange)
            supportTitle.setTextColor(if (focused) charcoal else white)
            starHint.setTextColor(if (focused) charcoal else muted)
            val next = if (github) "Support on Ko-fi" else "Star on GitHub"
            starHint.text = navHint("OK  $next")
            support.contentDescription = "${if (github) "GitHub" else "Support"} QR code. OK: $next"
            for (item in listOf(supportOption, githubOption)) {
                val selected = (item === githubOption) == github
                item.background = if (selected) roundedBox(orange, 16) else null
                item.setTextColor(if (selected) charcoal else white)
                item.compoundDrawableTintList = item.textColors
            }
        }
        fun code(url: String) = Bitmap.createBitmap(
            Pairing("about", url, "", "", 0, 0).qrPixels(qrSide, charcoal, white),
            qrSide, qrSide, Bitmap.Config.ARGB_8888)
        val supportCode = code(SUPPORT_URL)
        val githubCode = code(PROJECT_URL)
        qr.setImageBitmap(supportCode)
        support.setOnFocusChangeListener { _, _ -> drawSelection() }
        support.setOnClickListener {
            github = !github
            qr.setImageBitmap(if (github) githubCode else supportCode)
            drawSelection()
        }
        drawSelection()
        panel.addView(support, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        val updates = linkRow("Check for updates") { toast("Update checks are coming soon.") }
        panel.put(updates, 46, 16)
        val report = linkRow("Report a bug / Share logs") { openUrl("$PROJECT_URL/issues") }
        panel.put(report, 46, 4)
        val credits = navigation().apply {
            text = "Credits & licenses"
            icons(R.drawable.info, R.drawable.arrow_right)
            setOnClickListener { aboutCreditsMenu() }
        }
        panel.put(credits, 48, 4)
        val discord = linkRow("Join our Discord", R.drawable.discord) {
            toast("Community link coming soon.")
        }
        panel.put(discord, 46, 4)

        val done = button("Done")
        dialog.pin(done, 48, 10)
        done.setOnClickListener { dialog.dismiss() }
        dialog.open(support, 560,
            (resources.displayMetrics.heightPixels * 0.86).toInt())
    }

    private fun aboutCreditsMenu() {
        val dialog = Menu("Credits & licenses")
        val panel = dialog.panel
        fun credit(text: String, height: Int) {
            panel.put(label(text, 13, muted).apply { maxLines = 3 }, height, 4)
        }
        panel.put(section("Credits"), 26, 4)
        credit("Built on Sofadrop v1.2.4 by rfmarcos (Apache License 2.0).", 34)
        credit("Projectivy wallpaper provider API based on spocky’s template.", 24)
        credit("Inter and Playfair Display fonts under the SIL Open Font License.", 34)
        credit("Service marks and icons from Simple Icons (CC0 1.0) and their respective owners.", 34)
        credit("This product uses the TMDB API but is not endorsed or certified by TMDB.", 34)
        panel.put(section("License"), 26, 12)
        panel.put(label("Lobbycard is free software licensed under the Apache License 2.0.",
            13, muted).apply { maxLines = 3 }, 46, 4)
        val done = button("Done")
        dialog.pin(done, 48, 10)
        done.setOnClickListener { dialog.goBack() }
        dialog.open(done, 460, (resources.displayMetrics.heightPixels * 0.84).toInt())
    }

    private fun providerAccess(provider: String, saved: Boolean, done: (String) -> Unit,
                               onBack: (() -> Unit)? = null) {
        val dialog = Menu("$provider access")
        dialog.onBack = onBack
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val panel = dialog.panel
        fun field(hintText: String, secret: Boolean = true, uri: Boolean = false) = EditText(this).apply {
            hint = hintText
            setTextColor(white)
            setHintTextColor(muted)
            textSize = 15f
            setSingleLine()
            inputType = when {
                uri -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
            Cinema.field(this)
            panel.put(this, 46, 10)
        }
        val source = sourceFor(provider)
        val tmdb = provider == "TMDB"
        val jelly = provider == "Jellyfin"
        val mdb = provider == "MDBList"
        val letter = provider == "Letterboxd"
        val client = field(when {
            tmdb -> "TMDB API key or read token"
            jelly -> "http://192.168.1.20:8096"
            mdb -> "MDBList API key"
            letter -> "Letterboxd public username"
            else -> "$provider client ID"
        }, secret = tmdb || mdb, uri = jelly)
        val username = if (jelly) field("Jellyfin username", secret = false) else null
        val access = when {
            jelly -> field("Jellyfin password")
            tmdb || mdb || letter -> null
            provider == "Trakt" -> field("Public Trakt username", secret = false)
            provider == "Simkl" -> field("Simkl access token")
            else -> field("Access token")
        }
        val message = label(when {
            jelly -> "Use HTTPS or a trusted home network. Approve Quick Connect on a signed-in Jellyfin device."
            tmdb -> "This product uses the TMDB API but is not endorsed or certified by TMDB."
            mdb -> "Used for the MDBList account lists and ratings on this TV."
            letter -> "Public username only. Reads Letterboxd’s public RSS feed."
            provider == "Trakt" -> "History, Watchlist and Favorites share this account."
            provider == "Simkl" -> "History and Plan to Watch share this account."
            else -> ""
        }, 12, muted)
        if (jelly) {
            val quick = button("Quick Connect")
            panel.put(quick, 46, 10)
            quick.setOnClickListener {
                val url = client.text.toString().trim()
                if (url.isBlank()) {
                    message.text = "Enter the Jellyfin server URL first."
                    client.requestFocus()
                    return@setOnClickListener
                }
                val reopen = { providerAccess(provider, saved, done, onBack) }
                dialog.onBack = null
                dialog.dismiss()
                pairJellyfin(url, done, reopen)
            }
        }
        val save = button(if (jelly) "Sign in" else if (saved) "Replace saved access" else "Save on this TV")
        val remove = button(if (tmdb) "Remove all saved access" else "Remove $provider access")
        dialog.pin(message, 44, 6)
        dialog.pin(save, 46, 8)
        if (saved) dialog.pin(remove, 46, 8)
        fun update(account: Account?, user: String = "") {
            if (jelly && account != null) message.text = "Signing in…"
            save.isEnabled = false
            remove.isEnabled = false
            dialog.setCancelable(false)
            Wallpapers.worker.execute {
                val result = runCatching {
                    val c = applicationContext
                    if (tmdb && account == null) Vault.clear(c)
                    else {
                        val old = if (Vault.configured(c)) Vault.load(c) else {
                            val fresh = Credentials(requireNotNull(account).client,
                                if (mdb) account.client else "")
                            if (!tmdb) throw SourceError("Set up TMDB first.")
                            fresh
                        }
                        val next = when {
                            jelly && account != null ->
                                old.replace(source, Catalog(old).jellyfin.login(account.client, user, account.access))!!
                            tmdb -> old.replace(Source.TRENDING, Account(requireNotNull(account).client, old.ratings))!!
                            else -> old.replace(source, account)!!
                        }
                        if (provider == "Simkl") simklCache(c).delete()
                        Vault.save(c, next)
                    }
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    dialog.setCancelable(true)
                    result.onSuccess {
                        dialog.dismiss()
                        val text = when {
                            account == null -> "Access removed. Cached wallpapers remain available."
                            tmdb -> "TMDB access saved."
                            mdb -> "MDBList account saved."
                            letter -> "Letterboxd username saved."
                            else -> "Access saved. Generate a preview to use Standalone."
                        }
                        done(text)
                    }.onFailure {
                        save.isEnabled = true
                        remove.isEnabled = true
                        message.text = when {
                            jelly -> "Couldn’t sign in. Check the URL, account and connection."
                            it is SourceError && !it.message.isNullOrBlank() -> it.message!!
                            else -> "Couldn’t update Android Keystore."
                        }
                    }
                }
            }
        }
        save.setOnClickListener {
            val key = client.text.toString().trim()
            val value = access?.text?.toString()?.trim().orEmpty()
            when {
                key.isBlank() -> client.requestFocus()
                jelly -> {
                    val user = username!!.text.toString().trim()
                    if (user.isBlank()) username.requestFocus()
                    else update(Account(key, access?.text?.toString().orEmpty()), user)
                }
                letter && !key.matches(Regex("[A-Za-z0-9_-]{1,64}")) -> {
                    message.text = "Enter a valid Letterboxd username."
                    client.requestFocus()
                }
                tmdb || mdb || letter -> update(Account(key, ""))
                value.isBlank() -> {
                    message.text = "Enter a value for ${provider}."
                    access?.requestFocus()
                }
                else -> update(Account(key, value))
            }
        }
        remove.setOnClickListener {
            if (remove.text == "Confirm removal") update(null) else remove.text = "Confirm removal"
        }
        dialog.setOnDismissListener {
            client.text.clear()
            username?.text?.clear()
            access?.text?.clear()
        }
        dialog.open(if (saved) save else client, 420,
            (resources.displayMetrics.heightPixels * 0.86).toInt())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        immersive()
        Wallpapers.worker.execute {
            runCatching { Development.provision(applicationContext) }.onFailure {
                android.util.Log.w("Lobbycard", "Provisioning failed: ${it.javaClass.simpleName}")
            }
        }
        val prefs = Wallpapers.prefs(this)
        LetterboxdLists.migrate(this)
        ListWebServer.start(applicationContext)
        ListWebServer.onChanged = {
            runOnUiThread { if (!isDestroyed) refreshListsUi?.invoke() }
        }
        var theme = Theme.valueOf(prefs.getString("theme", "COLOR")!!)
        var size = Resolution.valueOf(prefs.getString("resolution", Resolution.UHD.name)!!)
        var batch = prefs.getInt("batch", 40)
        var familyOnly = prefs.getBoolean("familyOnly", false)
        val root = LinearLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(dp(44), dp(20), dp(44), dp(20))
            gravity = Gravity.CENTER_VERTICAL
        }
        val left = CinemaColumn(this)
        val right = CinemaColumn(this).apply {
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xb91a191f.toInt())
                setStroke(1, 0x25ffffff)
                cornerRadius = dp(15).toFloat()
            }
        }
        root.addView(left, LinearLayout.LayoutParams(dp(350), -1))
        root.addView(right, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(24) })
        left.addView(FrameLayout(this).apply {
            addView(ImageView(this@SettingsActivity).apply {
                setImageResource(R.drawable.lobby_logo)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "Lobbycard"
            }, FrameLayout.LayoutParams(dp(200), dp(30), Gravity.START or Gravity.CENTER_VERTICAL))
        }, LinearLayout.LayoutParams(-1, dp(58)))
        var mode = Mode.valueOf(prefs.getString("mode", Mode.SERVER.name)!!)
        var feed = Source.valueOf(prefs.getString("source", Source.TRENDING.name)!!)
        var media = runCatching {
            MediaFilter.valueOf(prefs.getString("sourceMedia", MediaFilter.BOTH.name)!!)
        }.getOrDefault(MediaFilter.BOTH)
        if (feed == Source.LETTERBOXD_LIST) {
            LetterboxdLists.active(this)?.let { media = LetterboxdLists.media(this, it.path) }
        }
        left.put(section("Library"), 26, 10)
        val switch = navigation().apply { icons(R.drawable.mode) }
        left.put(switch, 41)
        val picker = navigation().apply {
            textSize = 14f
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val source = label("Server address", 13, muted)
        val address = EditText(this).apply {
            typeface = inter
            textSize = 16f
            setTextColor(white)
            setHintTextColor(muted)
            hint = "192.168.1.20:5000"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText(prefs.getString("address", ""))
            Cinema.field(this)
            setSelectAllOnFocus(true)
        }
        val accounts = section("Accounts")
        val access = navigation()
        // Fixed-height slot under Mode: switching modes swaps panes without moving anything else.
        val standalonePane = CinemaColumn(this).apply {
            put(picker, 41, 3)
            put(accounts, 26, 10)
            put(access, 41)
        }
        val serverPane = CinemaColumn(this).apply {
            put(source, 24, 12)
            put(address, 48, 6)
        }
        val modeSlot = FrameLayout(this).apply {
            clipChildren = false
            addView(standalonePane, FrameLayout.LayoutParams(-1, -2))
            addView(serverPane, FrameLayout.LayoutParams(-1, -2))
        }
        left.addView(modeSlot, LinearLayout.LayoutParams(-1, dp(121)))
        left.put(section("Appearance and rotation"), 26, 10)
        fun summary() = boxed("Wallpaper", theme.name, size.label)
        val style = navigation().apply {
            text = summary()
            icons(R.drawable.wallpaper, R.drawable.expand)
        }
        left.put(style, 41)
        val connect = button("Connect & preview")
        left.put(connect, 46, 12)
        val status = label("Enter your Lobbycard server’s LAN address.", 13, muted)
        left.put(status, 50, 6)
        val about = navigation().apply {
            text = "About Lobbycard"
            icons(R.drawable.info, R.drawable.arrow_right)
        }
        left.put(about, 38, 6)
        about.setOnClickListener { aboutMenu() }

        val heading = label("Wallpaper preview", 19).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val saved = label("", 12, muted).apply {
            setSingleLine(true)
            visibility = View.GONE
        }
        val counter = label("", 14)
        right.put(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addView(heading, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(12) })
            addView(saved, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(12) })
            addView(counter, LinearLayout.LayoutParams(-2, -1))
        }, 36)
        val preview = WallpaperPreview(this).apply {
            setImageResource(R.drawable.scenery)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Open full-screen wallpaper"
            isFocusable = false
            Cinema.preview(this)
        }
        right.addView(preview, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
        }
        val caption = label("Connect to preview your wallpapers.", 14, muted).apply {
            setSingleLine(true)
        }
        footer.addView(caption, LinearLayout.LayoutParams(-2, -1))
        footer.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
        fun keyCap(glyph: String) = ImageView(this).apply {
            setImageDrawable(KeyBadgeDrawable(this@SettingsActivity, glyph, 20, Cinema.white))
            contentDescription = null
        }
        fun hintLabel(text: String) = label(text, 12, muted).apply {
            setPadding(dp(5), 0, 0, 0)
        }
        val hintsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(keyCap("↑"), LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(keyCap("↓"), LinearLayout.LayoutParams(dp(20), dp(20)).apply { leftMargin = dp(2) })
            addView(hintLabel("Browse"), LinearLayout.LayoutParams(-2, -1))
            addView(keyCap("OK"), LinearLayout.LayoutParams(dp(20), dp(20)).apply { leftMargin = dp(14) })
            addView(hintLabel("Full screen"), LinearLayout.LayoutParams(-2, -1))
        }
        hintsRow.visibility = View.GONE
        footer.addView(hintsRow, LinearLayout.LayoutParams(-2, -1))
        val exclude = button("Exclude").apply {
            textSize = 13f
            setPadding(dp(10), 0, dp(10), 0)
            Cinema.exclude(this)
            compoundDrawablePadding = dp(5)
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                KeyBadgeDrawable(this@SettingsActivity, "✕", 19,
                    0xffe0a096.toInt(), 0x33e0a096), null, null, null)
        }
        exclude.visibility = View.GONE
        footer.addView(exclude, LinearLayout.LayoutParams(-2, dp(30)).apply { leftMargin = dp(14) })
        right.put(footer, 38, 8)

        fun generateLabel() = if (mode == Mode.SERVER) "Connect & preview" else
            if (batch == 1) "Generate wallpaper" else "Generate up to $batch"
        fun controls() {
            val local = mode == Mode.STANDALONE
            switch.text = boxed("Mode", if (local) "Standalone" else "Server")
            standalonePane.visibility = if (local) View.VISIBLE else View.GONE
            serverPane.visibility = if (local) View.GONE else View.VISIBLE
            picker.text = boxed(feed.provider, sourceLabel(feed), media.labelFor(feed.provider))
            picker.service(feed, R.drawable.expand)
            access.text = "Manage accounts"
            access.icons(R.drawable.account, R.drawable.arrow_right)
            connect.text = generateLabel()
            status.text = if (local) "Generate wallpapers on this TV."
                else "Enter your Lobbycard server’s LAN address."
        }
        switch.setOnClickListener {
            mode = if (mode == Mode.SERVER) Mode.STANDALONE else Mode.SERVER
            val incoming = if (mode == Mode.STANDALONE) standalonePane else serverPane
            incoming.alpha = 0f
            controls()
            incoming.animate().alpha(1f).setDuration(180).start()
        }
        picker.setOnClickListener {
            chooseSource(feed, media) { option, chosen ->
                feed = option
                media = chosen
                controls()
                status.text = if (feed.label.endsWith("History")) "Movies and series watched in the last 30 days."
                    else "Generate to apply this source."
            }
        }
        access.setOnClickListener {
            access.isClickable = false
            loadSaved { saved ->
                access.isClickable = true
                if (!isFinishing && !isDestroyed) manageAccounts(feed, saved) { controls(); status.text = it }
            }
        }
        fun showCached() {
            val excluded = prefs.getStringSet("excludedTitles", emptySet())?.toSet() ?: emptySet()
            val cards = rotationCards(prefs.all, familyOnly, excluded)
                .filter { File(Wallpapers.folder(this), it.file).isFile }
            if (cards.isEmpty()) {
                preview.tag = null
                preview.setImageResource(R.drawable.scenery)
                heading.text = "Wallpaper preview"
                saved.visibility = View.GONE
                counter.text = ""
                val savedAny = cachedCards(prefs.all).any {
                    File(Wallpapers.folder(this), it.file).isFile
                }
                caption.text = if (familyOnly && savedAny)
                    "No family-rated wallpapers saved. Apply to generate."
                else "Connect to preview your wallpapers."
                hintsRow.visibility = View.GONE
                exclude.visibility = View.GONE
                return
            }
            val cached = Resolution.valueOf(prefs.getString("resolution", Resolution.UHD.name)!!)
            saved.text = "${cards.size} saved on this TV"
            saved.visibility = View.VISIBLE
            var index = 0
            fun display() {
                val card = cards[index]
                showFile(preview, File(Wallpapers.folder(this), card.file), 960)
                heading.text = card.title
                counter.text = boxed("", "${index + 1} / ${cards.size}")
                caption.text = boxed("", prefs.getString("theme", "")!!, cached.label)
                hintsRow.visibility = View.VISIBLE
                exclude.visibility = View.VISIBLE
            }
            display()
            preview.setOnKeyListener { _, key, event ->
                if (key == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (event.action == android.view.KeyEvent.ACTION_DOWN && exclude.visibility == View.VISIBLE) {
                        exclude.requestFocus()
                        return@setOnKeyListener true
                    }
                    return@setOnKeyListener false
                }
                val delta = when (key) {
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> -1
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> 1
                    else -> return@setOnKeyListener false
                }
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    index = (index + delta + cards.size) % cards.size
                    display()
                }
                true
            }
            preview.setOnClickListener { startActivity(Intent(this, PreviewActivity::class.java).putExtra("file", cards[index].file)) }
            preview.isFocusable = true
            preview.setOnFocusChangeListener { _, focused ->
                heading.setTextColor(if (focused) orange else white)
            }
            exclude.setOnClickListener {
                val card = cards.getOrNull(index) ?: return@setOnClickListener
                val confirmDialog = Menu("Exclude wallpaper")
                val confirmPanel = confirmDialog.panel
                confirmPanel.put(label("Delete “${card.title}” and avoid generating it again?", 14, muted).apply {
                    maxLines = 2
                }, 54, 12)
                val cancel = button("Cancel")
                val confirm = button("Exclude")
                confirmDialog.pin(cancel, 46, 6)
                confirmDialog.pin(confirm, 46, 6)
                cancel.setOnClickListener { confirmDialog.dismiss() }
                confirm.setOnClickListener {
                    confirmDialog.onBack = null
                    confirmDialog.dismiss()
                    val title = card.title
                    Wallpapers.exclude(applicationContext, card.file, title)
                    if (mode == Mode.SERVER && address.text.toString().trim().isNotEmpty()) {
                        val host = address.text.toString().trim()
                        val chosenTheme = theme
                        val family = familyOnly
                        Wallpapers.worker.execute {
                            runCatching { Server(host, chosenTheme, family).exclude(title) }.onFailure {
                                android.util.Log.w("Lobbycard", "Server exclude failed: ${it.javaClass.simpleName}")
                            }
                        }
                    }
                    val last = cards.size <= 1
                    showCached()
                    status.text = "Excluded “$title”. It won’t be generated again."
                    if (last) connect.requestFocus() else preview.requestFocus()
                }
                confirmDialog.open(cancel, 460)
            }
            connect.text = generateLabel()
        }
        var running = false
        fun refresh() {
            if (running) {
                Wallpapers.stop = true
                status.text = "Stopping after this title…"
                return
            }
            if (!connect.isEnabled) return
            val host = address.text.toString().trim()
            val selected = mode
            val chosenSource = feed
            if (selected == Mode.STANDALONE && !Vault.configured(this)) {
                access.requestFocus()
                access.performClick()
                return
            }
            if (selected == Mode.SERVER && host.isEmpty()) {
                address.requestFocus()
                status.text = "Enter the server address and port."
                return
            }
            val chosen = theme
            val output = size
            status.text = if (selected == Mode.SERVER) "Loading ${theme.name}…" else "Generating ${output.label} ${theme.name} on this TV…"
            switch.isEnabled = false
            picker.isEnabled = false
            access.isEnabled = false
            running = true
            connect.text = "Cancel"
            val requested = batch
            style.isEnabled = false
            address.isEnabled = false
            Wallpapers.worker.execute {
                val result = runCatching {
                    Wallpapers.fetch(applicationContext, host, chosen, selected, chosenSource, output, requested,
                        media = media) { n ->
                        runOnUiThread { if (!isDestroyed && !Wallpapers.stop) status.text = "Generated $n of $requested…" }
                    }
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    running = false
                    connect.text = generateLabel()
                    switch.isEnabled = true
                    picker.isEnabled = true
                    access.isEnabled = true
                    style.isEnabled = true
                    address.isEnabled = true
                    connect.requestFocus()
                    result.onSuccess { showCached(); status.text = "Wallpaper preview updated." }.onFailure {
                        android.util.Log.w("Lobbycard", "$selected refresh failed: ${it.javaClass.simpleName}")
                        status.text = if (it is SourceError) it.message
                        else if (selected == Mode.STANDALONE)
                            "Couldn’t generate. Check ${chosenSource.provider} access and Wi-Fi."
                        else when (it) {
                            is IllegalArgumentException -> "Enter a host and port, e.g. 192.168.1.20:5000."
                            is IOException -> if (it.javaClass == IOException::class.java) it.message
                                else "Server unreachable. Check the address and Wi-Fi."
                            else -> "Couldn’t read the wallpaper. Check the server."
                        }
                    }
                }
            }
        }
        style.setOnClickListener {
            val dialog = Menu("Appearance and rotation")
            val panel = dialog.panel
            val themeRow = ChoiceRow(this, "Theme", Theme.entries, theme) { it.name }
            val sizeRow = ChoiceRow(this, "Resolution", Resolution.entries, size) { it.label }
            val amount = ChoiceRow(this, "Batch size", (1..100).toList(), batch, continuous = true) { it.toString() }
            val intervals = listOf(10, 30, 60, 360, 0)
            val timer = ChoiceRow(this, "Refresh titles", intervals, prefs.getInt("interval", 10)) { minutes ->
                when (minutes) {
                    0 -> "Manual"
                    60 -> "1 hour"
                    360 -> "6 hours"
                    else -> "$minutes min"
                }
            }
            val autoRow = ChoiceRow(this, "Auto-generate", listOf(12, 24, 48, 168, 0),
                prefs.getInt("autoGenerate", 24)) { hours ->
                when (hours) {
                    12 -> "Every 12 hours"
                    24 -> "Every 24 hours"
                    48 -> "Every other day"
                    168 -> "Every 7 days"
                    else -> "Off"
                }
            }
            val familyRow = ChoiceRow(this, "Family ratings", listOf(false, true), familyOnly) {
                if (it) "Family only" else "All ratings"
            }
            val done = button("Done")
            val hint = label("", 12, muted)
            fun setHint(value: String) { hint.text = navHint(value) }
            fun sizeHint() = when {
                sizeRow.choice == Resolution.UHD -> "3840 × 2160. Best detail on a 4K display."
                mode == Mode.SERVER -> "1920 × 1080. The TV downsizes the server image."
                else -> "1920 × 1080. Faster rendering and lower memory use."
            }
            fun row(button: Button, help: () -> String) {
                panel.put(button, 48, 6)
                button.setOnFocusChangeListener { _, focused -> if (focused) setHint(help()) }
            }
            row(themeRow) { "← →  Change setting        OK  Next option" }
            row(sizeRow) { sizeHint() }
            sizeRow.changed = { setHint(sizeHint()) }
            if (mode == Mode.STANDALONE) row(amount) { "← → adjusts by one. OK cycles through presets." }
            amount.setOnClickListener {
                amount.pick(listOf(1, 5, 10, 20, 40, 60, 100).firstOrNull { it > amount.choice } ?: 1)
            }
            val refreshHelp = "How often to fetch a new title for the rotation. Your launcher controls when wallpapers change."
            row(timer) { refreshHelp }
            timer.changed = { setHint(refreshHelp) }
            row(autoRow) { "How often to generate a fresh batch automatically. Off disables it." }
            autoRow.changed = { setHint("How often to generate a fresh batch automatically. Off disables it.") }
            val familyHelp = "Avoid non-family titles. Allows G, PG, TV-Y, TV-Y7, TV-G and TV-PG."
            row(familyRow) { familyHelp }
            familyRow.changed = { setHint(familyHelp) }
            dialog.pin(hint, 54, 6)
            dialog.pin(done, 48, 6)
            val doneHelp = "Timing saves now. Apply a preview to change the wallpaper."
            done.setOnFocusChangeListener { _, focused -> if (focused) setHint(doneHelp) }
            done.setOnClickListener {
                val chosenFamily = familyRow.choice
                val familyChanged = chosenFamily != familyOnly
                prefs.edit().putInt("interval", timer.choice)
                    .putInt("autoGenerate", autoRow.choice)
                    .putBoolean("familyOnly", chosenFamily).apply()
                familyOnly = chosenFamily
                dialog.dismiss()
                if (theme != themeRow.choice || size != sizeRow.choice || batch != amount.choice || familyChanged) {
                    batch = amount.choice
                    theme = themeRow.choice
                    size = sizeRow.choice
                    style.text = summary()
                    connect.text = generateLabel()
                    if (familyChanged) showCached()
                    status.text = when {
                        familyChanged && chosenFamily -> "Family ratings on. Apply to generate family-rated wallpapers."
                        familyChanged -> "Family ratings off. Apply to update the preview."
                        else -> "Apply to update the preview and wallpaper."
                    }
                    connect.requestFocus()
                }
            }
            dialog.open(themeRow, 400, (resources.displayMetrics.heightPixels * 0.86).toInt())
        }
        connect.setOnClickListener { refresh() }
        address.setOnEditorActionListener { _, _, _ -> connect.requestFocus(); false }
        setContentView(FrameLayout(this).apply {
            addView(Ambient(this@SettingsActivity))
            addView(root)
        })
        controls()
        showCached()
        if (mode == Mode.SERVER && address.text.isEmpty()) address.requestFocus() else connect.requestFocus()
    }

    override fun onDestroy() {
        refreshListsUi = null
        ListWebServer.onChanged = null
        ListWebServer.stop()
        super.onDestroy()
    }
}

class PreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        immersive()
        val name = intent.getStringExtra("file") ?: return finish()
        val view = ImageView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            setOnClickListener { finish() }
        }
        setContentView(view)
        showFile(view, File(Wallpapers.folder(this), name), resources.displayMetrics.widthPixels)
    }
}
