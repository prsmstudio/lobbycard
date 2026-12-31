package tv.lobbycard

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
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
private const val PROJECT_URL = "https://github.com/prsmstudio/lobbycard"

internal fun Activity.immersive() {
    window.setFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
        android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
    @Suppress("DEPRECATION")
    window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
}

private fun Activity.showFile(image: ImageView, name: String, streamed: Boolean, displayWidth: Int,
                              onUnavailable: () -> Unit) {
    val request = Any()
    image.tag = request
    image.setImageDrawable(null)
    val app = applicationContext
    Wallpapers.previews.execute {
        if (image.tag !== request) return@execute
        val bitmap = try {
            Wallpapers.previewFile(app, name, streamed)?.inputStream()?.use { stream ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFileDescriptor(stream.fd, null, options)
                stream.channel.position(0)
                options.inJustDecodeBounds = false
                options.inSampleSize = 1
                while (options.outWidth / (options.inSampleSize * 2) >= displayWidth) options.inSampleSize *= 2
                options.inPreferredConfig = Bitmap.Config.ARGB_8888
                BitmapFactory.decodeFileDescriptor(stream.fd, null, options)
            }
        } catch (e: IOException) {
            android.util.Log.d("Lobbycard", "Preview file unavailable: ${e.javaClass.simpleName}")
            null
        }
        runOnUiThread {
            if (isDestroyed || image.tag !== request) {
                bitmap?.recycle()
            } else if (bitmap == null) {
                onUnavailable()
            } else {
                image.setImageBitmap(bitmap)
            }
        }
    }
}

class SettingsActivity : Activity() {
    private val inter by lazy { bundledFont(R.font.inter_medium) }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    /** Unified QR code: orange modules on a dark rounded tile, no white card. */
    private fun qrImage(side: Int): ImageView = ImageView(this).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Pairing.qrTile)
            cornerRadius = dp(12).toFloat()
        }
        clipToOutline = true
    }.also { it.layoutParams = LinearLayout.LayoutParams(side, side) }

    private fun qrBitmap(url: String, side: Int, ink: Int = Pairing.qrDark, paper: Int = Pairing.qrTile): Bitmap = Bitmap.createBitmap(
        Pairing("qr", url, "", "", 0, 0).qrPixels(side, ink, paper),
        side, side, Bitmap.Config.ARGB_8888)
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
    private fun section(value: String) = label(value.uppercase(), 11, Cinema.muted).apply {
        letterSpacing = 0.08f
        setPadding(dp(12), 0, 0, 0)
    }
    private fun roundedBox(fill: Int, radius: Int, strokeColor: Int? = null) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }
    /** Keep a row's visual gap inside its fixed row pitch so list boxes clip between rows. */
    private fun Button.insetRow(insetDp: Int = 3) {
        val px = dp(insetDp)
        background = android.graphics.drawable.InsetDrawable(background, 0, px, 0, px)
    }
    private fun maxMenuHeight() = (resources.displayMetrics.heightPixels * 0.92f).toInt()
    /** How many whole rows fit in a bounded list box below fixed menu content. */
    private fun menuRowCapacity(nonScrollDp: Int, pitchDp: Int = 54): Int {
        val maxDp = maxMenuHeight().toFloat() / resources.displayMetrics.density
        return ((maxDp - nonScrollDp - 12f) / pitchDp).toInt().coerceAtLeast(1)
    }
    private fun menuBoxHeight(rows: Int, capacity: Int, pitchDp: Int = 54) =
        rows.coerceAtLeast(1).coerceAtMost(capacity) * pitchDp + 4
    private fun listsHeader() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(View(this@SettingsActivity).apply { setBackgroundColor(orange) },
            LinearLayout.LayoutParams(dp(3), dp(12)))
        addView(label("LISTS", 11, orange).apply {
            letterSpacing = 0.16f
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(-2, -1))
        addView(View(this@SettingsActivity).apply { setBackgroundColor(Cinema.edge) },
            LinearLayout.LayoutParams(0, dp(1), 1f).apply { leftMargin = dp(10) })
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
        "WeTrakr" -> R.drawable.service_wetrakr
        else -> R.drawable.wallpaper
    }

    private fun providerColorIcon(provider: String) = when (provider) {
        "TMDB" -> R.drawable.service_tmdb_color
        "Trakt" -> R.drawable.service_trakt_color
        "Simkl" -> R.drawable.service_simkl_color
        "Jellyfin" -> R.drawable.service_jellyfin_color
        "MDBList" -> R.drawable.service_mdblist_color
        "Letterboxd" -> R.drawable.service_letterboxd_color
        "Plex" -> R.drawable.service_plex_color
        "WeTrakr" -> R.drawable.service_wetrakr_color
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
    private inner class Menu(title: String, version: String? = null)
        : android.app.Dialog(this@SettingsActivity) {
        var onBack: (() -> Unit)? = null
        private var backCallback: Any? = null
        /** Rounded card that stays a fixed size; the header and footer never scroll. */
        private val card = CinemaColumn(this@SettingsActivity).apply {
            background = roundedBox(Color.rgb(23, 22, 28), 20, 0x24FFFFFF)
            setPadding(dp(24), dp(20), dp(24), dp(22))
            clipChildren = true
            clipToPadding = true
            if (version == null) put(label(title, 21), 38)
            else {
                put(label("Version $version", 13, orange), 21)
                put(label(title, 29).apply { setTypeface(inter, android.graphics.Typeface.BOLD) }, 44)
            }
        }
        private val scroll = ScrollView(this@SettingsActivity).apply {
            isFillViewport = true
            clipChildren = true
            clipToPadding = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setWillNotDraw(false)
        }
        /** Pinned body above the scrolling list (for example Account + LISTS header). */
        val top = CinemaColumn(this@SettingsActivity).apply {
            visibility = View.GONE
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
        private var boxHeightDp = 0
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
            card.addView(top, LinearLayout.LayoutParams(-1, -2))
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
        /** Pin a view above the scrolling body so it never scrolls out of view. */
        fun pinTop(view: View, height: Int, gap: Int = 0) {
            top.visibility = View.VISIBLE
            top.addView(view, LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(gap) })
        }
        /** Bound and frame the scroll area as a list box sized to whole rows. */
        fun boxScroll(heightDp: Int) {
            boxHeightDp = heightDp
            scroll.isFillViewport = false
            scroll.clipToOutline = true
            scroll.background = roundedBox(Pairing.qrTile, 12, Cinema.edge)
            scroll.setPadding(dp(3), dp(2), dp(3), dp(2))
            scroll.layoutParams = LinearLayout.LayoutParams(-1, dp(heightDp))
            scroll.requestLayout()
        }
        /** Include the box padding so the next D-pad press can leave the list. */
        fun alignListEdge(row: View) {
            // A pending arrow-scroll animation would otherwise undo the edge alignment.
            scroll.isSmoothScrollingEnabled = false
            when (row) {
                panel.getChildAt(0) -> scroll.scrollTo(0, 0)
                panel.getChildAt(panel.childCount - 1) -> scroll.scrollTo(0, panel.height)
            }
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
            val maxHeight = maxMenuHeight()
            // Pinned-only menus must not leave an empty scroll view in the D-pad path.
            if (panel.childCount == 0 && top.visibility == View.VISIBLE && boxHeightDp == 0)
                scroll.visibility = View.GONE
            setContentView(card)
            val fixed = when {
                height > 0 -> height.coerceAtMost(maxHeight)
                else -> {
                    if (boxHeightDp == 0) scroll.layoutParams = LinearLayout.LayoutParams(-1, -2)
                    card.measure(
                        View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
                    if (card.measuredHeight >= maxHeight) maxHeight else 0
                }
            }
            if (fixed > 0 && boxHeightDp == 0)
                scroll.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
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
    private val selectedLists = mutableMapOf<Source, LibraryList>()
    private fun sourceLabel(source: Source): String = selectedLists[source]?.title ?: source.label
    private fun mediaOptions(provider: String) =
        MediaFilter.entries.joinToString(", ") { it.labelFor(provider) }

    private fun accountState(provider: String, saved: Boolean) = if (!saved) when (provider) {
        "TMDB" -> "Set up"
        "Trakt", "Simkl", "WeTrakr" -> "Connect"
        "Jellyfin", "Plex" -> "Sign in"
        "MDBList" -> "Set key"
        "Letterboxd" -> "Set username"
        else -> "Set up"
    } else when (provider) {
        "TMDB" -> "Saved"
        "Trakt", "Simkl", "Plex", "WeTrakr" -> "Connected"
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
            "WeTrakr" -> wetrakrAccount(saved, done, onBack)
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
        val providers = providerNames
        for (provider in providers) {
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
        dialog.boxScroll(menuBoxHeight(providers.size, menuRowCapacity(122)))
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
            dialog.pinTop(account, 46, 8)
            dialog.pinTop(listsHeader(), 24, 6)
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
            var listRows = 0
            val listHint = navHint("← → Choose ${mediaOptions(provider)}. OK selects the list.")
            val navigationHint = navHint("OK  Open lists")
            val lists = sourcesFor(provider).filter { it != Source.LETTERBOXD_TOP }
            for (source in lists) {
                if (source.custom) {
                    val row = navigation().apply {
                        text = boxed(source.label, selectedLists[source]?.title?.take(25) ?: when (source) {
                            Source.TMDB_LIST -> "Add by URL"
                            Source.TMDB_DISCOVER -> "Custom filters"
                            Source.MDBLIST_CUSTOM, Source.LETTERBOXD_LIST -> "Public & personal"
                            Source.SIMKL_CUSTOM -> "PRO / VIP"
                            else -> "Browse"
                        })
                        textSize = 14f
                        setSingleLine()
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        icons(providerIcon(provider), R.drawable.arrow_right)
                    }
                    val canOpen = when (source) {
                        Source.TMDB_LIST, Source.TMDB_DISCOVER, Source.LETTERBOXD_LIST -> true
                        Source.TRAKT_CUSTOM -> available
                        else -> available && connected
                    }
                    if (!canOpen) {
                        locked++
                        row.isEnabled = false
                        row.isFocusable = false
                        row.alpha = 0.38f
                    } else {
                        if (!focusAccount && source == current) initial = row
                        row.setOnFocusChangeListener { _, focused -> if (focused) hint.text = navigationHint }
                        row.setOnClickListener {
                            dialog.dismiss()
                            libraryLists(source, connected, select) {
                                providerMenu(provider, current, currentMedia, select, back = back)
                            }
                        }
                    }
                    panel.put(row, 48, 6)
                    listRows++
                    continue
                }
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
                listRows++
            }
            val defaultHint = if (locked > 0)
                "Greyed lists need $provider access. Connect above or from Manage accounts."
            else "← → Choose ${mediaOptions(provider)}. OK selects the list."
            if (initial == null || initial == account) hint.text = navHint(notice ?: defaultHint)
            dialog.boxScroll(menuBoxHeight(listRows, menuRowCapacity(214)))
            dialog.pin(hint, 40, 10)
            dialog.open(initial, 460)
        }
    }

    private fun listField(hintText: String, value: String = "") = EditText(this).apply {
        typeface = inter
        textSize = 14f
        setTextColor(white)
        setHintTextColor(muted)
        hint = hintText
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_DONE
        Cinema.field(this)
        setText(value)
        setSelectAllOnFocus(true)
    }

    private fun libraryLists(source: Source, connected: Boolean, select: (Source, MediaFilter) -> Unit, back: () -> Unit) {
        val prefs = Wallpapers.prefs(this)
        var saved = LibraryList.saved(prefs, source)
        val active = selectedLists[source]
        val discover = source == Source.TMDB_DISCOVER
        val library = source == Source.PLEX_LIST || source == Source.JELLYFIN_LIST
        val dialog = Menu(if (discover) "TMDB Discover" else "${source.provider} lists")
        dialog.onBack = back
        val hint = label("", 12, muted).apply { maxLines = 2 }
        var initial: View? = null
        fun reopen() = libraryLists(source, connected, select, back)
        fun choose(item: LibraryList) {
            LibraryList.update(prefs, source, item)
            selectedLists[source] = item
            select(source, item.media)
        }
        fun listRow(item: LibraryList, parent: Menu, footer: TextView): View {
            val selected = active?.key == item.key
            val media = saved.firstOrNull { it.key == item.key }?.media ?: item.media
            val options = if (discover) listOf(media) else MediaFilter.entries
            return ChoiceRow(this, (if (selected) "✓  " else "") + item.title,
                options, media, choiceSpaceDp = 86) { it.labelFor(source.provider) }.apply {
                textSize = 14f
                setOnFocusChangeListener { _, focused ->
                    if (focused) {
                        parent.alignListEdge(this)
                        footer.text = if (discover) "OK  Select ${item.title}"
                            else "← → Choose ${mediaOptions(source.provider)}. OK selects ${item.title}."
                    }
                }
                setOnClickListener {
                    parent.dismiss()
                    choose(item.copy(media = choice))
                }
            }
        }
        fun action(name: String, help: String, click: () -> Unit) {
            val row = navigation().apply {
                text = name
                icons(providerIcon(source.provider), R.drawable.arrow_right)
                setOnFocusChangeListener { _, focused -> if (focused) hint.text = help }
                setOnClickListener { click() }
            }
            dialog.panel.put(row, 48, 6)
            if (initial == null) initial = row
        }
        fun browse(section: ListSection) {
            val page = Menu(section.label)
            page.onBack = ::reopen
            val footer = label("Loading ${source.provider} lists…", 12, muted).apply { maxLines = 2 }
            val close = button("Back").apply { setOnClickListener { page.goBack() } }
            page.boxScroll(menuBoxHeight(6, menuRowCapacity(196)))
            page.pin(footer, 40, 8)
            page.pin(close, 46, 6)
            dialog.dismiss()
            page.open(close, 490)
            Wallpapers.worker.execute {
                val result = runCatching {
                    source.browseLists(applicationContext, section)
                }
                runOnUiThread {
                    if (isDestroyed || !page.isShowing) return@runOnUiThread
                    result.onSuccess { entries ->
                        if (entries.isEmpty()) footer.setText(R.string.lists_empty)
                        var preferred: View? = null
                        for (item in entries) {
                            val row = listRow(item, page, footer)
                            page.panel.put(row, 48, 6)
                            if (preferred == null || active?.key == item.key) preferred = row
                        }
                        preferred?.requestFocus()
                    }.onFailure {
                        android.util.Log.w("Lobbycard", "${source.provider} lists failed: ${it.javaClass.simpleName}")
                        footer.text = (it as? SourceError)?.message ?: "Couldn’t load lists. Check your account and Wi-Fi."
                    }
                }
            }
        }
        if (discover) {
            action("Create a list", "Filter movies or TV series and save the search on this TV.") {
                dialog.dismiss()
                discoverForm(null, ::choose, ::reopen)
            }
        } else {
            if (!library) action("Add public list", when (source) {
                Source.SIMKL_CUSTOM -> "Enter a list ID. Simkl requires PRO or VIP."
                Source.WETRAKR_CUSTOM -> "Enter a public WeTrakr list ID."
                else -> "Paste a ${source.provider} list link using your TV keyboard."
            }) {
                dialog.dismiss()
                listLinkForm(source, ::choose, ::reopen)
            }
            for (section in source.sections(connected)) {
                val help = when {
                    section == ListSection.OFFICIAL -> "Browse six curated Letterboxd lists."
                    source == Source.SIMKL_CUSTOM -> "Your own and followed lists · Simkl PRO or VIP"
                    section == ListSection.FOLLOWED -> "Followed lists require WeTrakr VIP."
                    else -> "Browse ${source.provider} on your connected account."
                }
                action(section.label, help) { browse(section) }
            }
        }
        val fixedRows = dialog.panel.childCount
        fun showSaved() {
            dialog.panel.removeViews(fixedRows, dialog.panel.childCount - fixedRows)
            if (saved.isEmpty()) return
            dialog.panel.put(section("Saved on this TV"), 26, 8)
            for (item in saved) {
                val row = listRow(item, dialog, hint)
                dialog.panel.put(row, 48, 6)
                if (item.key == active?.key) initial = row
            }
            if (discover) action("Edit a list", "Change a saved Discover search.") {
                dialog.dismiss()
                savedListPicker("Edit a list", saved, ::reopen) { old ->
                    discoverForm(old, { item ->
                        LibraryList.update(prefs, source, item, old.key)
                        selectedLists[source] = item
                        select(source, item.media)
                    }, ::reopen)
                }
            }
            action("Remove a list", "Remove a shortcut from this TV. Your rotation stays as it is.") {
                dialog.dismiss()
                savedListPicker("Remove from this TV", saved, ::reopen) { item ->
                    LibraryList.update(prefs, source, null, item.key)
                    reopen()
                }
            }
        }
        showSaved()
        val session = PhoneLists(source, connected) {
            runOnUiThread {
                if (!isDestroyed && dialog.isShowing) {
                    saved = LibraryList.saved(prefs, source)
                    showSaved()
                    val first = if (saved.isEmpty()) 0 else fixedRows + 1
                    dialog.panel.getChildAt(first)?.requestFocus()
                    hint.setText(R.string.phone_lists_updated)
                }
            }
        }
        val address = ListWebServer.openPhone(session)
        dialog.setOnDismissListener { ListWebServer.closePhone(session) }
        dialog.pinTop(phoneCard(dialog, address, if (discover) "TMDB Discover" else "${source.provider} lists"), 150, 6)
        dialog.top.setPadding(0, 0, 0, dp(8))
        dialog.boxScroll(menuBoxHeight(4, menuRowCapacity(310)))
        dialog.pin(hint, 40, 8)
        dialog.open(initial, 490)
    }

    private fun savedListPicker(title: String, items: List<LibraryList>, back: () -> Unit, pick: (LibraryList) -> Unit) {
        val dialog = Menu(title)
        dialog.onBack = back
        for (item in items) dialog.panel.put(button(shortenListTitle(item.title)).apply {
            setOnClickListener { dialog.dismiss(); pick(item) }
        }, 48, 6)
        dialog.boxScroll(menuBoxHeight(items.size, menuRowCapacity(100)))
        dialog.open(dialog.panel.getChildAt(0), 460)
    }

    private fun listLinkForm(source: Source, choose: (LibraryList) -> Unit, back: () -> Unit) {
        val dialog = Menu("Add ${source.provider} list")
        dialog.onBack = back
        val example = source.listExample
        val link = listField(example).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val title = listField("List name (optional)")
        val media = ChoiceRow(this, "Include", MediaFilter.entries, MediaFilter.BOTH) { it.labelFor(source.provider) }
        dialog.panel.put(link, 48, 8)
        dialog.panel.put(title, 48, 6)
        dialog.panel.put(media, 48, 6)
        val hint = label("Lobbycard fetches the latest titles when you generate.", 12, muted)
        dialog.pin(hint, 40, 8)
        dialog.pin(button("Save & select").apply {
            setOnClickListener {
                val url = link.text.toString().trim()
                val name = title.text.toString()
                val choice = media.choice
                isEnabled = false
                hint.setText(R.string.checking_list)
                Wallpapers.worker.execute {
                    val result = runCatching { source.resolveLink(applicationContext, url, name, choice) }
                    runOnUiThread {
                        if (isDestroyed || !dialog.isShowing) return@runOnUiThread
                        isEnabled = true
                        result.onSuccess { item ->
                            dialog.dismiss()
                            choose(item)
                        }.onFailure { error ->
                            hint.text = (error as? SourceError)?.message ?: getString(R.string.list_address_hint, example)
                            link.requestFocus()
                        }
                    }
                }
            }
        }, 48)
        dialog.open(link, 490)
    }

    private fun discoverForm(old: LibraryList?, choose: (LibraryList) -> Unit, back: () -> Unit) {
        val previous = old?.let { Discover.read(it.key) }
        val dialog = Menu("TMDB Discover")
        dialog.onBack = back
        val panel = dialog.panel
        fun field(name: String, example: String, value: String?): EditText {
            val input = listField(example, value.orEmpty())
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(name, 14).apply { setPadding(dp(12), 0, 0, 0) }, dp(196), dp(48))
                addView(input, LinearLayout.LayoutParams(0, dp(46), 1f))
            }
            panel.put(row, 48, 6)
            return input
        }
        val title = field("List name", "Optional", old?.title)
        val kind = ChoiceRow(this, "Media", listOf(true, false), previous?.movie ?: true) {
            if (it) "Movies" else "TV series"
        }
        panel.put(kind, 48, 6)
        val sort = ChoiceRow(this, "Sort by", Discover.sorts, previous?.sort ?: Discover.sorts.first()) { it }
        panel.put(sort, 48, 6)
        fun genre(movie: Boolean) = ChoiceRow(this, "Genre", Discover.genres(movie).keys.toList(),
            previous?.genre ?: "Any") { it }.also { panel.put(it, 48, 6) }
        val movieGenre = genre(true)
        val tvGenre = genre(false)
        val language = field("Original language", "Any · e.g. en", previous?.language)
        val country = field("Country of origin", "Any · e.g. GB", previous?.country)
        val from = field("Released from", "YYYY or YYYY-MM-DD", previous?.from)
        val until = field("Released through", "YYYY or YYYY-MM-DD", previous?.until)
        val rating = field("Minimum rating", "0–10", previous?.score)
        val votes = field("Minimum votes", "Any · e.g. 500", previous?.votes)
        val cert = field("Certification", "Any · e.g. PG-13", previous?.certification)
        val region = field("Certification country", "e.g. US", previous?.region ?: "US")
        fun update() {
            movieGenre.visibility = if (kind.choice) View.VISIBLE else View.GONE
            tvGenre.visibility = if (kind.choice) View.GONE else View.VISIBLE
            (cert.parent as View).visibility = movieGenre.visibility
            (region.parent as View).visibility = movieGenre.visibility
        }
        kind.changed = ::update
        update()
        val hint = label("Leave filters blank for any value. Dates use release or first air date.", 12, muted)
        dialog.pin(hint, 36, 6)
        fun EditText.value() = text.toString().trim()
        dialog.pin(button("Save & select").apply {
            setOnClickListener {
                val filters = Discover(kind.choice, (if (kind.choice) movieGenre else tvGenre).choice,
                    sort.choice, language.value(), country.value(), from.value(), until.value(), rating.value(),
                    votes.value(), if (kind.choice) cert.value() else "", if (kind.choice) region.value() else "")
                val item = try { filters.asList(title.value()) } catch (error: SourceError) {
                    hint.text = error.message
                    return@setOnClickListener
                }
                dialog.dismiss()
                choose(item)
            }
        }, 48, 6)
        dialog.boxScroll(menuBoxHeight(6, menuRowCapacity(186)))
        dialog.open(kind, 510)
    }

    private fun shortenListTitle(title: String) =
        if (title.length > 38) title.take(37).trimEnd() + "…" else title

    private fun phoneCard(dialog: Menu, address: String?, scope: String): View {
        val qrSide = dp(126)
        val qr = qrImage(qrSide)
        val phoneInfo = CinemaColumn(this).apply {
            setPadding(dp(16), 0, 0, 0)
        }
        phoneInfo.put(label("Manage on phone", 16, white), 28)
        phoneInfo.put(label(if (address == null) "Not connected to Wi-Fi" else scope,
            15, if (address != null) orange else muted).apply {
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, 30, 2)
        phoneInfo.put(label(if (address == null) "Connect the TV to Wi-Fi to manage lists on your phone."
            else "Scan on the same network. Keep this menu open while you use your phone.",
            12, muted).apply { maxLines = 2 }, 42, 4)
        val phoneBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBox(Pairing.qrTile, 14, Color.rgb(60, 57, 68))
            if (address != null) addView(qr, LinearLayout.LayoutParams(qrSide, qrSide))
            addView(phoneInfo, LinearLayout.LayoutParams(0, -2, 1f))
        }
        if (address != null) {
            Wallpapers.worker.execute {
                val result = runCatching { qrBitmap(address, qrSide, Pairing.qrTile, Pairing.qrDark) }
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
        return phoneBox
    }

    private fun manageAccounts(current: Source, saved: Set<String>,
                               focusProvider: String? = null, done: (String) -> Unit) {
        val dialog = Menu("Accounts")
        val ready = Source.TRENDING.provider in saved
        val hint = label("", 12, muted).apply { maxLines = 2 }
        val preferred = focusProvider ?: if (ready) current.provider else Source.TRENDING.provider
        val layout = listOf(
            listOf("TMDB", "MDBList"),
            listOf("Trakt", "Simkl"),
            listOf("WeTrakr", "Letterboxd"),
            listOf("Jellyfin", "Plex")
        )
        val grid = CinemaColumn(this).apply { gravity = Gravity.TOP }
        dialog.panel.addView(grid, LinearLayout.LayoutParams(-1, -2))
        val tiles = mutableListOf<List<View>>()
        var initial: View? = null
        for ((rowIndex, providers) in layout.withIndex()) {
            if (rowIndex == 3) {
                grid.addView(View(this).apply {
                    setBackgroundColor(Cinema.edge)
                }, LinearLayout.LayoutParams(-1, dp(1)).apply {
                    topMargin = dp(7)
                    bottomMargin = dp(1)
                })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isBaselineAligned = false
                clipChildren = false
            }
            val rowTiles = mutableListOf<View>()
            for ((column, provider) in providers.withIndex()) {
                val stored = provider in saved
                val available = ready || provider == "TMDB"
                val state = if (!available) "Needs TMDB" else accountState(provider, stored)
                val tile = AccountTile(this, provider, state,
                    providerColorIcon(provider), stored && available).apply {
                    id = View.generateViewId()
                    contentDescription = "$provider, $state"
                    setOnFocusChangeListener { _, focused ->
                        if (!focused) return@setOnFocusChangeListener
                        hint.text = navHint(when {
                            !available -> "Set up TMDB first for artwork and metadata."
                            provider == "TMDB" -> "TMDB artwork and metadata. MDBList is a separate account."
                            stored -> "OK  Manage saved access on this TV"
                            provider == "Trakt" || provider == "Simkl" ->
                                "OK  Connect $provider on this TV" + if (BuildConfig.AUTH_ORIGIN.isNotEmpty()) " or by phone." else "."
                            provider == "WeTrakr" -> "OK  Connect WeTrakr with a device code."
                            provider == "Jellyfin" -> "OK  Sign in to Jellyfin on this TV."
                            provider == "Plex" -> "OK  Sign in with Plex on this TV."
                            provider == "MDBList" -> "OK  Save MDBList API key for ratings and lists."
                            provider == "Letterboxd" -> "OK  Set public Letterboxd username."
                            else -> "OK  Set up $provider."
                        })
                    }
                    setOnClickListener {
                        if (!available) {
                            hint.text = navHint("Set up TMDB first for artwork and metadata.")
                            return@setOnClickListener
                        }
                        dialog.dismiss()
                        manageAccountFor(provider, stored, done, onBack = {
                            manageAccounts(current, saved, provider, done)
                        })
                    }
                }
                row.addView(tile, LinearLayout.LayoutParams(0, dp(68), 1f).apply {
                    if (column > 0) leftMargin = dp(8)
                })
                rowTiles.add(tile)
                if (preferred == provider) initial = tile
            }
            grid.addView(row, LinearLayout.LayoutParams(-1, dp(68)).apply {
                topMargin = if (rowIndex == 0) 0 else dp(7)
            })
            tiles.add(rowTiles)
        }
        for (r in tiles.indices) {
            for (c in tiles[r].indices) {
                val self = tiles[r][c]
                val column = c
                val left = tiles[r].getOrNull(column - 1) ?: self
                val right = tiles[r].getOrNull(column + 1) ?: self
                val up = tiles.getOrNull(r - 1)?.getOrNull(column) ?: self
                val down = tiles.getOrNull(r + 1)?.getOrNull(column) ?: self
                self.nextFocusLeftId = left.id
                self.nextFocusRightId = right.id
                self.nextFocusUpId = up.id
                self.nextFocusDownId = down.id
            }
        }
        dialog.pin(hint, 40, 10)
        dialog.open(initial, 600)
    }

    private fun trackingAccount(provider: String, saved: Boolean, done: (String) -> Unit,
                                onBack: (() -> Unit)? = null) {
        val source = sourceFor(provider)
        val canPair = BuildConfig.AUTH_ORIGIN.isNotEmpty() ||
            (provider == "Trakt" && BuildConfig.TRAKT_CLIENT_ID.isNotEmpty()) ||
            (provider == "Simkl" && BuildConfig.SIMKL_CLIENT_ID.isNotEmpty())
        if (!saved && canPair) {
            pair(provider, done, onBack)
            return
        }
        if (!saved && provider == "Simkl") {
            providerAccess(provider, false, done, onBack)
            return
        }
        val menu = Menu(provider)
        menu.onBack = onBack
        val connect = button(if (saved) "Reconnect" else "Connect")
        val message = label(if (!canPair)
            "Phone activation isn’t configured in this build. Manual setup is still available."
            else "Reconnect by phone or remove this account from the TV.", 14, muted)
        menu.panel.put(message, 58)
        if (!canPair) connect.text = "Manual setup"
        menu.pin(connect, 46, 10)
        connect.setOnClickListener {
            val reopen: () -> Unit = { trackingAccount(provider, saved, done, onBack) }
            menu.onBack = null
            menu.dismiss()
            if (!canPair) providerAccess(provider, saved, done, reopen)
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

    private fun wetrakrAccount(saved: Boolean, done: (String) -> Unit,
                              onBack: (() -> Unit)? = null) {
        if (!saved) {
            wetrakrConnect(done, onBack)
            return
        }
        val menu = Menu("WeTrakr")
        menu.onBack = onBack
        val connect = button("Reconnect with device code")
        val message = label(
            "WeTrakr is connected on this TV. Trending, popular and your tracking lists use your WeTrakr app key and account.",
            14, muted).apply { maxLines = 4 }
        menu.panel.put(message, 74)
        menu.pin(connect, 46, 10)
        connect.setOnClickListener {
            menu.onBack = null
            menu.dismiss()
            wetrakrConnect(done, onBack = { wetrakrAccount(true, done, onBack) })
        }
        val remove = button("Disconnect from TV")
        menu.pin(remove, 46, 10)
        remove.setOnClickListener {
            if (remove.text != "Confirm disconnect") {
                remove.text = "Confirm disconnect"
                message.text = "Remove local WeTrakr access? You can approve this TV again at any time."
                return@setOnClickListener
            }
            menu.setCancelable(false)
            connect.isEnabled = false
            remove.isEnabled = false
            Wallpapers.worker.execute {
                val result = runCatching {
                    val c = applicationContext
                    Vault.save(c, Vault.load(c).replace(Source.WETRAKR_TRENDING, null)!!)
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    menu.dismiss()
                    done(if (result.isSuccess) "WeTrakr disconnected from this TV."
                        else "Couldn’t remove WeTrakr access.")
                }
            }
        }
        menu.open(connect, 480)
    }

    private inner class PairingPanel(private val menu: Menu, address: String = "") {
        private val tile = 146
        private val side = dp(tile)
        val qr = qrImage(side)
        val url = label(address, 16)
        val code = label("", 26, orange)
        val message = label("Requesting a code…", 14, muted)
        val retry = button("Get a new code").apply { visibility = View.GONE }
        val cancel = button("Cancel")
        val row = LinearLayout(this@SettingsActivity)

        init {
            val details = CinemaColumn(this@SettingsActivity)
            details.put(label("Scan with your phone or visit", 14, muted), 26)
            details.put(url, 28)
            details.put(label("Enter this code and approve", 14, muted), 26, 10)
            details.put(code, 44)
            row.addView(qr, LinearLayout.LayoutParams(side, side))
            row.addView(details, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(22) })
            menu.panel.put(row, tile, 12)
            menu.panel.put(message, 48, 8)
            menu.pin(retry, 46, 6)
            menu.pin(cancel, 46, 6)
            cancel.setOnClickListener { menu.goBack() }
        }

        fun bitmap(link: String) = qrBitmap(link, side)
        fun open(initial: View = cancel) =
            menu.open(initial, 474, (resources.displayMetrics.heightPixels * 0.78).toInt())
    }

    private fun pairServer(address: String, onPaired: () -> Unit, onCancel: () -> Unit) {
        val pairing = try {
            ServerPairing(address)
        } catch (error: IllegalArgumentException) {
            onCancel()
            return
        }
        val menu = Menu("Pair this TV")
        menu.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val ui = PairingPanel(menu)
        val message = ui.message
        val retry = ui.retry
        val cancel = ui.cancel
        val device = serverDeviceName(Build.MODEL)
        var active = true
        var verifier = newPairingVerifier()
        var pairingId: String? = null
        var deadline = 0L
        lateinit var poll: Runnable
        fun failed(error: Throwable) {
            if (!active || isDestroyed) return
            android.util.Log.w("Lobbycard", "Server pairing failed: ${error.javaClass.simpleName}: ${error.message}")
            pairingId = null
            message.removeCallbacks(poll)
            ui.qr.setImageDrawable(null)
            ui.code.text = ""
            retry.visibility = View.VISIBLE
            retry.isEnabled = true
            cancel.isEnabled = true
            message.text = when {
                error is SourceError -> error.message?.takeIf { it.isNotBlank() }
                    ?: "Couldn’t pair with the server."
                error is IOException -> "Couldn’t reach the server. Check the HTTPS address and Wi-Fi."
                else -> "Couldn’t pair with the server. Check the HTTPS address and network."
            }
            if (menu.isShowing) retry.requestFocus()
        }
        fun save(token: String) {
            pairingId = null
            message.removeCallbacks(poll)
            ui.qr.setImageDrawable(null)
            ui.code.text = ""
            retry.visibility = View.GONE
            cancel.isEnabled = false
            message.text = "Saving pairing on this TV…"
            Wallpapers.worker.execute {
                val result = runCatching { ServerTokens.save(applicationContext, address, token) }
                runOnUiThread {
                    if (isDestroyed || !active) return@runOnUiThread
                    result.onSuccess {
                        active = false
                        menu.onBack = null
                        menu.dismiss()
                        onPaired()
                    }.onFailure { failed(SourceError("Couldn’t save pairing on this TV.")) }
                }
            }
        }
        fun waitFor() {
            if (!active || isDestroyed || !menu.isShowing) return
            pairingId?.let {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0) {
                    failed(SourceError("Pairing code expired. Get a new code."))
                } else {
                    message.text = "Enter this code under Pair TV in the server gallery."
                    message.removeCallbacks(poll)
                    message.postDelayed(poll, minOf(remaining, 3000L))
                }
            }
        }
        poll = Runnable {
            if (!active || isDestroyed || !menu.isShowing) return@Runnable
            val id = pairingId ?: return@Runnable
            if (SystemClock.elapsedRealtime() >= deadline) {
                failed(SourceError("Pairing code expired. Get a new code."))
                return@Runnable
            }
            val current = verifier
            Wallpapers.worker.execute {
                val result = runCatching { pairing.poll(id, current) }
                runOnUiThread {
                    if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                    result.onSuccess { token ->
                        if (token == null) waitFor() else save(token)
                    }.onFailure(::failed)
                }
            }
        }
        fun begin() {
            pairingId = null
            verifier = newPairingVerifier()
            message.removeCallbacks(poll)
            ui.row.visibility = View.VISIBLE
            ui.qr.setImageDrawable(null)
            ui.code.text = ""
            retry.visibility = View.GONE
            cancel.isEnabled = true
            cancel.requestFocus()
            message.text = "Requesting a pairing code…"
            val current = verifier
            Wallpapers.worker.execute {
                val result = runCatching {
                    val started = pairing.start(device, current)
                    started to ui.bitmap(pairing.base.toString().trimEnd('/'))
                }
                runOnUiThread {
                    if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                    result.onSuccess { (started, bitmap) ->
                        pairingId = started.id
                        deadline = SystemClock.elapsedRealtime() + started.expiresIn * 1000L
                        ui.qr.setImageBitmap(bitmap)
                        ui.url.text = pairing.base.toString().removePrefix("https://").trimEnd('/')
                        ui.code.text = started.code
                        waitFor()
                    }.onFailure(::failed)
                }
            }
        }
        menu.onBack = { if (active) onCancel() }
        menu.setOnDismissListener {
            active = false
            message.removeCallbacks(poll)
            ui.code.text = ""
        }
        retry.setOnClickListener { begin() }
        menu.open(cancel, 474, (resources.displayMetrics.heightPixels * 0.78).toInt())
        begin()
    }

    private fun wetrakrConnect(done: (String) -> Unit, onBack: (() -> Unit)? = null) {
        val api = WeTrakrApi()
        val menu = Menu("Connect to WeTrakr")
        val embedded = BuildConfig.WETRAKR_CLIENT_ID
        menu.onBack = onBack
        menu.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val panel = menu.panel
        val client = EditText(this).apply {
            typeface = inter
            textSize = 14f
            setTextColor(white)
            setHintTextColor(muted)
            hint = "WeTrakr app client ID (API key)"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            isSaveEnabled = false
            Cinema.field(this)
            if (embedded.isEmpty()) panel.put(this, 44, 10)
        }
        if (embedded.isEmpty()) panel.put(label(
            "Create an app in WeTrakr (Settings → API) to get a client ID. This TV then shows a code to approve.",
            12, muted).apply { maxLines = 2 }, 34)
        val ui = PairingPanel(menu)
        val connect = ui.retry
        val message = ui.message
        val cancel = ui.cancel
        if (embedded.isEmpty()) {
            ui.row.visibility = View.GONE
            message.text = "Enter your WeTrakr app client ID to begin."
            connect.text = "Get device code"
            connect.visibility = View.VISIBLE
        }
        var active = true
        var device: WeTrakrDevice? = null
        var deadline = 0L
        lateinit var poll: Runnable
        fun failed(error: Throwable) {
            if (!active || isDestroyed) return
            device = null
            ui.qr.setImageDrawable(null)
            ui.code.text = ""
            client.isEnabled = true
            connect.isEnabled = true
            connect.visibility = View.VISIBLE
            connect.text = "Get a new code"
            message.text = if (error is SourceError && !error.message.isNullOrBlank()) error.message
                else "Couldn’t connect to WeTrakr. Check the client ID and network."
            if (menu.isShowing) connect.requestFocus()
        }
        fun save(account: Account) {
            menu.setCancelable(false)
            connect.isEnabled = false
            cancel.isEnabled = false
            message.text = "Saving on this TV…"
            Wallpapers.worker.execute {
                val result = runCatching {
                    val c = applicationContext
                    Vault.save(c, Vault.load(c).replace(Source.WETRAKR_TRENDING, account)!!)
                }
                runOnUiThread {
                    if (isDestroyed || !active) return@runOnUiThread
                    menu.dismiss()
                    done(if (result.isSuccess) "WeTrakr connected."
                        else "Couldn’t save WeTrakr access on this TV.")
                }
            }
        }
        fun waitFor() {
            if (!active || isDestroyed || !menu.isShowing) return
            val current = device ?: return
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) return failed(SourceError("Code expired. Get a new code."))
            message.text = "Waiting for approval. Code expires in ${(remaining + 59999) / 60000} min."
            message.removeCallbacks(poll)
            message.postDelayed(poll, minOf(remaining, current.interval * 1000L))
        }
        poll = Runnable {
            if (!active || isDestroyed || !menu.isShowing) return@Runnable
            val current = device ?: return@Runnable
            if (SystemClock.elapsedRealtime() >= deadline)
                return@Runnable failed(SourceError("Code expired. Get a new code."))
            val clientId = embedded.ifEmpty { client.text.toString().trim() }
            Wallpapers.worker.execute {
                val result = runCatching { api.pollDevice(clientId, current) }
                runOnUiThread {
                    if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                    result.onSuccess { account ->
                        if (account == null) waitFor() else save(account)
                    }.onFailure(::failed)
                }
            }
        }
        menu.setOnDismissListener {
            active = false
            message.removeCallbacks(poll)
        }
        connect.setOnClickListener {
            val clientId = embedded.ifEmpty { client.text.toString().trim() }
            if (clientId.isBlank()) {
                message.text = "Enter your WeTrakr app client ID first."
                client.requestFocus()
                return@setOnClickListener
            }
            if (!clientId.matches(Regex("[A-Za-z0-9._-]{4,200}"))) {
                message.text = "That doesn’t look like a WeTrakr client ID."
                client.requestFocus()
                return@setOnClickListener
            }
            device = null
            ui.row.visibility = View.VISIBLE
            ui.qr.setImageDrawable(null)
            ui.code.text = ""
            client.isEnabled = false
            connect.isEnabled = false
            connect.visibility = View.GONE
            cancel.requestFocus()
            message.text = "Requesting a code…"
            Wallpapers.worker.execute {
                val result = runCatching {
                    val started = api.startDevice(clientId)
                    val scan = if (started.verificationUrl.startsWith("https://wetrakr.com/activate"))
                        "${started.verificationUrl}?code=${started.userCode}" else started.verificationUrl
                    started to ui.bitmap(scan)
                }
                runOnUiThread {
                    if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                    result.onSuccess { (started, bitmap) ->
                        device = started
                        deadline = SystemClock.elapsedRealtime() + started.lifetime * 1000L
                        ui.qr.setImageBitmap(bitmap)
                        ui.url.text = started.verificationUrl.removePrefix("https://")
                        ui.code.text = started.userCode
                        waitFor()
                    }.onFailure(::failed)
                }
            }
        }
        ui.open(if (embedded.isEmpty()) client else cancel)
        if (embedded.isNotEmpty()) connect.performClick()
    }

    private fun pair(provider: String, done: (String) -> Unit, onBack: (() -> Unit)? = null,
                     clientId: String? = null) {
        val source = sourceFor(provider)
        val api = Activation()
        val menu = Menu("Connect to $provider")
        menu.onBack = onBack
        menu.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val ui = PairingPanel(menu)
        val message = ui.message
        val retry = ui.retry
        val cancel = ui.cancel
        var active = true
        fun failed(error: Throwable) {
            ui.code.text = ""
            ui.qr.setImageDrawable(null)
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
                    if (provider == "Simkl") {
                        simklCache(c).delete()
                        Wallpapers.prefs(c).edit().putString("publicSimklClient", account.client).apply()
                    }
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
            ui.code.text = ""
        }
        retry.setOnClickListener {
            menu.onBack = null
            menu.dismiss()
            pair(provider, done, onBack, clientId)
        }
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
        ui.open()
        Wallpapers.worker.execute {
            val result = runCatching {
                val started = api.start(provider == "Trakt", clientId)
                started to ui.bitmap(started.url)
            }
            runOnUiThread {
                if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                result.onSuccess { (started, bitmap) ->
                    session = started
                    deadline = SystemClock.elapsedRealtime() + started.lifetime * 1000L
                    ui.qr.setImageBitmap(bitmap)
                    ui.url.text = started.display.removePrefix("https://")
                    ui.code.text = started.code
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
        val ui = PairingPanel(menu, "plex.tv/link")
        val message = ui.message
        val retry = ui.retry
        val cancel = ui.cancel
        var active = true
        fun failed(error: Throwable) {
            ui.code.text = ""
            ui.qr.setImageDrawable(null)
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
                        ui.code.text = ""
                        ui.qr.setImageDrawable(null)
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
            ui.code.text = ""
        }
        retry.setOnClickListener {
            menu.onBack = null
            menu.dismiss()
            pairPlex(done, onBack)
        }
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
        ui.open()
        Wallpapers.worker.execute {
            val result = runCatching {
                val started = api.startPin(clientId)
                started to ui.bitmap(started.url)
            }
            runOnUiThread {
                if (!active || isDestroyed || !menu.isShowing) return@runOnUiThread
                result.onSuccess { (started, bitmap) ->
                    pin = started
                    deadline = SystemClock.elapsedRealtime() + 600_000L
                    ui.qr.setImageBitmap(bitmap)
                    ui.code.text = started.code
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

    private fun downloadUpdate(apk: UpdateApk) {
        val dialog = Menu("Lobbycard v${apk.version}")
        val status = label("Downloading from GitHub…", 14, muted)
        val action = button("Install update").apply { visibility = View.GONE }
        val cancel = button("Cancel")
        dialog.panel.put(status, 74, 6)
        dialog.pin(action, 46, 6)
        dialog.pin(cancel, 46, 6)
        cancel.setOnClickListener { dialog.dismiss() }
        val call = ApkUpdate.request(apk)
        dialog.setOnDismissListener { call.cancel() }
        dialog.open(cancel, 440)
        val app = applicationContext
        fun active() = !isDestroyed && !isFinishing && dialog.isShowing
        Thread({
            val result = runCatching {
                ApkUpdate.download(app, apk, call) { percent ->
                    runOnUiThread {
                        if (active()) status.text = if (percent == 100) getString(R.string.update_verifying)
                            else getString(R.string.update_progress, percent)
                    }
                }
            }
            runOnUiThread {
                if (!active()) return@runOnUiThread
                action.visibility = View.VISIBLE
                cancel.setText(R.string.update_close)
                val file = result.getOrNull()
                if (file == null) {
                    status.setText(if (result.exceptionOrNull() is IllegalArgumentException)
                        R.string.update_mismatch else R.string.update_failed)
                    action.setText(R.string.update_retry)
                    action.setOnClickListener {
                        dialog.dismiss()
                        downloadUpdate(apk)
                    }
                } else {
                    status.text = getString(R.string.update_verified, apk.version)
                    action.setOnClickListener {
                        try {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                                !packageManager.canRequestPackageInstalls()) {
                                status.setText(R.string.update_permission)
                                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    android.net.Uri.parse("package:$packageName")))
                            } else if (!file.exists()) {
                                dialog.dismiss()
                                downloadUpdate(apk)
                            } else {
                                startActivity(ApkUpdate.installer(this, file))
                            }
                        } catch (_: android.content.ActivityNotFoundException) {
                            status.setText(R.string.update_unsupported)
                        } catch (_: SecurityException) {
                            status.setText(R.string.update_blocked)
                        }
                    }
                }
                action.requestFocus()
            }
        }, "lobbycard-apk").start()
    }

    private fun aboutMenu() {
        val dialog = Menu("About")
        val panel = dialog.panel
        val boxFill = Cinema.groupFill
        val boxStroke = Cinema.groupStroke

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
        val badge = label("Checking for updates…", 12, white).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            background = roundedBox(Color.rgb(42, 42, 48), 14)
        }
        val version = label("Version ${BuildConfig.VERSION_NAME}", 13, muted)
        val whatsNew = button("What’s new").apply {
            textSize = 12f
            icons(R.drawable.sparkles)
            compoundDrawablePadding = dp(5)
        }
        val whatsNewDot = NewDot(this)
        fun updateWhatsNewDot() {
            val unseen = NewChanges.unseenWhatsNew(
                Wallpapers.prefs(this@SettingsActivity).getString(NewChanges.PREFS_WHATS_NEW_SEEN, ""))
            whatsNewDot.visibility = if (unseen) View.VISIBLE else View.GONE
            whatsNew.setPadding(dp(8), 0, dp(if (unseen) 20 else 10), 0)
            whatsNew.contentDescription = if (unseen) "What’s new, new changes" else "What’s new"
        }
        updateWhatsNewDot()
        val whatsNewFrame = FrameLayout(this).apply {
            addView(whatsNew, FrameLayout.LayoutParams(-2, dp(28)))
            addView(whatsNewDot, FrameLayout.LayoutParams(dp(12), dp(12),
                Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(4) })
        }
        val pills = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(badge, LinearLayout.LayoutParams(-2, dp(28)))
            addView(whatsNewFrame, LinearLayout.LayoutParams(-2, dp(28)).apply { leftMargin = dp(6) })
        }
        val heroText = CinemaColumn(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label("Lobbycard", 24, white), LinearLayout.LayoutParams(-1, dp(30)))
            addView(version, LinearLayout.LayoutParams(-1, dp(18)))
            addView(pills, LinearLayout.LayoutParams(-1, dp(28)).apply { topMargin = dp(6) })
        }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedBox(boxFill, 14, boxStroke)
            addView(icon, LinearLayout.LayoutParams(dp(60), dp(60)))
            addView(heroText, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) })
        }
        panel.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        panel.put(label(
            "Cinematic movie and TV wallpapers for Android TV. Render on your TV or connect to your own Lobbycard server.",
            12, muted).apply { maxLines = 2 }, 36, 6)

        val githubText = CinemaColumn(this).apply {
            addView(label("Lobbycard on GitHub", 16, white).apply {
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.star, 0, 0, 0)
                compoundDrawablePadding = dp(8)
                compoundDrawableTintList = android.content.res.ColorStateList.valueOf(orange)
            })
            addView(label("Scan with your phone to view the project.", 12, muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        val qrSide = dp(84)
        val qr = qrImage(qrSide).apply {
            contentDescription = "GitHub QR code"
            setImageBitmap(qrBitmap(PROJECT_URL, qrSide))
        }
        val github = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox(boxFill, 14, boxStroke)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(githubText, LinearLayout.LayoutParams(0, -2, 1f))
            addView(qr, LinearLayout.LayoutParams(qrSide, qrSide).apply { leftMargin = dp(12) })
        }
        panel.addView(github, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        val updates = linkRow("Check for updates") { }
        panel.put(updates, 42, 8)
        val download = button("").apply { visibility = View.GONE }
        panel.put(download, 42, 4)
        val credits = navigation().apply {
            text = "Credits & licenses"
            icons(R.drawable.info, R.drawable.arrow_right)
            setOnClickListener { aboutCreditsMenu() }
        }
        panel.put(credits, 42, 2)

        val done = button("Done")
        dialog.pin(done, 42, 6)
        done.setOnClickListener { dialog.dismiss() }

        var checking = false
        fun render(result: UpdateCheck) {
            val available = result.available && result.latest != null
            badge.text = when {
                available -> "Update v${result.latest} available"
                result.latest != null -> "Up to date · v${result.current}"
                result.error == "unavailable" -> "Update check unavailable"
                result.error == "rate limited" -> "Update check rate limited"
                else -> "Couldn’t check updates"
            }
            badge.setTextColor(if (available) orange else white)
            badge.background = roundedBox(
                if (available) Color.rgb(62, 36, 22) else Color.rgb(42, 42, 48), 14,
                if (available) orange else null)
            version.text = UpdateChecker.statusLine(result)
            updates.contentDescription = UpdateChecker.statusLine(result)
            val apk = result.apk
            if (apk != null && BuildConfig.BUILD_TYPE == "release") {
                download.text = getString(R.string.update_download, apk.version)
                download.visibility = View.VISIBLE
                download.setOnClickListener { downloadUpdate(apk) }
            } else {
                download.visibility = View.GONE
            }
        }
        fun check(announce: Boolean) {
            if (checking) {
                if (announce) toast("Checking for updates…")
                return
            }
            checking = true
            download.visibility = View.GONE
            updates.isEnabled = false
            badge.text = "Checking for updates…"
            badge.setTextColor(white)
            badge.background = roundedBox(Color.rgb(42, 42, 48), 14)
            UpdateChecker.refresh(applicationContext) { result ->
                checking = false
                if (isDestroyed || !dialog.isShowing) return@refresh
                updates.isEnabled = true
                render(result)
                if (download.visibility == View.VISIBLE && (announce || done.hasFocus())) download.requestFocus()
                if (announce) toast(when {
                    result.available && result.latest != null ->
                        if (BuildConfig.BUILD_TYPE != "release") "Release APKs can’t update Lobbycard Test."
                        else "Select Download & install to update Lobbycard."
                    result.latest != null -> "Lobbycard ${result.current} is up to date."
                    result.error == "unavailable" -> "Update check unavailable right now."
                    result.error == "rate limited" -> "GitHub is rate limiting update checks. Try again later."
                    else -> "Couldn’t check for updates. Check the network."
                })
            }
        }
        updates.setOnClickListener { check(true) }
        whatsNew.setOnClickListener {
            whatsNewMenu {
                val edit = Wallpapers.prefs(this@SettingsActivity).edit()
                    .putString(NewChanges.PREFS_WHATS_NEW_SEEN, NewChanges.notesVersion())
                if (NewChanges.appearanceHasNew()) {
                    edit.putString(NewChanges.PREFS_APPEARANCE_SEEN, NewChanges.APPEARANCE_VERSION)
                }
                edit.apply()
                updateWhatsNewDot()
                refreshNewDots?.invoke()
            }
        }
        dialog.open(done, 560)
        check(false)
    }

    /** Keep these notes with the installed build so they also work offline. */
    private fun whatsNewMenu(onSeen: () -> Unit = {}) {
        val notesVersion = NewChanges.notesVersion()
        val dialog = Menu("What’s new", notesVersion)
        fun feature(icon: Int, title: String, description: String) {
            val iconBox = FrameLayout(this).apply {
                background = roundedBox(Color.rgb(53, 35, 27), 10)
            }
            iconBox.addView(ImageView(this).apply {
                setImageResource(icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageTintList(android.content.res.ColorStateList.valueOf(orange))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            val text = CinemaColumn(this).apply {
                gravity = Gravity.TOP
                addView(label(title, 16).apply { setTypeface(inter, android.graphics.Typeface.BOLD) },
                    LinearLayout.LayoutParams(-1, -2))
                addView(label(description, 13, muted).apply { maxLines = 3 },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(dp(11), dp(10), dp(12), dp(10))
                background = roundedBox(Cinema.groupFill, 14, Cinema.groupStroke)
                addView(iconBox, LinearLayout.LayoutParams(dp(34), dp(34)))
                addView(text, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
            }
            dialog.panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        // Notes stay per release; update them with NewChanges.NOTES_VERSION for the next release.
        when (notesVersion) {
            "1.2.1" -> {
                feature(R.drawable.countdown, "Count down to release day",
                    "Find cinema dates, digital releases and TV premieres by region.")
                feature(R.drawable.mode, "Where to watch",
                    "Group service logos before or after ratings, one per service.")
                feature(R.drawable.star, "Choose backup ratings",
                    "Set separate minimums for movies and TV. Pick which providers can fill missing spots in Customize look → Rating fallback.")
                feature(R.drawable.wallpaper, "Clearer artwork and scores",
                    "Title logos keep their colors. Labels have more room, and Rotten Tomatoes shows only the scores it has.")
            }
            "1.2.2" -> {
                feature(R.drawable.star, "Style your rating boxes",
                    "Choose frosted, regular, clear or liquid glass, or keep just the outline. Release dates and streaming logos match.")
                feature(R.drawable.mode, "Adjust the glass",
                    "Round the corners, set the effect strength and choose a bright or dark tint.")
                feature(R.drawable.wallpaper, "Preview the details",
                    "Open Customize look → Rating boxes for a close-up or full preview. Find size and name controls in Size & labels.")
            }
            "1.3.0" -> {
                feature(R.drawable.mode, "A clearer Settings screen",
                    "Mode, Library, Accounts and Appearance now sit in grouped rows with blue dots for unseen changes.")
                feature(R.drawable.star, "Refined Liquid glass",
                    "Every box in a row shares one glass tint, so the first badge no longer stands out from the rest.")
                feature(R.drawable.wallpaper, "Calmer focus",
                    "Selected rows and buttons highlight in orange without growing past their cards.")
            }
            "1.4.0" -> {
                feature(R.drawable.wallpaper, "Artwork only",
                    "Open Appearance → Customize look and turn on Artwork only for a full-screen image. Turn it off to restore your settings.")
                feature(R.drawable.mode, "Choose what stays visible",
                    "Hide titles and details with Show information, or turn off Gradient for full brightness without edge fading.")
                feature(R.drawable.sparkles, "Fine-tune the backdrop",
                    "With Gradient on, select Adjustments to change artwork size, shading and Color grain. Save and generate to apply.")
            }
            "1.5.0" -> {
                feature(R.drawable.screensaver, "Lobbycard as your screensaver",
                    "Play saved wallpapers with crossfades, timing and shuffle. Open Screensaver → Set up on TV for Android TV settings and the Google TV guide.")
                feature(R.drawable.wallpaper, "More backdrops per title",
                    "Choose up to five images per title or one random image in Rotation. Batch size limits the total. In Server mode, update the server to 1.5.0 first.")
                feature(R.drawable.countdown, "A new settings layout",
                    "Appearance holds your look and resolution. Rotation holds batch size, refresh and family ratings. Preview the screensaver from its own row.")
            }
            "1.6.0" -> {
                feature(R.drawable.wallpaper, "Follow the highlighted title",
                    "Turn on Rotation → Follow focused title to show artwork as you browse Projectivy. Return to apps to resume rotation. Server mode needs server 1.6.0.")
                feature(R.drawable.mode, "Prepare channels in advance",
                    "Open Rotation → Channels and allow TV listings. Choose Watch Next or channels by app, then prepare 3, 5, 10 or 15 titles per channel.")
                feature(R.drawable.countdown, "Set the focus delay",
                    "Choose Instant or wait up to 500 ms before switching artwork. The default 300 ms skips titles as you scroll.")
            }
            "1.6.1" -> {
                feature(R.drawable.wallpaper, "Use your own lists",
                    "Add public lists from MDBList, TMDB and tracking services, or browse account lists and Plex or Jellyfin collections under Library.")
                feature(R.drawable.mode, "Build a TMDB Discover search",
                    "Save filters for movies or TV series. Choose genre, language, country, dates, rating and more.")
                feature(R.drawable.sparkles, "Manage lists from your phone",
                    "Scan the QR code in a list menu to save lists on the TV. Letterboxd now uses the same layout.")
            }
            "1.7.0" -> {
                feature(R.drawable.server, "On-demand server playback",
                    "Open Mode → Storage, choose On demand, then generate on the server. Download all is still the default.")
                feature(R.drawable.wallpaper, "Same 4K artwork, less TV storage",
                    "Lobbycard prepares up to four images first. Projectivy and the screensaver fetch the rest as they play.")
                feature(R.drawable.screensaver, "Keep playing offline",
                    "The TV keeps up to eight recent wallpapers to rotate if the server is unavailable.")
            }
            "1.7.1" -> {
                feature(R.drawable.wallpaper, "Textless backdrops in Artwork only",
                    "When a title has textless artwork, Lobbycard uses it without filling extra slots with images that contain text. Generate again to update your wallpapers.")
            }
            else -> {
                feature(R.drawable.wallpaper, "On-demand preview fix",
                    "The preview reloads the selected wallpaper if it left the cache. If the server is offline, the preview shows an unavailable message.")
            }
        }
        val done = button("Done").apply { setOnClickListener { dialog.dismiss() } }
        dialog.pin(done, 48, 12)
        onSeen()
        dialog.open(done, 588)
    }

    private fun aboutCreditsMenu() {
        val dialog = Menu("Credits & licenses")
        val panel = dialog.panel
        fun group(title: String, vararg lines: String) {
            val card = CinemaColumn(this).apply {
                background = roundedBox(Color.rgb(30, 29, 37), 14, Color.rgb(60, 57, 68))
                setPadding(dp(12), dp(8), dp(12), dp(8))
                addView(label(title, 15, orange))
                for (line in lines) {
                    addView(label(line, 13, muted),
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
                }
            }
            panel.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        group("Code credits",
            "Built on Sofadrop v1.2.4 by rfmarcos (Apache License 2.0).",
            "Projectivy wallpaper provider template by spocky.")
        group("Fonts & icons",
            "Inter and Playfair Display · SIL Open Font License",
            "Simple Icons · CC0 1.0. Trademarks belong to their respective owners.")
        group("Movie & TV data",
            "This product uses the TMDB API but is not endorsed or certified by TMDB.",
            "Movie, TV and anime data from Simkl. Trakt and Simkl marks belong to their owners.",
            "Ratings via MDBList. Verified Hot movie list by Kometa on MDBList.",
            "Streaming, rental and purchase availability by JustWatch via TMDB.",
            "Rotten Tomatoes®, Tomatometer® and Popcornmeter™ are trademarks of Fandango.")
        group("Lobbycard license", "Apache License 2.0")
        val done = button("Done")
        dialog.pin(done, 48, 10)
        done.setOnClickListener { dialog.goBack() }
        dialog.open(done, 560)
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            isSaveEnabled = false
            Cinema.field(this)
            panel.put(this, 46, 10)
        }
        val source = sourceFor(provider)
        val tmdb = provider == "TMDB"
        val jelly = provider == "Jellyfin"
        val mdb = provider == "MDBList"
        val letter = provider == "Letterboxd"
        val simkl = provider == "Simkl"
        val client = field(when {
            tmdb -> "TMDB API key or read token"
            jelly -> "http://192.168.1.20:8096"
            mdb -> "MDBList API key"
            letter -> "Letterboxd public username"
            simkl -> "Simkl Client ID (AUTH V2)"
            else -> "$provider client ID"
        }, secret = tmdb || mdb, uri = jelly)
        if (simkl) client.setText(Wallpapers.prefs(this).getString("publicSimklClient", "").orEmpty())
        val username = if (jelly) field("Jellyfin username", secret = false) else null
        val access = when {
            jelly -> field("Jellyfin password")
            tmdb || mdb || letter || simkl -> null
            provider == "Trakt" -> field("Public Trakt username", secret = false)
            else -> field("Access token")
        }
        val message = label(when {
            jelly -> "Use HTTPS or a trusted home network. Approve Quick Connect on a signed-in Jellyfin device."
            tmdb -> "This product uses the TMDB API but is not endorsed or certified by TMDB."
            mdb -> "Used for the MDBList account lists and ratings on this TV."
            letter -> "Public username only. Reads Letterboxd’s public RSS feed."
            provider == "Trakt" -> "History, Watchlist and Favorites share this account."
            simkl -> "Enter your public AUTH V2 Client ID, then approve the TV code on Simkl."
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
        val save = button(when {
            jelly -> "Sign in"
            simkl -> "Connect with code"
            saved -> "Replace saved access"
            else -> "Save on this TV"
        })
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
                simkl -> {
                    if (!key.matches(Regex("[A-Za-z0-9_-]{4,128}"))) {
                        message.text = "Enter a valid Simkl AUTH V2 Client ID."
                        client.requestFocus()
                    } else if (!Vault.configured(applicationContext)) {
                        message.text = "Set up TMDB first."
                    } else {
                        dialog.dismiss()
                        pair(provider, done, onBack, key)
                    }
                }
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
        dialog.open(if (saved) save else client, 420)
    }

    private var confirmExit: (() -> Unit)? = null
    private var syncListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var updateCheck: (() -> Unit)? = null
    private var refreshNewDots: (() -> Unit)? = null

    // API 33+ registers an OnBackInvokedCallback only while the job is active.
    private fun ratingControls(panel: CinemaColumn, hint: TextView, movie: Boolean,
                               current: () -> Look, backups: Boolean = false, update: (Look) -> Unit): View {
        val split = ChoiceRow(this, "Rotten Tomatoes", listOf(false, true), current().splitRt(movie)) {
            if (it) "Split" else "Combined"
        }
        if (!backups) panel.put(split, 48, 2)
        fun activeKeys() = if (backups) current().backups else current().ratings(movie)
        fun allKeys() = if (backups) activeKeys() + (Look.BACKUP_KEYS - activeKeys().toSet()) else current().rows(movie)
        fun changeOrder(order: List<String>) {
            update(if (backups) current().copy(backups = order) else current().withRatings(movie, order))
        }
        val logos = Look.RATING_KEYS.associateWith { key ->
            val asset = when (key) {
                "rt" -> "rt1"
                "rt_critics" -> "rt-fresh"
                "rt_audience" -> "rt-hot"
                else -> key
            }
            val bitmap = assets.open("icons/$asset.png").use { BitmapFactory.decodeStream(it) }
            val factor = dp(24).toFloat() / maxOf(bitmap.width, bitmap.height)
            BitmapDrawable(resources, bitmap).apply {
                setBounds(0, 0, (bitmap.width * factor).toInt(), (bitmap.height * factor).toInt())
            }
        }
        // Reuse focusable slots. Focus follows the provider as it moves.
        val slots = List(if (backups) 5 else 4) { navigation().also { panel.put(it, 48, 2) } }
        var keys = allKeys()
        var first = 0
        fun describe(index: Int) {
            val key = keys[index]
            val tip = when {
                !backups && key == "myanimelist" && key !in activeKeys() ->
                    "OK  Auto includes anime in TMDB lists and shows available scores."
                key in activeKeys() -> "←  Move up     →  Move down     OK  Turn off"
                else -> "OK  Turn on and add to the end"
            }
            hint.text = navHint("${index + 1} / ${keys.size}     $tip")
        }
        fun display(selected: String? = null) {
            keys = allKeys()
            val index = if (selected == null) -1 else keys.indexOf(selected)
            first = if (index < 0) 0 else first.coerceIn(index - slots.lastIndex, index)
                .coerceIn(0, keys.size - slots.size)
            val order = activeKeys()
            slots.forEachIndexed { slot, row ->
                val key = keys[first + slot]
                val name = Look.RATING_LABELS.getValue(key)
                val active = key in order
                val state = if (!active) "Off" else if (!backups && key == "myanimelist") "Auto" else "On"
                row.text = if (state == "On") name else boxed(name, state)
                row.alpha = if (active || row.isFocused) 1f else 0.52f
                row.compoundDrawablePadding = dp(10)
                row.setCompoundDrawablesRelative(logos[key], null, null, null)
                row.contentDescription = if (active) "$name, $state. Left to move up, right to move down, OK to turn off."
                    else "$name, Off. OK to turn on."
            }
            if (index >= 0) {
                slots[index - first].requestFocus()
                describe(index)
            }
        }
        split.setOnFocusChangeListener { _, focused ->
            if (focused) hint.text = navHint("← →  Combine scores or rank critics and audience separately.")
        }
        split.changed = {
            update(current().setSplitRt(movie, split.choice))
            display()
        }
        slots.forEachIndexed { slot, row ->
            row.setOnFocusChangeListener { _, focused ->
                row.alpha = if (focused || keys[first + slot] in activeKeys()) 1f else 0.52f
                if (focused) describe(first + slot)
            }
            row.setOnClickListener {
                val key = keys[first + slot]
                val order = activeKeys()
                changeOrder(if (key in order) order - key else order + key)
                display(key)
            }
            row.setOnKeyListener { _, code, event ->
                val index = first + slot
                when (code) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val next = index + if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                        if (next !in keys.indices) return@setOnKeyListener false
                        if (event.action == KeyEvent.ACTION_DOWN) display(keys[next])
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                            val key = keys[index]
                            val next = index + if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                            val order = activeKeys()
                            if (index in order.indices && next in order.indices) {
                                changeOrder(order.toMutableList().apply { add(next, removeAt(index)) })
                                display(key)
                            }
                        }
                    }
                    else -> return@setOnKeyListener false
                }
                true
            }
        }
        display()
        return slots.first()
    }

    private fun regionMenu(selected: String, choose: (String) -> Unit) {
        val menu = Menu("Country or region")
        val search = EditText(this).apply {
            typeface = inter
            textSize = 15f
            setTextColor(white)
            setHintTextColor(muted)
            setHint(R.string.region_search)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            Cinema.field(this)
        }
        menu.pinTop(search, 46, 6)
        val hint = label("", 13, muted)
        menu.pin(hint, 34, 6)
        // Keep the search field accessible while scrolling through all ISO regions.
        val slots = List(menuRowCapacity(178, 48).coerceAtMost(6)) {
            navigation().also { menu.panel.put(it, 46, 2) }
        }
        var codes = Availability.regionsMatching("")
        var first = 0
        fun display() {
            slots.forEachIndexed { slot, row ->
                val code = codes.getOrNull(first + slot)
                row.visibility = if (code == null) View.INVISIBLE else View.VISIBLE
                if (code != null) {
                    val name = Availability(region = code).regionLabel
                    row.text = if (code == selected) boxed(name, "Selected") else name
                }
            }
            hint.text = if (codes.isEmpty()) getString(R.string.region_no_results)
                else navHint("←  Search      ↑ ↓  Browse      OK  Select")
        }
        slots.forEachIndexed { slot, row ->
            row.setOnClickListener {
                val code = codes[first + slot]
                menu.dismiss()
                choose(code)
            }
            row.setOnKeyListener { _, key, event ->
                when {
                    key == KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (event.action == KeyEvent.ACTION_DOWN) search.requestFocus()
                    }
                    key == KeyEvent.KEYCODE_DPAD_UP && slot == 0 && first > 0 -> {
                        if (event.action == KeyEvent.ACTION_DOWN) { first--; display() }
                    }
                    key == KeyEvent.KEYCODE_DPAD_DOWN && slot == slots.lastIndex && first + slots.size < codes.size -> {
                        if (event.action == KeyEvent.ACTION_DOWN) { first++; display() }
                    }
                    else -> return@setOnKeyListener false
                }
                true
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                codes = Availability.regionsMatching(s?.toString().orEmpty())
                first = 0
                display()
            }
        })
        search.setOnEditorActionListener { _, _, _ ->
            if (codes.isNotEmpty()) slots.first().requestFocus()
            false
        }
        val index = codes.indexOf(selected).coerceAtLeast(0)
        first = (index - slots.size / 2).coerceIn(0, codes.size - slots.size)
        display()
        menu.open(slots[index - first], 510)
    }

    private enum class LookPage(val title: String) {
        BACKDROP("Backdrop"), ADJUSTMENTS("Adjustments"), BOXES("Rating boxes"), SIZES("Size & labels"),
        MOVIES("Movie ratings"), TV("TV ratings"),
        FALLBACK("Rating fallback"), RELEASE("Availability"), STREAMING("Where to watch")
    }

    private fun lookMenu(theme: Theme, card: CachedCard?, onSave: (Theme) -> Unit) {
        val dialog = Menu("Look")
        var draft = Look.load(this)
        var draftTheme = theme
        val sections = LookPage.entries
        val category = ChoiceRow(this, "Edit", sections, sections.first(), sectionSelector = true) { it.title }
        val pages = FrameLayout(this)
        val left = CinemaColumn(this).apply {
            gravity = Gravity.TOP
            put(category, 48)
            put(pages, 250, 8)
        }
        val image = WallpaperPreview(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Live wallpaper preview"
            Cinema.preview(this)
        }
        val caption = label("Preparing preview…", 13).apply {
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val right = CinemaColumn(this).apply {
            addView(image, LinearLayout.LayoutParams(-1, -2))
            put(caption, 28, 4)
        }
        val preview = LookPreview(this, image, caption)
        val content = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(left, LinearLayout.LayoutParams(dp(292), -1))
            addView(right, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(24) })
        }
        dialog.pinTop(content, 306, 6)
        val hint = label("", 13, muted)
        dialog.pin(hint, 34, 4)
        val save = button("Save look")
        val reset = button("Reset to defaults")
        val cancel = button("Cancel")
        dialog.pin(LinearLayout(this).apply {
            addView(save, LinearLayout.LayoutParams(dp(292), -1))
            addView(reset, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(24) })
            addView(cancel, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(10) })
        }, 48, 4)

        fun help(view: View, text: String) {
            view.setOnFocusChangeListener { _, focused -> if (focused) hint.text = navHint(text) }
        }
        var fallbackMovie = true
        var closeUp = true
        fun refreshPreview() {
            val movie = when (category.choice) {
                LookPage.BACKDROP, LookPage.ADJUSTMENTS -> null
                LookPage.BOXES -> return preview.update(draft, draftTheme, draft.movieRatings.isNotEmpty(),
                    if (closeUp) LookPreview.Example.BOXES else null)
                LookPage.SIZES -> draft.movieRatings.isNotEmpty()
                LookPage.MOVIES -> true
                LookPage.TV -> false
                LookPage.FALLBACK -> return preview.update(draft, draftTheme, fallbackMovie, LookPreview.Example.FALLBACK)
                LookPage.RELEASE -> return preview.update(draft, draftTheme, null, LookPreview.Example.RELEASE)
                LookPage.STREAMING -> return preview.update(draft, draftTheme, null, LookPreview.Example.STREAMING)
            }
            preview.update(draft, draftTheme, movie)
        }
        var updateGrain: () -> Unit = {}
        var initial: View = category
        fun page(section: LookPage): View {
            val controls = CinemaColumn(this).apply { gravity = Gravity.TOP }
            fun slider(title: String, range: IntRange, value: Int, unit: String, tip: String,
                       change: (Int) -> Look): ChoiceRow<Int> {
                val row = ChoiceRow(this, title, range.toList(), value, continuous = true) { "$it$unit" }
                row.changed = {
                    draft = change(row.choice)
                    refreshPreview()
                }
                help(row, "← →  $tip")
                controls.put(row, 48, 2)
                return row
            }
            if (section == LookPage.BACKDROP) {
                fun toggle(title: String, value: Boolean, tip: String): ChoiceRow<Boolean> {
                    val row = ChoiceRow(this, title, listOf(false, true), value) { if (it) "On" else "Off" }
                    controls.put(row, 48, 2)
                    help(row, "OK  $tip")
                    return row
                }
                val artwork = toggle("Artwork only", draft.artworkOnly,
                    "Fill the screen with the original artwork. Switch off to restore your settings.")
                val info = toggle("Show information", draft.showInformation,
                    "Show the title, logo, ratings, details and synopsis.")
                val gradient = toggle("Gradient", draft.gradientEnabled,
                    "Switch off for full brightness, no fading and an edge-to-edge image.")
                val themeRow = ChoiceRow(this, "Theme", Theme.entries, draftTheme) {
                    if (it == Theme.COLOR) "Color" else "Dark"
                }
                controls.put(themeRow, 48, 2)
                help(themeRow, "← →  Choose a background drawn from the artwork or a dark background.")
                val note = label("", 13, muted)
                controls.put(note, 48, 2)
                fun updateBackdrop() {
                    info.visibility = if (draft.artworkOnly) View.GONE else View.VISIBLE
                    gradient.visibility = info.visibility
                    themeRow.visibility = if (draft.drawsGradient) View.VISIBLE else View.GONE
                    note.text = when {
                        draft.artworkOnly -> "Switch off to edit your other settings."
                        draft.drawsGradient -> "Edit → Adjustments for size and shading."
                        else -> "Turn on Gradient to adjust size and theme."
                    }
                    category.setSections(sections.filter {
                        when (it) {
                            LookPage.BACKDROP -> true
                            LookPage.ADJUSTMENTS -> draft.drawsGradient
                            else -> draft.drawsInformation
                        }
                    })
                    initial = if (category.isFocusable) category else artwork
                }
                fun change(look: Look) {
                    draft = look
                    updateBackdrop()
                    refreshPreview()
                }
                artwork.changed = { change(draft.copy(artworkOnly = artwork.choice)) }
                info.changed = { change(draft.copy(showInformation = info.choice)) }
                gradient.changed = { change(draft.copy(gradientEnabled = gradient.choice)) }
                themeRow.changed = {
                    draftTheme = themeRow.choice
                    updateGrain()
                    refreshPreview()
                }
                updateBackdrop()
            } else if (section == LookPage.ADJUSTMENTS) {
                slider("Artwork size", 66..100, Math.round(draft.backdropScale * 100), "%",
                    "Shrink toward the top right to reveal more background.") { draft.copy(backdropScale = it / 100f) }
                slider("Gradient strength", Look.MIN_GRADIENT..Look.MAX_GRADIENT, draft.gradient, "%",
                    "Adjust shading. For no fading, switch off Gradient in Backdrop.") { draft.copy(gradient = it) }
                val grain = slider("Grain", Look.MIN_GRAIN..Look.MAX_GRAIN, draft.grain, "",
                    "Adjust the texture of the color background.") { draft.copy(grain = it) }
                updateGrain = {
                    grain.visibility = if (draftTheme == Theme.COLOR) View.VISIBLE else View.GONE
                }
                updateGrain()
            } else if (section == LookPage.BOXES) {
                val finish = ChoiceRow(this, "Finish", BoxFinish.entries, draft.boxStyle.finish) { it.title }
                controls.put(finish, 48, 2)
                fun finishHint() = navHint("← →  " + when (finish.choice) {
                    BoxFinish.FROSTED -> "Blur the artwork behind ratings, release dates and service logos."
                    BoxFinish.GLASS -> "Soften the background and add a fine reflective edge."
                    BoxFinish.CLEAR -> "Keep artwork sharp beneath a light tint and a subtle reflection."
                    BoxFinish.LIQUID -> "Bend the artwork at the edges and catch light along the rim."
                    BoxFinish.OUTLINE -> "Draw a border and leave the inside fully transparent."
                })
                finish.setOnFocusChangeListener { _, focused -> if (focused) hint.text = finishHint() }
                finish.changed = {
                    draft = draft.copy(boxStyle = draft.boxStyle.copy(finish = finish.choice))
                    hint.text = finishHint()
                    refreshPreview()
                }
                slider("Corner radius", 0..100, draft.boxStyle.radius, "%",
                    "Use 0% for square corners or 100% for fully rounded ends.") {
                    draft.copy(boxStyle = draft.boxStyle.copy(radius = it))
                }
                slider("Strength", 0..100, draft.boxStyle.strength, "%",
                    "Adjust the glass effect or border opacity. At 0% only the content remains.") {
                    draft.copy(boxStyle = draft.boxStyle.copy(strength = it))
                }
                val tint = ChoiceRow(this, "Tint", listOf(false, true), draft.boxStyle.dark) {
                    if (it) "Dark" else "Bright"
                }
                controls.put(tint, 48, 2)
                help(tint, "← →  Lighten or darken the glass or outline. Scores and logos keep their colors.")
                tint.changed = {
                    draft = draft.copy(boxStyle = draft.boxStyle.copy(dark = tint.choice))
                    refreshPreview()
                }
                val zoom = ChoiceRow(this, "Preview", listOf(true, false), closeUp) {
                    if (it) "Close-up" else "Wallpaper"
                }
                controls.put(zoom, 48, 2)
                help(zoom, "← →  Inspect two sample ratings or see the full wallpaper. Zoom only affects the preview.")
                zoom.changed = {
                    closeUp = zoom.choice
                    refreshPreview()
                }
            } else if (section == LookPage.SIZES) {
                slider("Box size", Look.RATING_SIZES, draft.ratingSize, "%",
                    "Resize rating boxes for movies and TV. Long rows shrink to fit.") { draft.copy(ratingSize = it) }
                val names = ChoiceRow(this, "Provider names", listOf(true, false), draft.ratingLabels) {
                    if (it) "On" else "Off"
                }
                controls.put(names, 48, 2)
                help(names, "OK  Show or hide the provider name under each score. Logos stay visible.")
                val size = slider("Name size", Look.RATING_SIZES, draft.ratingLabelSize, "%",
                    "Resize the text below each score for movies and TV.") { draft.copy(ratingLabelSize = it) }
                fun showSize() {
                    size.visibility = if (names.choice) View.VISIBLE else View.INVISIBLE
                }
                names.changed = {
                    draft = draft.copy(ratingLabels = names.choice)
                    showSize()
                    refreshPreview()
                }
                showSize()
            } else if (section == LookPage.FALLBACK) {
                val toggle = ChoiceRow(this, "Use backups", listOf(false, true), draft.ratingFallback) {
                    if (it) "On" else "Off"
                }
                controls.put(toggle, 48, 2)
                help(toggle, "OK  Fill missing spots with available scores, including providers switched off in Ratings.")
                toggle.changed = {
                    draft = draft.copy(ratingFallback = toggle.choice)
                    refreshPreview()
                }
                fun minimum(movie: Boolean) {
                    val row = ChoiceRow(this, if (movie) "Movie minimum" else "TV minimum", (0..10).toList(),
                        if (movie) draft.movieMinimum else draft.tvMinimum, continuous = true) {
                        if (it == 0) "Off" else it.toString()
                    }
                    controls.put(row, 48, 2)
                    row.setOnFocusChangeListener { _, focused ->
                        if (focused) {
                            fallbackMovie = movie
                            hint.text = navHint("← →  Set a target. Off keeps only selected ratings. Extra scores are never removed.")
                            refreshPreview()
                        }
                    }
                    row.changed = {
                        draft = if (movie) draft.copy(movieMinimum = row.choice) else draft.copy(tvMinimum = row.choice)
                        refreshPreview()
                    }
                }
                minimum(true)
                minimum(false)
                val order = navigation().apply {
                    text = getString(R.string.backup_providers)
                    icons(R.drawable.star, R.drawable.arrow_right)
                    setOnClickListener {
                        val menu = Menu(getString(R.string.backup_providers))
                        val tip = label("", 13, muted)
                        menu.pinTop(label("Movies and TV use available backups in this order.", 13, muted), 30)
                        val initial = ratingControls(menu.panel, tip, false, { draft }, backups = true) {
                            draft = it
                            refreshPreview()
                        }
                        menu.pin(tip, 34, 4)
                        menu.pin(button("Done").apply { setOnClickListener { menu.dismiss() } }, 48, 4)
                        menu.open(initial, 520)
                    }
                }
                controls.put(order, 48, 2)
                help(order, "OK  Choose and reorder backup providers. Turn a backup off to exclude it.")
                controls.put(label("Only available scores can fill gaps.", 13, muted), 48, 2)
            } else if (section == LookPage.RELEASE || section == LookPage.STREAMING) {
                fun <T> option(title: String, values: List<T>, current: T, tip: String,
                               format: (T) -> String, change: Availability.(T) -> Availability) {
                    val row = ChoiceRow(this, title, values, current, continuous = values.size > 6, format = format)
                    controls.put(row, 48, 2)
                    help(row, tip)
                    row.changed = {
                        draft = draft.copy(availability = draft.availability.change(row.choice))
                        refreshPreview()
                    }
                }
                fun toggle(title: String, value: Boolean, tip: String, change: Availability.(Boolean) -> Availability) {
                    option(title, listOf(true, false), value, tip, { if (it) "On" else "Off" }, change)
                }
                val a = draft.availability
                if (section == LookPage.RELEASE) {
                    option("Show", AvailabilityMode.entries, a.mode,
                        "Auto replaces ratings for upcoming titles or when selected ratings are missing.",
                        { it.title }) { copy(mode = it) }
                    val region = navigation().apply {
                        setSingleLine()
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        icons(0, R.drawable.arrow_right)
                    }
                    region.text = getString(R.string.region_value, a.regionLabel)
                    help(region, "OK  Choose a country for dates and services. Auto uses the TV region, or United States.")
                    region.setOnClickListener {
                        regionMenu(draft.availability.region) { code ->
                            draft = draft.copy(availability = draft.availability.copy(region = code))
                            region.text = getString(R.string.region_value, draft.availability.regionLabel)
                            refreshPreview()
                        }
                    }
                    controls.put(region, 48, 2)
                    toggle("Release date", a.dates, "Show the release, premiere or digital date.") { copy(dates = it) }
                    toggle("Countdown", a.countdown, "Show days left, Tomorrow or Today.") { copy(countdown = it) }
                    toggle("In theaters", a.cinemas, "Show Coming soon and Now showing for movies.") { copy(cinemas = it) }
                } else {
                    toggle("Streaming", a.streaming, "Show subscription, free and ad-supported services in your region · JustWatch.") { copy(streaming = it) }
                    toggle("Rent & buy", a.purchases, "Include rental and purchase logos in the same box as streaming services.") { copy(purchases = it) }
                    option("Max services", (1..5).toList(), a.limit, "Streaming first, then rentals and purchases. Each logo appears once.",
                        { it.toString() }) { copy(limit = it) }
                    option("Position", listOf(false, true), a.servicesFirst, "Place the service box before or after the ratings.",
                        { if (it) "Before ratings" else "After ratings" }) { copy(servicesFirst = it) }
                    toggle("Divider", a.divider, "Separate the service box from the other badges with a faint line.") { copy(divider = it) }
                }
            } else {
                ratingControls(controls, hint, section == LookPage.MOVIES, { draft }) {
                    draft = it
                    refreshPreview()
                }
            }
            pages.addView(controls, FrameLayout.LayoutParams(-1, -1))
            return controls
        }
        // Lay out every page up front so rapid D-pad presses always find the next row.
        var panels = sections.map { page(it) }
        fun showControls() {
            val selected = sections.indexOf(category.choice)
            panels.forEachIndexed { index, panel ->
                panel.visibility = if (index == selected) View.VISIBLE else View.INVISIBLE
            }
            refreshPreview()
        }
        category.changed = { showControls() }
        help(category, "← →  Choose a section      ↓  Edit settings")
        help(save, "Use this look the next time you generate wallpapers.")
        help(reset, "Preview the original backdrop and ratings. Save to keep the reset.")
        help(cancel, "Discard changes and return to Appearance and rotation.")
        save.setOnClickListener {
            Look.save(this, draft, draftTheme)
            dialog.dismiss()
            onSave(draftTheme)
        }
        reset.setOnClickListener {
            draft = Look.DEFAULT
            draftTheme = Theme.COLOR
            pages.removeAllViews()
            panels = sections.map { page(it) }
            showControls()
            category.requestFocus()
        }
        cancel.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener { preview.close() }
        dialog.open(initial, 840)
        preview.load(card)
        showControls()
    }

    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && confirmExit != null)
            confirmExit?.invoke()
        else super.onBackPressed()
    }

    private fun screensaverSetup() {
        val dialog = Menu(getString(R.string.screensaver_setup))
        val side = dp(156)
        val qr = qrImage(side).apply {
            contentDescription = getString(R.string.screensaver_guide)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setImageBitmap(qrBitmap("$PROJECT_URL/blob/main/docs/screensaver.md", side,
                ink = Pairing.qrTile, paper = Color.rgb(255, 194, 146)))
        }
        val details = CinemaColumn(this).apply {
            put(label(getString(R.string.screensaver_google_tv), 16), 28)
            put(label(getString(R.string.screensaver_scan), 14, muted), 84)
            put(label(getString(R.string.screensaver_guide_path), 12, orange), 32)
        }
        dialog.panel.put(LinearLayout(this).apply {
            addView(qr, LinearLayout.LayoutParams(side, side))
            addView(details, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(20) })
        }, 156, 6)
        val app = getString(R.string.app_name)
        val hint = label(getString(R.string.screensaver_select, app), 13, muted)
        dialog.pin(hint, 48, 8)
        val settings = navigation().apply {
            setText(R.string.screensaver_settings)
            icons(R.drawable.screensaver, R.drawable.arrow_right)
            setOnClickListener {
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_DREAM_SETTINGS))
                } catch (_: android.content.ActivityNotFoundException) {
                    hint.setText(R.string.screensaver_no_shortcut)
                } catch (_: SecurityException) {
                    hint.setText(R.string.screensaver_restricted)
                }
            }
        }
        dialog.pin(settings, 48, 4)
        dialog.pin(button("Back").apply { setOnClickListener { dialog.dismiss() } }, 48, 6)
        dialog.open(settings, 536)
    }

    private fun screensaverMenu(onSaved: (ScreensaverOptions) -> Unit) {
        val dialog = Menu(getString(R.string.screensaver_title))
        val options = ScreensaverOptions.load(this)
        val duration = ChoiceRow(this, "Show each wallpaper", ScreensaverOptions.intervals,
            options.seconds) { ScreensaverOptions.duration(it) }
        val fade = ChoiceRow(this, "Transition", listOf(true, false), options.crossfade) {
            if (it) "Crossfade" else "Cut"
        }
        val shuffle = ChoiceRow(this, "Shuffle", listOf(false, true), options.shuffle) {
            if (it) "On" else "Off"
        }
        val hint = label("", 12, muted)
        fun help(view: View, message: String) {
            view.setOnFocusChangeListener { _, focused -> if (focused) hint.text = message }
        }
        fun selected() = ScreensaverOptions(duration.choice, fade.choice, shuffle.choice)
        fun save() {
            val result = selected()
            result.save(this)
            onSaved(result)
        }
        val preview = button(getString(R.string.screensaver_preview)).apply {
            Cinema.primary(this)
            setOnClickListener {
                startActivity(Intent(this@SettingsActivity, ScreensaverPreviewActivity::class.java)
                    .putExtra("seconds", duration.choice).putExtra("fade", fade.choice)
                    .putExtra("shuffle", shuffle.choice))
            }
        }
        dialog.pinTop(preview, 48, 4)
        dialog.pinTop(Space(this), 8)
        help(preview, "Play saved wallpapers with these settings. Press Back to return.")
        help(duration, "Choose how long each image stays on screen. The TV controls when the screensaver starts.")
        help(fade, "Fade gently between wallpapers or switch instantly.")
        help(shuffle, "Mix the order each time the screensaver goes through your saved wallpapers.")
        for (row in listOf(duration, fade, shuffle)) dialog.panel.put(row, 48)
        dialog.boxScroll(menuBoxHeight(3, menuRowCapacity(294, 48), 48))
        val app = getString(R.string.app_name)
        val setup = navigation().apply {
            setText(R.string.screensaver_setup)
            icons(R.drawable.screensaver, R.drawable.arrow_right)
            setOnClickListener {
                save()
                screensaverSetup()
            }
        }
        help(setup, getString(R.string.screensaver_setup_hint))
        dialog.pin(setup, 48, 6)
        dialog.pin(hint, 46, 4)
        val done = button("Done").apply {
            setOnClickListener {
                save()
                dialog.dismiss()
            }
        }
        help(done, getString(R.string.screensaver_done_hint, app))
        dialog.pin(done, 48, 4)
        dialog.open(preview, 420)
    }

    private var afterListingsPermission: (() -> Unit)? = null

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 601) return
        val resume = afterListingsPermission
        afterListingsPermission = null
        if (FocusChannels.allowed(this)) {
            resume?.invoke()
        } else {
            val dialog = Menu("Channels")
            dialog.pinTop(label(getString(R.string.channels_denied), 14, muted), 86)
            val settings = button("App permissions").apply {
                setOnClickListener {
                    dialog.dismiss()
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:$packageName")))
                }
            }
            val back = button("Back").apply { setOnClickListener { dialog.dismiss() } }
            dialog.pin(settings, 48, 6)
            dialog.pin(back, 48, 4)
            dialog.open(back, 410)
        }
    }

    private fun channelSwitch(dialog: Menu, channel: FocusChannel, selected: MutableSet<String>,
                              hint: TextView, onChanged: () -> Unit = {}) {
        val row = ChoiceRow(this, channel.label, listOf(false, true), channel.key in selected) {
            if (it) "On" else "Off"
        }
        row.changed = {
            if (row.choice) selected.add(channel.key) else selected.remove(channel.key)
            onChanged()
        }
        dialog.panel.put(row, 48)
        row.setOnFocusChangeListener { view, focused ->
            if (focused) {
                dialog.alignListEdge(view)
                hint.text = getString(R.string.channels_row, channel.label)
            }
        }
    }

    private fun appChannelsMenu(group: List<FocusChannel>, selected: MutableSet<String>, onChanged: () -> Unit) {
        val dialog = Menu(group.first().app)
        val hint = label("", 12, muted)
        group.forEach { channelSwitch(dialog, it, selected, hint, onChanged) }
        dialog.boxScroll(menuBoxHeight(group.size, menuRowCapacity(194, 48), 48))
        dialog.pin(hint, 52, 4)
        dialog.pin(button("Done").apply {
            setOnFocusChangeListener { _, focused -> if (focused) hint.setText(R.string.channels_app_done) }
            setOnClickListener { dialog.dismiss() }
        }, 48, 4)
        dialog.open(dialog.panel.getChildAt(0), 448)
    }

    private fun channelsMenu(parent: Menu, options: ChannelOptions, save: (ChannelOptions) -> Unit) {
        if (!parent.isShowing) return
        if (!FocusChannels.allowed(this)) {
            afterListingsPermission = { channelsMenu(parent, options, save) }
            requestPermissions(arrayOf(FocusChannels.PERMISSION), 601)
            return
        }
        val dialog = Menu("Channels")
        val limit = ChoiceRow(this, "Items per channel", ChannelOptions.limits, options.limit) { it.toString() }
        dialog.pinTop(limit, 48)
        dialog.pinTop(Space(this), 6)
        val hint = label(getString(R.string.channels_limit), 12, muted)
        val done = button("Done")
        val loading = label("Finding TV channels…", 14, muted).apply { setPadding(dp(12), 0, 0, 0) }
        dialog.panel.put(loading, 48)
        dialog.boxScroll(menuBoxHeight(1, menuRowCapacity(248, 48), 48))
        dialog.pin(hint, 52, 4)
        dialog.pin(done, 48, 4)
        done.setOnClickListener { dialog.dismiss() }
        done.setOnFocusChangeListener { _, focused ->
            if (focused) hint.setText(R.string.channels_done)
        }
        limit.setOnFocusChangeListener { _, focused ->
            if (focused) hint.setText(R.string.channels_limit)
        }
        dialog.open(limit, 448)
        val app = applicationContext
        Wallpapers.previews.execute {
            val channels = try { FocusChannels.discover(app) } catch (e: Exception) {
                android.util.Log.w("Lobbycard", "Cannot list TV channels: ${e.javaClass.simpleName}")
                emptyList()
            }
            runOnUiThread {
                if (!dialog.isShowing || isDestroyed) return@runOnUiThread
                if (channels.isEmpty()) {
                    loading.setText(R.string.channels_unavailable)
                    done.setText(R.string.channels_back)
                    return@runOnUiThread
                }
                dialog.panel.removeAllViews()
                val selected = options.selected.intersect(channels.map { it.key }.toSet()).toMutableSet()
                channelSwitch(dialog, FocusChannels.watchNext, selected, hint)
                for (group in FocusChannels.byApp(channels)) {
                    val row = SettingRow(this).apply {
                        title = group.first().app
                        setIcon(0)
                        setChevron(true)
                    }
                    fun showCount() = row.setChoices(getString(R.string.channels_count,
                        group.count { it.key in selected }, group.size))
                    showCount()
                    row.setOnClickListener { appChannelsMenu(group, selected, ::showCount) }
                    dialog.panel.put(row, 48)
                    row.setOnFocusChangeListener { view, focused ->
                        if (focused) {
                            dialog.alignListEdge(view)
                            hint.text = getString(R.string.channels_app_hint, row.title)
                        }
                    }
                }
                dialog.boxScroll(menuBoxHeight(dialog.panel.childCount, menuRowCapacity(248, 48), 48))
                done.setOnClickListener {
                    save(ChannelOptions(selected.toSet(), limit.choice))
                    dialog.dismiss()
                }
            }
        }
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
        var theme = Look.theme(prefs.all)
        var size = Resolution.valueOf(prefs.getString("resolution", Resolution.UHD.name)!!)
        var batch = prefs.getInt("batch", 40)
        var familyOnly = prefs.getBoolean("familyOnly", false)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(44), dp(14), dp(44), dp(14))
            gravity = Gravity.CENTER_VERTICAL
        }
        val left = CinemaColumn(this).apply {
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedBox(Cinema.sidebarFill, 20, Cinema.panelStroke)
            clipChildren = false
            clipToPadding = false
        }
        val right = CinemaColumn(this).apply {
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = roundedBox(Cinema.panelFill, 20, Cinema.panelStroke)
            clipChildren = false
            clipToPadding = false
        }
        root.addView(left, LinearLayout.LayoutParams(dp(360), -2))
        root.addView(right, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(24) })
        fun divider() = View(this).apply { setBackgroundColor(Cinema.separator) }
        fun dividerParams() = LinearLayout.LayoutParams(-1, dp(1)).apply {
            marginStart = dp(40)
            marginEnd = dp(6)
        }
        fun groupCard() = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(Cinema.groupFill, 14, Cinema.groupStroke)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            clipChildren = false
            clipToPadding = false
        }
        left.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(6), 0)
            addView(ImageView(this@SettingsActivity).apply {
                setImageResource(R.drawable.lobby_logo)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "Lobbycard"
            }, LinearLayout.LayoutParams(dp(182), dp(27)))
            addView(Space(this@SettingsActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(label("Settings", 12, muted))
        }, LinearLayout.LayoutParams(-1, dp(36)).apply { bottomMargin = dp(4) })
        var mode = Mode.valueOf(prefs.getString("mode", Mode.SERVER.name)!!)
        var storage = ServerStorage.saved(prefs.getString(ServerStorage.PREF, null))
        var feed = Source.valueOf(prefs.getString("source", Source.TRENDING.name)!!)
        if (feed.custom) LibraryList.applied(prefs, feed)?.let { selectedLists[feed] = it }
        var media = runCatching {
            MediaFilter.valueOf(prefs.getString("sourceMedia", MediaFilter.BOTH.name)!!)
        }.getOrDefault(MediaFilter.BOTH)
        selectedLists[feed]?.let { media = it.media }
        fun SettingRow.showAppearance() = setChoices(Look.load(this@SettingsActivity).backdropLabel(theme), size.label)
        val switch = SettingRow(this).apply {
            title = "Mode"
            setIcon(R.drawable.mode)
            setChevron(true)
        }
        val address = EditText(this).apply {
            typeface = inter
            textSize = 14f
            setTextColor(white)
            setHintTextColor(muted)
            hint = "Server address"
            contentDescription = "Server address"
            setSingleLine()
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText(prefs.getString("address", ""))
            Cinema.field(this)
            setPadding(dp(10), 0, dp(12), 0)
            compoundDrawablePadding = dp(10)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.server, 0, 0, 0)
            setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(Cinema.iconText))
            setSelectAllOnFocus(true)
        }
        val picker = SettingRow(this).apply {
            title = "Library"
            setChevron(true)
        }
        val connectionCard = groupCard()
        val dividerAfterMode = divider()
        connectionCard.put(switch, 44)
        connectionCard.addView(dividerAfterMode, dividerParams())
        connectionCard.addView(address, LinearLayout.LayoutParams(-1, dp(44)).apply {
            topMargin = dp(1)
            bottomMargin = dp(2)
        })
        connectionCard.put(picker, 44)
        left.addView(connectionCard, LinearLayout.LayoutParams(-1, -2))

        var savedAccounts: Set<String>? = null
        fun accountSummary(saved: Set<String>?): String = when {
            saved == null -> "Manage"
            Source.TRENDING.provider !in saved -> "Set up TMDB"
            else -> "${saved.size} connected"
        }
        val access = SettingRow(this).apply {
            title = "Accounts"
            setIcon(R.drawable.account)
            setChevron(true)
            value = "Manage"
        }
        val style = SettingRow(this).apply {
            title = "Appearance"
            setIcon(R.drawable.wallpaper)
            setChevron(true)
            setNew(true)
            showAppearance()
        }
        val rotation = SettingRow(this).apply {
            title = "Rotation"
            setIcon(R.drawable.countdown)
            setChevron(true)
        }
        fun showRotation() {
            val selection = ArtworkSelection.saved(prefs.getString("artworkSelection", null))
            rotation.setChoices(if (batch == 1) "1 image" else "$batch images", "${selection.label} per title")
        }
        showRotation()
        val saver = SettingRow(this).apply {
            title = getString(R.string.screensaver_title)
            setIcon(R.drawable.screensaver)
            setChevron(true)
        }
        fun showSaver(options: ScreensaverOptions) {
            saver.setChoices(ScreensaverOptions.duration(options.seconds),
                if (options.crossfade) "Crossfade" else "Cut")
        }
        showSaver(ScreensaverOptions.load(this))
        saver.setOnClickListener {
            prefs.edit().putBoolean("screensaverSeen", true).apply()
            saver.setNew(false)
            screensaverMenu(::showSaver)
        }
        val dividerAfterLibrary = divider()
        connectionCard.addView(dividerAfterLibrary, dividerParams())
        connectionCard.put(access, 44)
        val personalizationCard = groupCard()
        val dividerAfterStyle = divider()
        val dividerAfterRotation = divider()
        personalizationCard.put(style, 44)
        personalizationCard.addView(dividerAfterStyle, dividerParams())
        personalizationCard.put(rotation, 44)
        personalizationCard.addView(dividerAfterRotation, dividerParams())
        personalizationCard.put(saver, 44)
        left.addView(personalizationCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // Preserve the gap when a highlight or the address field already separates the rows.
        fun updateDividers() {
            dividerAfterMode.visibility = if (mode == Mode.SERVER || switch.hasFocus() || picker.hasFocus())
                View.INVISIBLE else View.VISIBLE
            dividerAfterLibrary.visibility = if (picker.hasFocus() || access.hasFocus())
                View.INVISIBLE else View.VISIBLE
            dividerAfterStyle.visibility = if (style.hasFocus() || rotation.hasFocus())
                View.INVISIBLE else View.VISIBLE
            dividerAfterRotation.visibility = if (rotation.hasFocus() || saver.hasFocus())
                View.INVISIBLE else View.VISIBLE
        }
        for (row in listOf(switch, picker, access, style, rotation, saver)) {
            row.setOnFocusChangeListener { _, _ -> updateDividers() }
        }

        val connect = button("Connect & preview").apply {
            Cinema.primary(this)
        }
        left.addView(connect, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
        val status = label("Enter your server’s LAN address or HTTPS URL.", 13, muted).apply {
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setLineSpacing(0f, 1.05f)
        }
        val about = SettingRow(this).apply {
            title = "About Lobbycard"
            setIcon(R.drawable.info)
            setChevron(true)
        }
        val aboutCard = groupCard()
        aboutCard.addView(about, LinearLayout.LayoutParams(-1, dp(44)))
        left.addView(aboutCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        about.setOnClickListener { aboutMenu() }
        fun updateNewDots() {
            about.setNew(NewChanges.unseenWhatsNew(
                prefs.getString(NewChanges.PREFS_WHATS_NEW_SEEN, "")))
            style.setNew(NewChanges.unseenAppearance(
                prefs.getString(NewChanges.PREFS_APPEARANCE_SEEN, "")))
            picker.setNew(NewChanges.unseenLibrary(prefs.getString(NewChanges.PREFS_LIBRARY_SEEN, "")))
            switch.setNew(NewChanges.unseenStorage(prefs.getString(NewChanges.PREFS_STORAGE_SEEN, "")))
            rotation.setNew(!prefs.getBoolean(FocusPlayback.SEEN, false))
            saver.setNew(!prefs.getBoolean("screensaverSeen", false))
        }
        refreshNewDots = { updateNewDots() }
        updateNewDots()

        val updateBanner = button("").apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { aboutMenu() }
        }
        val updateBannerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(updateBanner, LinearLayout.LayoutParams(-2, dp(28)))
        }
        fun refreshUpdateBanner() {
            val latest = UpdateChecker.updateAvailable(this)
            if (latest == null) {
                updateBannerRow.visibility = View.GONE
            } else {
                updateBanner.text = "Update v$latest available"
                updateBannerRow.visibility = View.VISIBLE
            }
        }
        right.addView(updateBannerRow, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(4)
        })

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
        right.put(divider(), 1, 6)
        right.put(status, 38, 4)

        fun generateLabel() = if (mode == Mode.SERVER) {
            if (prefs.contains("serverJob")) "View server progress" else "Generate on server"
        } else
            if (batch == 1) "Generate wallpaper" else "Generate up to $batch"
        fun refreshAccounts() {
            loadSaved { saved ->
                if (isDestroyed) return@loadSaved
                savedAccounts = saved
                access.value = accountSummary(saved)
            }
        }
        fun controls() {
            val local = mode == Mode.STANDALONE
            if (local) switch.setChoices("Standalone") else switch.setChoices("Server", storage.label)
            address.visibility = if (local) View.GONE else View.VISIBLE
            updateDividers()
            picker.setChoices(sourceLabel(feed), media.labelFor(feed.provider), provider = feed.provider)
            picker.setIcon(providerIcon(feed.provider))
            access.value = accountSummary(savedAccounts)
            connect.text = generateLabel()
            status.text = if (local) "Generate wallpapers on this TV."
                else prefs.getString("serverProgress", "This TV selects titles. Your server renders them.")
        }
        switch.setOnClickListener {
            prefs.edit().putString(NewChanges.PREFS_STORAGE_SEEN, NewChanges.notesVersion()).apply()
            switch.setNew(false)
            val dialog = Menu("Mode")
            val modeRow = ChoiceRow(this, "Render wallpapers", Mode.entries, mode) {
                if (it == Mode.SERVER) "Server" else "Standalone"
            }
            val storageRow = ChoiceRow(this, "Storage", ServerStorage.entries, storage) { it.label }
            val hint = label("", 12, muted).apply { maxLines = 3 }
            fun describe() {
                val server = modeRow.choice == Mode.SERVER
                storageRow.visibility = if (server) View.VISIBLE else View.GONE
                hint.text = when {
                    !server -> "Render and save wallpapers on this TV."
                    storageRow.choice == ServerStorage.ON_DEMAND ->
                        "Fetch images as needed and keep recent ones for offline playback. Generate to apply."
                    else -> "Store the whole batch on this TV. Generate to apply."
                }
            }
            modeRow.changed = ::describe
            storageRow.changed = ::describe
            dialog.panel.put(modeRow, 48, 6)
            dialog.panel.put(storageRow, 48, 6)
            dialog.pin(hint, 50, 8)
            dialog.pin(button("Done").apply {
                setOnClickListener {
                    mode = modeRow.choice
                    if (mode == Mode.SERVER) {
                        storage = storageRow.choice
                        prefs.edit().putString(ServerStorage.PREF, storage.name).apply()
                    }
                    dialog.dismiss()
                    controls()
                }
            }, 48, 8)
            describe()
            dialog.open(modeRow, 460)
        }
        picker.setOnClickListener {
            prefs.edit().putString(NewChanges.PREFS_LIBRARY_SEEN, NewChanges.notesVersion()).apply()
            picker.setNew(false)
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
                if (!isFinishing && !isDestroyed) {
                    savedAccounts = saved
                    access.value = accountSummary(saved)
                    manageAccounts(feed, saved) {
                        controls()
                        refreshAccounts()
                        status.text = it
                    }
                }
            }
        }
        var running = false
        var displayedFile: String? = null
        fun showCached() {
            val cards = Wallpapers.playableCards(this)
            if (cards.isEmpty()) {
                preview.tag = null
                displayedFile = null
                preview.isFocusable = false
                preview.setOnClickListener(null)
                preview.isClickable = false
                preview.setImageResource(R.drawable.scenery)
                heading.text = "Wallpaper preview"
                saved.visibility = View.GONE
                counter.text = ""
                val savedAny = cachedCards(prefs.all).any {
                    File(Wallpapers.folder(this), it.file).isFile
                }
                caption.text = if (familyOnly && savedAny)
                    "No family-rated wallpapers saved. Apply to generate."
                else "Generate wallpapers to see them here."
                hintsRow.visibility = View.GONE
                exclude.visibility = View.GONE
                return
            }
            val streamed = ServerPlayback.current(this)
            val cached = streamed?.size ?: Resolution.valueOf(prefs.getString("resolution", Resolution.UHD.name)!!)
            saved.text = if (streamed != null) "${cards.size} cached on this TV"
                else "${cards.size} saved on this TV"
            saved.visibility = View.VISIBLE
            var index = cards.indexOfFirst { it.file == displayedFile }.coerceAtLeast(0)
            fun display() {
                val card = cards[index]
                displayedFile = card.file
                showFile(preview, card.file, streamed != null, 960) {
                    preview.setImageResource(R.drawable.scenery)
                    caption.setText(R.string.preview_unavailable)
                }
                heading.text = card.title
                counter.text = boxed("", "${index + 1} / ${cards.size}")
                caption.text = boxed("", streamed?.theme?.name ?: prefs.getString("theme", "")!!, cached.label)
                hintsRow.visibility = View.VISIBLE
                exclude.visibility = View.VISIBLE
            }
            display()
            preview.setOnKeyListener { _, key, event ->
                if (running && key == android.view.KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (event.action == android.view.KeyEvent.ACTION_DOWN) connect.requestFocus()
                    return@setOnKeyListener true
                }
                if (key == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                        exclude.visibility == View.VISIBLE && exclude.isEnabled) {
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
            preview.setOnClickListener {
                startActivity(Intent(this, PreviewActivity::class.java)
                    .putExtra("file", cards[index].file).putExtra("streamed", streamed != null))
            }
            preview.isFocusable = true
            preview.setOnFocusChangeListener { _, focused ->
                heading.setTextColor(if (focused) orange else white)
            }
            exclude.setOnClickListener {
                val card = cards.getOrNull(index) ?: return@setOnClickListener
                val confirmDialog = Menu("Exclude title")
                val confirmPanel = confirmDialog.panel
                confirmPanel.put(label("Remove all backdrops for “${card.title}” and exclude this title?", 14, muted).apply {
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
                            runCatching {
                                Server(host, chosenTheme, family,
                                    ServerTokens.get(applicationContext, host)).exclude(title)
                            }.onFailure {
                                android.util.Log.w("Lobbycard", "Server exclude failed: ${it.javaClass.simpleName}")
                            }
                        }
                    }
                    showCached()
                    status.text = "Excluded “$title”. It won’t be generated again."
                    if (displayedFile == null) connect.requestFocus() else preview.requestFocus()
                }
                confirmDialog.open(cancel, 460)
            }
            connect.text = generateLabel()
        }
        var warning: Menu? = null
        var backCallback: Any? = null
        fun guardExit() {
            confirmExit = {
                if (warning == null) {
                    val dialog = Menu("Leave during generation?")
                    warning = dialog
                    val message = if (mode == Mode.SERVER)
                        "Still sending the list. Stay until the server accepts it to make sure rendering starts."
                    else "Leaving stops generation after this title. Your previous wallpapers will stay on the TV."
                    dialog.panel.put(label(message, 14, muted), 68, 8)
                    val stay = button("Stay in Lobbycard")
                    val leave = button("Stop and exit")
                    dialog.pin(stay, 46, 6)
                    dialog.pin(leave, 46, 6)
                    dialog.setOnDismissListener { warning = null }
                    stay.setOnClickListener { dialog.dismiss() }
                    leave.setOnClickListener {
                        if (running) Wallpapers.stop = true
                        dialog.dismiss()
                        finish()
                    }
                    dialog.open(stay, 440)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val callback = android.window.OnBackInvokedCallback { confirmExit?.invoke() }
                onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
                backCallback = callback
            }
        }
        fun refresh() {
            if (running) {
                Wallpapers.stop = true
                status.text = if (mode == Mode.SERVER) "Stopping preview…" else "Stopping after this title…"
                return
            }
            if (!connect.isEnabled) return
            if (mode == Mode.SERVER && prefs.contains("serverJob")) {
                ServerSync.resume(applicationContext)
                status.text = prefs.getString("serverProgress", "Checking server…")
                return
            }
            val host = address.text.toString().trim()
            val selected = mode
            val chosenSource = feed
            val chosenList = selectedLists[chosenSource]
            if (!Vault.configured(this)) {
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
            status.text = if (selected == Mode.SERVER) "Sending ${chosenSource.display} to the server…"
                else "Generating ${output.label} wallpapers on this TV…"
            switch.isEnabled = false
            picker.isEnabled = false
            access.isEnabled = false
            running = true
            guardExit()
            exclude.isEnabled = false
            connect.requestFocus()
            connect.text = if (selected == Mode.SERVER) "Cancel request" else "Cancel"
            val requested = batch
            style.isEnabled = false
            rotation.isEnabled = false
            saver.isEnabled = false
            address.isEnabled = false
            Wallpapers.worker.execute {
                val result = runCatching {
                    Wallpapers.fetch(applicationContext, host, chosen, selected, chosenSource, output, requested,
                        media = media, selectedList = chosenList, storage = storage) { n ->
                        runOnUiThread {
                            if (!isDestroyed && !Wallpapers.stop) status.text = if (selected == Mode.SERVER)
                                "Loading wallpaper $n of $requested…" else "Generated $n of $requested…"
                        }
                    }
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    running = false
                    warning?.dismiss()
                    confirmExit = null
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        (backCallback as? android.window.OnBackInvokedCallback)?.let {
                            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
                        }
                        backCallback = null
                    }
                    exclude.isEnabled = true
                    connect.text = generateLabel()
                    switch.isEnabled = true
                    picker.isEnabled = true
                    access.isEnabled = true
                    style.isEnabled = true
                    rotation.isEnabled = true
                    saver.isEnabled = true
                    address.isEnabled = true
                    connect.requestFocus()
                    result.onSuccess { count ->
                        showCached()
                        status.text = if (selected == Mode.SERVER) prefs.getString("serverProgress", "Server accepted the list.")
                            else if (count < requested) "$count of $requested available for preview."
                            else "Wallpaper preview updated."
                    }.onFailure { error ->
                        android.util.Log.w("Lobbycard", "$selected refresh failed: ${error.javaClass.simpleName}")
                        status.text = if (selected == Mode.STANDALONE) {
                            if (error is SourceError) error.message
                            else "Couldn’t generate. Check ${chosenSource.provider} access and Wi-Fi."
                        } else when (error) {
                            is ServerAuthException -> {
                                Wallpapers.worker.execute { ServerTokens.clear(applicationContext, host) }
                                status.text = "Pair this TV to use the server."
                                pairServer(host,
                                    onPaired = {
                                        status.text = "Paired with server. Sending the list…"
                                        refresh()
                                    },
                                    onCancel = { status.text = "Pair this TV to use the server." })
                                return@runOnUiThread
                            }
                            is IllegalArgumentException -> error.message
                                ?: "Enter a host and port, e.g. 192.168.1.20:5000."
                            is IOException -> if (error.javaClass == IOException::class.java) error.message
                                else "Server unreachable. Check the address and Wi-Fi."
                            else -> "Couldn’t read the wallpaper. Check the server."
                        }
                    }
                }
            }
        }
        style.setOnClickListener {
            val dialog = Menu("Appearance")
            val sizeRow = ChoiceRow(this, "Resolution", Resolution.entries, size) { it.label }
            val done = button("Done")
            val hint = label("", 12, muted)
            fun setHint(value: String) { hint.text = navHint(value) }
            fun sizeHint() = when {
                sizeRow.choice == Resolution.UHD -> "3840 × 2160. Best detail on a 4K display."
                mode == Mode.SERVER -> "1920 × 1080. The TV downsizes the server image."
                else -> "1920 × 1080. Faster rendering and lower memory use."
            }
            var newLook = NewChanges.unseenAppearance(
                prefs.getString(NewChanges.PREFS_APPEARANCE_SEEN, ""))
            val look = navigation().apply {
                Cinema.primary(this)
                textSize = 17f
                text = if (newLook) boxed("Customize look", "New") else "Customize look"
                icons(R.drawable.sparkles, R.drawable.arrow_right)
                setOnFocusChangeListener { _, focused ->
                    if (focused) setHint("Preview themes, artwork, ratings and streaming logos.")
                }
            }
            dialog.pinTop(look, 52, 4)
            dialog.pinTop(Space(this), 8)
            look.setOnClickListener {
                if (newLook) {
                    newLook = false
                    prefs.edit().putString(NewChanges.PREFS_APPEARANCE_SEEN,
                        NewChanges.APPEARANCE_VERSION).apply()
                    look.text = "Customize look"
                    refreshNewDots?.invoke()
                }
                val card = Wallpapers.playableCards(this).find { it.file == displayedFile }
                lookMenu(theme, card) { savedTheme ->
                    theme = savedTheme
                    FocusPlayback.shared.refreshChannels(applicationContext, force = true)
                    style.showAppearance()
                    val message = "Look saved. Generate wallpapers to apply it."
                    setHint(message)
                    status.text = message
                }
            }
            dialog.panel.put(sizeRow, 48)
            dialog.boxScroll(menuBoxHeight(1, 1, 48))
            sizeRow.setOnFocusChangeListener { _, focused -> if (focused) setHint(sizeHint()) }
            sizeRow.changed = { setHint(sizeHint()) }
            dialog.pin(hint, 42, 4)
            dialog.pin(done, 48, 4)
            done.setOnFocusChangeListener { _, focused ->
                if (focused) setHint("Generate wallpapers to apply changes to your look or resolution.")
            }
            done.setOnClickListener {
                if (size != sizeRow.choice) {
                    size = sizeRow.choice
                    style.showAppearance()
                    status.setText(R.string.resolution_changed)
                    connect.requestFocus()
                }
                dialog.dismiss()
            }
            dialog.open(look, 400)
        }
        rotation.setOnClickListener {
            prefs.edit().putBoolean(FocusPlayback.SEEN, true).apply()
            rotation.setNew(false)
            val dialog = Menu("Rotation")
            val panel = dialog.panel
            val amount = ChoiceRow(this, "Batch size", (1..100).toList(), batch, continuous = true) { it.toString() }
            val selectedArtwork = ArtworkSelection.saved(prefs.getString("artworkSelection", null))
            val artwork = ChoiceRow(this, "Backdrops per title", ArtworkSelection.entries, selectedArtwork) { it.label }
            val following = prefs.getBoolean(FocusPlayback.PREF, false)
            val follow = ChoiceRow(this, getString(R.string.follow_title), listOf(false, true), following) {
                if (it) "On" else "Off"
            }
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
            fun row(button: Button, help: () -> String) {
                panel.put(button, 48)
                button.setOnFocusChangeListener { view, focused ->
                    if (focused) {
                        dialog.alignListEdge(view)
                        setHint(help())
                    }
                }
            }
            row(amount) { "Total wallpapers, including extra backdrops. OK cycles through presets." }
            amount.setOnClickListener {
                amount.pick(listOf(1, 5, 10, 20, 40, 60, 100).firstOrNull { it > amount.choice } ?: 1)
            }
            fun artworkHint() = when (artwork.choice) {
                ArtworkSelection.PRIMARY -> "Use the main TMDB backdrop for each title."
                ArtworkSelection.RANDOM -> "Pick one image per title on each generation. Avoid the last image when possible."
                else -> "Use up to ${artwork.choice.maximum} images per title. Batch size still limits the total."
            }
            row(artwork) { artworkHint() }
            artwork.changed = { setHint(artworkHint()) }
            row(follow) {
                getString(if (mode == Mode.SERVER) R.string.follow_server_hint else R.string.follow_title_hint)
            }
            val delay = ChoiceRow(this, getString(R.string.focus_delay), FocusPlayback.delays,
                FocusPlayback.delayMs(this)) { if (it == 0) "Instant" else "$it ms" }
            row(delay) { getString(R.string.focus_delay_hint) }
            var options = ChannelOptions.load(prefs)
            val channels = SettingRow(this).apply {
                title = "Channels"
                setIcon(0)
                setChevron(true)
            }
            fun showFocusOptions() {
                delay.visibility = if (follow.choice) View.VISIBLE else View.GONE
                channels.visibility = if (follow.choice && Build.VERSION.SDK_INT >= 26) View.VISIBLE else View.GONE
                if (options.selected.isEmpty()) channels.value = "Off"
                else channels.setChoices("${options.selected.size} selected", "${options.limit} each")
            }
            panel.put(channels, 48)
            showFocusOptions()
            follow.changed = { showFocusOptions() }
            channels.setOnFocusChangeListener { _, focused ->
                if (focused) setHint(getString(R.string.channels_hint))
            }
            channels.setOnClickListener {
                channelsMenu(dialog, options) {
                    options = it
                    showFocusOptions()
                }
            }
            val refreshHelp = "How often to fetch a new title for the rotation. Your launcher controls when wallpapers change."
            row(timer) { refreshHelp }
            timer.changed = { setHint(refreshHelp) }
            row(autoRow) { "How often to generate a fresh batch automatically. Off disables it." }
            autoRow.changed = { setHint("How often to generate a fresh batch automatically. Off disables it.") }
            val familyHelp = "Avoid non-family titles. Allows G, PG, TV-Y, TV-Y7, TV-G and TV-PG."
            row(familyRow) { familyHelp }
            familyRow.changed = { setHint(familyHelp) }
            dialog.boxScroll(menuBoxHeight(panel.childCount - 2, menuRowCapacity(178, 48), 48))
            dialog.pin(hint, 42, 4)
            dialog.pin(done, 48, 4)
            val doneHelp = "Save settings. Generate wallpapers to apply artwork changes."
            done.setOnFocusChangeListener { _, focused -> if (focused) setHint(doneHelp) }
            done.setOnClickListener {
                val chosenFamily = familyRow.choice
                val familyChanged = chosenFamily != familyOnly
                options.save(prefs.edit()).putInt("interval", timer.choice)
                    .putString("artworkSelection", artwork.choice.name)
                    .putInt("autoGenerate", autoRow.choice)
                    .putBoolean(FocusPlayback.PREF, follow.choice)
                    .putInt(FocusPlayback.DELAY_PREF, delay.choice)
                    .putBoolean("familyOnly", chosenFamily).apply()
                familyOnly = chosenFamily
                if (following != follow.choice || familyChanged) {
                    FocusPlayback.shared.reset()
                    if (!follow.choice) {
                        val app = applicationContext
                        Wallpapers.worker.execute { FocusPlayback.folder(app).deleteRecursively() }
                    }
                    Wallpapers.notifyProvider(this)
                }
                FocusPlayback.shared.refreshChannels(applicationContext, force = true)
                dialog.dismiss()
                if (batch != amount.choice || familyChanged || artwork.choice != selectedArtwork) {
                    batch = amount.choice
                    showRotation()
                    connect.text = generateLabel()
                    if (familyChanged) showCached()
                    status.text = when {
                        familyChanged && chosenFamily -> "Family ratings on. Generate to refresh your wallpapers."
                        familyChanged -> "Family ratings off. Generate to refresh your wallpapers."
                        else -> "Generate wallpapers to apply your changes."
                    }
                    connect.requestFocus()
                }
            }
            dialog.open(amount, 400)
        }
        connect.setOnClickListener { refresh() }
        address.setOnEditorActionListener { _, _, _ -> picker.requestFocus(); false }
        setContentView(FrameLayout(this).apply {
            addView(Ambient(this@SettingsActivity))
            addView(root)
        })
        controls()
        refreshAccounts()
        showCached()
        syncListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (!isDestroyed) {
                if (UpdateChecker.isPref(key)) refreshUpdateBanner()
                if (!running && mode == Mode.SERVER &&
                    (key == "serverProgress" || key == "serverJob")) {
                    showCached()
                    connect.text = generateLabel()
                    status.text = prefs.getString("serverProgress", "")
                }
            }
        }.also { prefs.registerOnSharedPreferenceChangeListener(it) }
        updateCheck = {
            if (UpdateChecker.isStale(applicationContext)) UpdateChecker.refresh(applicationContext)
            refreshUpdateBanner()
        }
        ServerSync.resume(applicationContext)
        if (mode == Mode.SERVER && address.text.isEmpty()) address.requestFocus() else connect.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        updateCheck?.invoke()
    }

    override fun onDestroy() {
        syncListener?.let { Wallpapers.prefs(this).unregisterOnSharedPreferenceChangeListener(it) }
        syncListener = null
        updateCheck = null
        refreshNewDots = null
        ListWebServer.stop()
        super.onDestroy()
    }
}

class PreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        immersive()
        val name = intent.getStringExtra("file") ?: return finish()
        val streamed = intent.getBooleanExtra("streamed", false)
        val view = ImageView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            setOnClickListener { finish() }
        }
        val unavailable = TextView(this).apply {
            setText(R.string.preview_unavailable)
            setTextColor(Color.WHITE)
            textSize = 16f
            visibility = View.GONE
        }
        setContentView(FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(-1, -1))
            addView(unavailable, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        })
        showFile(view, name, streamed, resources.displayMetrics.widthPixels) {
            unavailable.visibility = View.VISIBLE
        }
    }
}
