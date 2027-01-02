package tv.lobbycard

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.TransitionDrawable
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
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

import tv.lobbycard.Cinema.accent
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
                               fade: Boolean = false,
                               onUnavailable: () -> Unit) {
    val request = Any()
    image.tag = request
    if (!fade) image.setImageDrawable(null)
    val app = applicationContext
    Wallpapers.previews.execute {
        if (image.tag !== request) return@execute
        val bitmap = try {
            Wallpapers.previewFile(app, name, streamed)?.inputStream()?.use { stream ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFileDescriptor(stream.fd, null, options)
                stream.channel.position(0)
                options.inJustDecodeBounds = false
                options.inSampleSize = if (fade) screensaverSample(options.outWidth, options.outHeight,
                    displayWidth, Runtime.getRuntime().maxMemory()) else 1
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
                image.setImageDrawable(null)
                onUnavailable()
            } else {
                val previous = image.drawable
                if (fade && previous != null && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())) {
                    val from = if (previous is TransitionDrawable) previous.getDrawable(1) else previous
                    val next = BitmapDrawable(resources, bitmap)
                    val transition = TransitionDrawable(arrayOf(from, next))
                    val duration = 300
                    image.setImageDrawable(transition)
                    transition.startTransition(duration)
                    image.postDelayed({
                        // Keep just the current bitmap after the fade, even while the next file loads.
                        if (image.drawable === transition) image.setImageDrawable(next)
                    }, duration.toLong())
                } else image.setImageBitmap(bitmap)
            }
        }
    }
}

class SettingsActivity : Activity() {
    private var onPreviewReturn: ((String) -> Unit)? = null
    private val inter by lazy { bundledFont(R.font.inter_medium) }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    /** Unified QR code: light modules on a dark rounded tile, no white card. */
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
    private fun previewCaption(value: String) = label(value, 13, muted).apply {
        minHeight = dp(28)
        setPadding(0, dp(4), 0, dp(4))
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
        setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_DPAD_RIGHT || compoundDrawablesRelative[2] == null)
                return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) performClick()
            true
        }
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
        addView(View(this@SettingsActivity).apply { setBackgroundColor(accent) },
            LinearLayout.LayoutParams(dp(3), dp(12)))
        addView(label("LISTS", 11, accent).apply {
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
            intArrayOf(charcoal, charcoal, accent)))
        if (icon != 0) icons(icon)
        setOnClickListener { action() }
    }

    private fun providerIcon(provider: String) = when (provider) {
        "TMDB" -> R.drawable.service_tmdb
        "Trakt" -> R.drawable.service_trakt
        "Simkl" -> R.drawable.service_simkl
        "Jellyfin" -> R.drawable.service_jellyfin
        "MDBList" -> R.drawable.service_mdblist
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

    private var showSettingsPage: ((View) -> Unit)? = null
    private var hideSettingsPage: ((View) -> Unit)? = null
    private val settingsPages = mutableListOf<Menu>()
    private var currentCategory: SettingsCategory? = null
    private var exitCategoryPage: (() -> Unit)? = null
    private var lastExitBackAt = 0L

    private fun warnBeforeExit() {
        val now = SystemClock.uptimeMillis()
        if (now - lastExitBackAt <= 2000L) {
            lastExitBackAt = 0L
            finish()
        } else {
            lastExitBackAt = now
            Toast.makeText(this, R.string.back_exit_warning, Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("GestureBackNavigation")
    private inner class Menu(title: String, version: String? = null, private val inline: Boolean = false)
        : android.app.Dialog(this@SettingsActivity) {
        var onBack: (() -> Unit)? = null
        var interceptBack: (() -> Boolean)? = null
        var onPageClosed: (() -> Unit)? = null
        var initialFocus: View? = null
        private var backCallback: Any? = null
        private val pageTitle = label(title, if (version == null) 21 else 26).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        }
        private val reset = button("Reset").apply {
            textSize = 13f
            Cinema.settingsPill(this)
            visibility = View.GONE
        }
        private val header = LinearLayout(this@SettingsActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@SettingsActivity).apply {
                setImageResource(R.drawable.arrow_left)
                setImageTintList(android.content.res.ColorStateList.valueOf(white))
                scaleType = ImageView.ScaleType.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(pageTitle, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(4) })
            addView(reset, LinearLayout.LayoutParams(dp(55), dp(48)))
        }
        /** Rounded card that stays a fixed size; the header and footer never scroll. */
        private val card = CinemaColumn(this@SettingsActivity).apply {
            background = roundedBox(Color.rgb(23, 22, 28), 20, 0x24FFFFFF)
            setPadding(dp(24), dp(20), dp(24), dp(22))
            clipChildren = true
            clipToPadding = true
            if (version != null) put(label("Version $version", 13, muted), 21)
            put(header, 48)
        }
        fun setHeading(title: String, onReset: (() -> Unit)? = null) {
            pageTitle.visibility = View.VISIBLE
            pageTitle.text = title
            pageTitle.textSize = if (onReset == null) 21f else 17f
            reset.visibility = if (onReset == null) View.GONE else View.VISIBLE
            reset.contentDescription = "Reset $title"
            reset.setOnClickListener(if (onReset == null) null else View.OnClickListener { onReset() })
        }
        fun hideTitle() { pageTitle.visibility = View.GONE }
        fun isCategoryRootPage(category: SettingsCategory?): Boolean = when (category) {
            SettingsCategory.LIBRARY -> pageTitle.text == "Library"
            SettingsCategory.APPEARANCE -> pageTitle.text == "Customize look"
            SettingsCategory.ROTATION -> pageTitle.text == "Rotation"
            SettingsCategory.CHANNELS -> pageTitle.text == "Channels"
            SettingsCategory.SCREENSAVER -> pageTitle.text == getString(R.string.screensaver_title)
            SettingsCategory.MODE -> pageTitle.text == "Mode"
            SettingsCategory.ACCOUNTS -> pageTitle.text == "Accounts"
            SettingsCategory.ABOUT -> pageTitle.text == "About"
            else -> false
        }
        fun focusInitial(): View? =
            initialFocus?.takeIf { it.isShown && it.isFocusable } ?:
            card.getFocusables(View.FOCUS_FORWARD).firstOrNull { it !is ScrollView && it.isShown } ?:
            scroll.takeIf { it.isShown }
        private var wholeRowHeight = 0
        private val scroll = object : ScrollView(this@SettingsActivity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val height = View.MeasureSpec.getSize(heightMeasureSpec)
                val fittedHeight = if (wholeRowHeight > 0 && height >= wholeRowHeight) {
                    View.MeasureSpec.makeMeasureSpec(height - height % wholeRowHeight,
                        View.MeasureSpec.getMode(heightMeasureSpec))
                } else heightMeasureSpec
                super.onMeasure(widthMeasureSpec, fittedHeight)
            }
        }.apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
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
        /** Fixed footer for actions and form feedback. */
        private val footer = CinemaColumn(this@SettingsActivity).apply {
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
                        handleBack()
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
            if (inline) return
            boxHeightDp = heightDp
            scroll.isFillViewport = false
            scroll.clipToOutline = true
            scroll.background = roundedBox(Pairing.qrTile, 12, Cinema.edge)
            scroll.setPadding(dp(3), dp(2), dp(3), dp(2))
            scroll.layoutParams = LinearLayout.LayoutParams(-1, dp(heightDp))
            scroll.requestLayout()
        }
        /** Fit uniform rows between the pinned controls and the bottom of the page. */
        fun fitWholeRows(heightDp: Int) {
            wholeRowHeight = dp(heightDp)
            scroll.isSmoothScrollingEnabled = false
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
        fun handleBack() {
            if (interceptBack?.invoke() == true) return
            if (onBack != null) goBack() else dismiss()
        }
        override fun dismiss() {
            if (settingsPages.remove(this)) {
                hideSettingsPage?.invoke(card)
                onPageClosed?.invoke()
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                (backCallback as? android.window.OnBackInvokedCallback)?.let {
                    onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
                }
                backCallback = null
            }
            super.dismiss()
        }
        override fun isShowing() = this in settingsPages || super.isShowing()

        fun open(initial: View?, width: Int = 380, height: Int = -2) {
            val host = showSettingsPage
            if (inline && host != null) {
                fun styleRows(view: View) {
                    when (view) {
                        is SettingRow -> view.useSettingsSurface()
                        is ViewGroup -> for (index in 0 until view.childCount) styleRows(view.getChildAt(index))
                    }
                }
                styleRows(card)
                card.background = null
                card.setPadding(0, 0, 0, 0)
                card.gravity = Gravity.TOP
                panel.gravity = Gravity.TOP
                scroll.isFillViewport = false
                if (panel.childCount == 0) scroll.visibility = View.GONE
                else scroll.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
                if (top.visibility == View.VISIBLE && panel.childCount == 0)
                    top.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
                if (isCategoryRootPage(currentCategory)) {
                    val previous = interceptBack
                    interceptBack = {
                        if (previous?.invoke() == true) true
                        else {
                            exitCategoryPage?.invoke()
                            true
                        }
                    }
                }
                initialFocus = initial
                settingsPages += this
                host(card)
                return
            }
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
                    handleBack()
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

    private val accountRows = listOf(
        listOf("TMDB", "MDBList", "Trakt", "Simkl", "WeTrakr"),
        listOf("Jellyfin", "Emby", "Plex")
    )

    private fun accountIcon(provider: String) = when (provider) {
        "TMDB" -> R.drawable.service_tmdb_color
        "MDBList" -> R.drawable.service_mdblist_color
        "Trakt" -> R.drawable.service_trakt_color
        "Simkl" -> R.drawable.service_simkl_color
        "WeTrakr" -> R.drawable.service_wetrakr_color
        "Jellyfin" -> R.drawable.service_jellyfin_color
        "Plex" -> R.drawable.service_plex_color
        "Emby" -> R.drawable.service_emby_color
        else -> R.drawable.account
    }
    private fun sourcesFor(provider: String) = Source.entries.filter { it.provider == provider }
    private fun sourceFor(provider: String) = sourcesFor(provider).first()
    private val selectedLists = mutableMapOf<Source, LibraryList>()
    private fun sourceLabel(source: Source): String = selectedLists[source]?.title ?: source.label

    private fun accountState(provider: String, saved: Boolean) = if (!saved) when (provider) {
        "TMDB" -> "Set up"
        "Trakt", "Simkl", "WeTrakr" -> "Connect"
        "Jellyfin", "Plex", "Emby" -> "Sign in"
        "MDBList" -> "Set key"
        else -> "Set up"
    } else when (provider) {
        "TMDB" -> "Saved"
        "Trakt", "Simkl", "WeTrakr" -> "Connected"
        "Jellyfin", "Plex", "Emby" -> "Signed in"
        "MDBList" -> "Saved"
        else -> "Saved"
    }

    private fun loadSaved(callback: (Set<String>) -> Unit) {
        val names = accountRows.flatten()
        Wallpapers.worker.execute {
            val saved = runCatching {
                val c = applicationContext
                if (!Vault.configured(c)) emptySet() else {
                    val keys = Vault.load(c)
                    names.filterTo(mutableSetOf()) { provider ->
                        if (provider == "MDBList") keys.ratings.isNotBlank()
                        else keys.account(provider) != null
                    }
                }
            }.getOrElse { setOf(Source.TRENDING.provider) }
            runOnUiThread { if (!isDestroyed) callback(saved) }
        }
    }

    private fun manageAccountFor(provider: String, saved: Boolean, done: (String) -> Unit,
                                 onBack: (() -> Unit)? = null) {
        when (provider) {
            "Trakt", "WeTrakr" -> {
                fun open(clientId: String) {
                    if (provider == "Trakt") trackingAccount(provider, saved, done, onBack, clientId)
                    else wetrakrAccount(saved, done, onBack, clientId)
                }
                if (!saved) open("")
                else Wallpapers.worker.execute {
                    val clientId = runCatching { Vault.load(applicationContext).account(provider)?.client }
                        .getOrNull().orEmpty()
                    runOnUiThread { if (!isFinishing && !isDestroyed) open(clientId) }
                }
            }
            "Simkl" -> trackingAccount(provider, saved, done, onBack)
            "Plex" -> plexAccount(saved, done, onBack)
            else -> providerAccess(provider, saved, done, onBack)
        }
    }

    private fun chooseSource(current: Source, currentMedia: MediaFilter,
                             focusProvider: String? = null,
                             onBack: (() -> Unit)? = null,
                             select: (Source, MediaFilter) -> Unit) {
        val dialog = Menu("Add a list", inline = true)
        dialog.onBack = onBack
        val panel = dialog.panel
        var initial: View? = null
        val preferred = focusProvider ?: current.provider
        val providers = accountRows.flatten()
        for (provider in providers) {
            val options = sourcesFor(provider)
            val summary = if (provider == current.provider) sourceLabel(current)
                else options.firstOrNull()?.label ?: accountOnlyLabel(provider)
            val row = SettingRow(this).apply {
                title = provider
                value = summary
                setIcon(accountIcon(provider), colorful = true)
                setChevron(true)
            }
            panel.put(row, 48, 6)
            if (provider == preferred) initial = row
            row.setOnClickListener {
                dialog.onBack = null
                dialog.dismiss()
                providerMenu(provider, current, currentMedia, select, back = {
                    chooseSource(current, currentMedia, provider, onBack, select)
                })
            }
        }
        dialog.boxScroll(menuBoxHeight(providers.size, menuRowCapacity(122)))
        dialog.open(initial)
    }

    private fun accountOnlyLabel(provider: String) = when (provider) {
        "MDBList" -> "Ratings only"
        else -> "Account"
    }

    private fun providerMenu(provider: String, current: Source, currentMedia: MediaFilter,
                             select: (Source, MediaFilter) -> Unit, notice: String? = null,
                             back: (() -> Unit)? = null, focusAccount: Boolean = false) {
        loadSaved { saved ->
            if (isFinishing || isDestroyed) return@loadSaved
            val dialog = Menu(provider, inline = true)
            dialog.onBack = back
            val panel = dialog.panel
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
            account.setOnClickListener {
                if (!available) {
                    Toast.makeText(this, "Set up TMDB first for artwork and metadata.", Toast.LENGTH_SHORT).show()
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
            var listRows = 0
            notice?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
            val lists = sourcesFor(provider)
            if (lists.isEmpty()) {
                panel.put(label("${accountOnlyLabel(provider)} · No lists available", 13, muted), 44, 8)
                dialog.open(account, 490)
                return@loadSaved
            }
            dialog.pinTop(listsHeader(), 24, 6)
            for (source in lists) {
                if (source.custom) {
                    val row = navigation().apply {
                        text = boxed(source.label, selectedLists[source]?.title?.take(25) ?: when (source) {
                            Source.TMDB_LIST -> "Add by URL"
                            Source.TMDB_DISCOVER -> "Custom filters"
                            Source.SIMKL_CUSTOM -> "PRO / VIP"
                            else -> "Browse"
                        })
                        textSize = 14f
                        setSingleLine()
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        icons(providerIcon(provider), R.drawable.arrow_right)
                    }
                    val canOpen = when (source) {
                        Source.TMDB_LIST, Source.TMDB_DISCOVER -> true
                        Source.TRAKT_CUSTOM -> available
                        else -> available && connected
                    }
                    if (!canOpen) {
                        row.isEnabled = false
                        row.isFocusable = false
                        row.alpha = 0.38f
                    } else {
                        if (!focusAccount && source == current) initial = row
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
                    row.isEnabled = false
                    row.isFocusable = false
                    row.isClickable = false
                    row.alpha = 0.38f
                    row.contentDescription = "${source.label}, needs $provider access"
                } else {
                    if (!focusAccount && source == current) initial = row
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
            dialog.boxScroll(menuBoxHeight(listRows, menuRowCapacity(214)))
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

    private fun librarySetSummary(include: Set<String>, exclude: Set<String>): String {
        val parts = buildList {
            if (include.isNotEmpty()) add("Include ${include.size}")
            if (exclude.isNotEmpty()) add("Exclude ${exclude.size}")
        }
        return parts.joinToString(" · ").ifEmpty { "Any" }
    }

    private fun libraryFiltersSummary(filters: LibraryFilters, country: String): String {
        if (!filters.isActive) return "Any title"
        val count = filters.ruleCount
        val certification = filters.includeCertifications.isNotEmpty() ||
            filters.excludeCertifications.isNotEmpty()
        return "$count ${if (count == 1) "rule" else "rules"}" +
            if (certification) " · $country ratings" else ""
    }

    private fun libraryDateSummary(from: LocalDate?, through: LocalDate?): String = when {
        from == null && through == null -> "Any"
        through == null -> "From $from"
        from == null -> "Through $through"
        else -> "$from to $through"
    }

    private fun libraryCertificationSummary(filters: LibraryFilters, country: String): String {
        val summary = librarySetSummary(filters.includeCertifications, filters.excludeCertifications)
        return if (summary == "Any") "Any · $country ratings" else "$summary · $country"
    }

    private fun libraryEntryValue(entry: LibraryEntry): String =
        "${if (entry.enabled) "On" else "Off"} · Up to ${entry.titleCap} " +
            (if (entry.titleCap == 1) "title" else "titles") + " · " +
            if (entry.filterSource == ListFilterSource.GLOBAL) "Global filters" else "Custom filters"

    private fun librarySummary(state: LibraryState): String {
        val enabled = state.enabled
        if (enabled.isEmpty()) return "No lists enabled"
        val lists = "${enabled.size} ${if (enabled.size == 1) "list" else "lists"}"
        return if (state.globalFilters.isActive)
            "$lists · ${state.globalFilters.ruleCount} global " +
                (if (state.globalFilters.ruleCount == 1) "rule" else "rules")
        else lists
    }

    private fun libraryCommonFirst(entries: List<Pair<String, String>>, common: List<String>):
        List<Pair<String, String>> {
        val byCode = entries.associateBy { it.first }
        val commonEntries = common.mapNotNull { byCode[it] }
        val commonSet = common.toSet()
        val rest = entries.filter { it.first !in commonSet }
            .sortedBy { it.second.lowercase(Locale.ROOT) }
        return commonEntries + rest
    }

    private val libraryLanguageOptions: List<Pair<String, String>> by lazy {
        val common = listOf("en", "ko", "ja", "es", "fr", "de", "hi", "zh", "it", "pt",
            "th", "tl", "id", "tr", "ru")
        val entries = Locale.getISOLanguages().mapNotNull { code ->
            val name = runCatching {
                Locale.Builder().setLanguage(code).build().getDisplayLanguage(Locale.ENGLISH)
            }.getOrNull()
            if (name.isNullOrBlank() || name.equals(code, ignoreCase = true)) null else code to name
        }.distinctBy { it.first }
        libraryCommonFirst(entries, common)
    }

    private val libraryCountryOptions: List<Pair<String, String>> by lazy {
        val common = listOf("US", "GB", "CA", "AU", "KR", "JP", "CN", "IN", "FR", "DE",
            "ES", "IT", "MX", "BR", "TH", "PH")
        val entries = Locale.getISOCountries().map { code ->
            val name = Locale("", code).getDisplayCountry(Locale.ENGLISH).ifBlank { code }
            code to name
        }
        libraryCommonFirst(entries, common)
    }

    private val libraryGenreOptions: List<Pair<String, String>> by lazy {
        libraryGenres.map { it.key to it.label }.sortedBy { it.second.lowercase(Locale.ROOT) }
    }

    private fun libraryCertificationOptions(country: String): List<String> {
        val known = libraryCertificationRatings[country].orEmpty()
        val tvGeneral = listOf("TV-Y", "TV-Y7", "TV-G", "TV-PG", "TV-14", "TV-MA")
        return if (country == "US") known else (known + tvGeneral).distinct()
    }

    private val libraryCertificationRatings = mapOf(
        "US" to listOf("G", "PG", "PG-13", "R", "NC-17", "TV-Y", "TV-Y7", "TV-G",
            "TV-PG", "TV-14", "TV-MA"),
        "CA" to listOf("G", "PG", "14A", "18A", "R", "TV-Y", "TV-Y7", "TV-G", "TV-PG",
            "TV-14", "TV-MA"),
        "GB" to listOf("U", "PG", "12", "12A", "15", "18", "R18"),
        "AU" to listOf("G", "PG", "M", "MA15+", "R18+", "TV-G", "TV-PG", "TV-14", "TV-MA"),
        "NZ" to listOf("G", "PG", "M", "R13", "R15", "R16", "R18"),
        "KR" to listOf("ALL", "12", "15", "19"),
        "JP" to listOf("G", "PG12", "R15+", "R18+"),
        "FR" to listOf("TP", "-10", "-12", "-16", "-18"),
        "DE" to listOf("0", "6", "12", "16", "18"),
        "ES" to listOf("TP", "+7", "+12", "+16", "+18"),
        "IT" to listOf("T", "VM14", "VM18"),
        "IN" to listOf("U", "U/A", "A", "S"),
        "BR" to listOf("L", "10", "12", "14", "16", "18"),
        "MX" to listOf("AA", "A", "B", "B15", "C", "D"),
        "PH" to listOf("G", "PG", "R-13", "R-16", "R-18", "TV-G", "TV-PG", "TV-14"),
        "TH" to listOf("G", "PG", "PG-13", "R", "R-15", "R-18", "R-20"),
        "ID" to listOf("SU", "13+", "17+", "21+")
    )

    private fun libraryCountryName(code: String): String =
        Locale("", code).getDisplayCountry(Locale.ENGLISH).takeIf { it.isNotBlank() } ?: code

    private fun libraryCountryLabel(code: String, name: String): String =
        if (name.equals(code, ignoreCase = true)) code else "$name ($code)"

    private fun libraryChangeCountry(country: String, onChanged: () -> Unit) {
        val prefs = Wallpapers.prefs(this)
        fun clear(filters: LibraryFilters) =
            filters.copy(includeCertifications = emptySet(), excludeCertifications = emptySet())
        LibraryStore.update(prefs) { state ->
            state.copy(
                certificationCountry = country,
                globalFilters = clear(state.globalFilters),
                entries = state.entries.map { it.copy(customFilters = clear(it.customFilters)) }
            )
        }
        onChanged()
    }

    private fun libraryUpdateEntry(entryId: String, onChanged: () -> Unit,
                                   change: (LibraryEntry) -> LibraryEntry): LibraryEntry? {
        val prefs = Wallpapers.prefs(this)
        var changed: LibraryEntry? = null
        LibraryStore.update(prefs) { state ->
            state.copy(entries = state.entries.map { entry ->
                if (entry.id == entryId) change(entry).also { changed = it } else entry
            })
        }
        onChanged()
        return changed
    }

    private fun libraryOrderedOptions(options: List<Pair<String, String>>, include: Set<String>,
                                      exclude: Set<String>): List<Pair<String, String>> {
        val all = options.toMutableList()
        val known = options.mapTo(mutableSetOf()) { it.first }
        (include + exclude).filter { it !in known }.sorted().forEach { all += it to it }
        val (selected, rest) = all.partition { it.first in include || it.first in exclude }
        return selected + rest
    }

    private fun libraryValuePicker(
        title: String,
        options: List<Pair<String, String>>,
        include: Set<String>,
        exclude: Set<String>,
        onApply: (Set<String>, Set<String>) -> Unit,
        onBack: () -> Unit,
        addCustom: Boolean = false,
        focusKey: String? = null
    ) {
        val dialog = Menu(title, inline = true)
        dialog.onBack = onBack
        var currentInclude = include
        var currentExclude = exclude
        var initial: View? = null
        val ordered = libraryOrderedOptions(options, include, exclude)
        val selectedOptions = ordered.filter { it.first in include || it.first in exclude }
        val restOptions = ordered.filterNot { it.first in include || it.first in exclude }
        var firstRow: View? = null
        fun valueRows(items: List<Pair<String, String>>) {
            for ((key, name) in items) {
                val start = when {
                    key in currentExclude -> "Exclude"
                    key in currentInclude -> "Include"
                    else -> "Off"
                }
                val row = ChoiceRow(this, name, listOf("Off", "Include", "Exclude"), start,
                    choiceSpaceDp = 112) { it }
                row.setOnFocusChangeListener { _, focused ->
                    if (focused) dialog.alignListEdge(row)
                }
                row.changed = {
                    currentInclude = currentInclude.toMutableSet().apply { remove(key) }
                    currentExclude = currentExclude.toMutableSet().apply { remove(key) }
                    when (row.choice) {
                        "Include" -> currentInclude = currentInclude + key
                        "Exclude" -> currentExclude = currentExclude + key
                    }
                    onApply(currentInclude, currentExclude)
                }
                dialog.panel.put(row, 48, 6)
                if (firstRow == null) firstRow = row
                if (key == focusKey) initial = row
            }
        }
        if (selectedOptions.isNotEmpty()) {
            dialog.panel.put(section("Selected"), 24, 6)
            valueRows(selectedOptions)
        }
        if (restOptions.isNotEmpty()) {
            if (selectedOptions.isNotEmpty()) dialog.panel.put(section("All values"), 24, 8)
            valueRows(restOptions)
        }
        if (addCustom) {
            val label = if (title.contains("Certification", ignoreCase = true)) "Add a rating…" else "Add a value…"
            val add = navigation().apply {
                text = label
                setOnClickListener {
                    dialog.onBack = null
                    dialog.dismiss()
                    libraryTextForm(label.removeSuffix("…"), "Rating, e.g. TV-14", onBack = {
                        libraryValuePicker(title, options, currentInclude, currentExclude, onApply,
                            onBack, addCustom, focusKey)
                    }) { value ->
                        val stored = value.uppercase(Locale.ROOT)
                        val nextInclude = currentInclude + stored
                        val nextExclude = currentExclude - stored
                        onApply(nextInclude, nextExclude)
                        libraryValuePicker(title, options, nextInclude, nextExclude, onApply,
                            onBack, addCustom, focusKey = stored)
                    }
                }
            }
            dialog.panel.put(add, 46, 8)
        }
        dialog.boxScroll(menuBoxHeight(dialog.panel.childCount, menuRowCapacity(170)))
        val first = initial ?: firstRow ?: dialog.panel.getChildAt(dialog.panel.childCount - 1)
        dialog.open(first, 540)
    }

    private fun libraryTextForm(title: String, hintText: String, value: String = "",
                                onBack: () -> Unit, onSave: (String) -> Unit) {
        val dialog = Menu(title)
        dialog.onBack = onBack
        val field = listField(hintText, value)
        dialog.panel.put(field, 48, 8)
        val add = button("Add").apply {
            setOnClickListener {
                val text = field.text.toString().trim()
                if (text.isEmpty()) {
                    field.error = "Enter a value first."
                    field.requestFocus()
                } else {
                    dialog.onBack = null
                    dialog.dismiss()
                    onSave(text)
                }
            }
        }
        dialog.pin(add, 46, 6)
        dialog.open(field, 470)
    }

    private fun libraryCountryPicker(title: String, current: String,
                                     onPick: (String) -> Unit, onBack: () -> Unit) {
        val dialog = Menu(title, inline = true)
        dialog.onBack = onBack
        var initial: View? = null
        for ((code, name) in libraryCountryOptions) {
            val row = navigation().apply {
                text = (if (code == current) "✓  " else "") + libraryCountryLabel(code, name)
                setOnFocusChangeListener { _, focused ->
                    if (focused) dialog.alignListEdge(this)
                }
                setOnClickListener {
                    dialog.onBack = null
                    dialog.dismiss()
                    onPick(code)
                }
            }
            dialog.panel.put(row, 46, 6)
            if (code == current) initial = row
        }
        dialog.boxScroll(menuBoxHeight(dialog.panel.childCount, menuRowCapacity(150)))
        dialog.open(initial ?: dialog.panel.getChildAt(0), 500)
    }

    private fun libraryDateEditor(title: String, from: LocalDate?, through: LocalDate?,
                                  onApply: (LocalDate?, LocalDate?) -> Unit, onBack: () -> Unit) {
        val dialog = Menu(title, inline = true)
        dialog.onBack = onBack
        var currentFrom = from
        var currentThrough = through
        var updating = false
        val years = listOf<Int?>(null) + (LocalDate.now().year downTo 1900).toList()
        val months = listOf<Int?>(null) + (1..12).toList()
        val days = listOf<Int?>(null) + (1..31).toList()
        fun yearText(value: Int?) = value?.toString() ?: "Any"
        fun partText(value: Int?) = value?.toString()?.padStart(2, '0') ?: "Any"
        fun bound(year: Int?, month: Int?, day: Int?, end: Boolean): LocalDate? {
            if (year == null) return null
            val m = month ?: if (end) 12 else 1
            val maxDay = java.time.YearMonth.of(year, m).lengthOfMonth()
            val d = (day ?: if (end) maxDay else 1).coerceIn(1, maxDay)
            return LocalDate.of(year, m, d)
        }
        val fromYear = ChoiceRow<Int?>(this, "From year", years, from?.year, continuous = true) { yearText(it) }
        val fromMonth = ChoiceRow<Int?>(this, "From month", months, from?.monthValue, continuous = true) { partText(it) }
        val fromDay = ChoiceRow<Int?>(this, "From day", days, from?.dayOfMonth, continuous = true) { partText(it) }
        val throughYear = ChoiceRow<Int?>(this, "Through year", years, through?.year, continuous = true) { yearText(it) }
        val throughMonth = ChoiceRow<Int?>(this, "Through month", months, through?.monthValue, continuous = true) { partText(it) }
        val throughDay = ChoiceRow<Int?>(this, "Through day", days, through?.dayOfMonth, continuous = true) { partText(it) }
        val rows = listOf(fromYear, fromMonth, fromDay, throughYear, throughMonth, throughDay)
        fun showBounds(start: LocalDate?, end: LocalDate?) {
            updating = true
            fromYear.pick(start?.year)
            fromMonth.pick(start?.monthValue)
            fromDay.pick(start?.dayOfMonth)
            throughYear.pick(end?.year)
            throughMonth.pick(end?.monthValue)
            throughDay.pick(end?.dayOfMonth)
            updating = false
        }
        fun commit() {
            if (updating) return
            val nextFrom = bound(fromYear.choice, fromMonth.choice, fromDay.choice, end = false)
            val nextThrough = bound(throughYear.choice, throughMonth.choice, throughDay.choice, end = true)
            if (nextFrom != null && nextThrough != null && nextFrom.isAfter(nextThrough)) {
                Toast.makeText(this, "Through date can’t be before From date.", Toast.LENGTH_SHORT).show()
                showBounds(currentFrom, currentThrough)
                return
            }
            currentFrom = nextFrom
            currentThrough = nextThrough
            onApply(currentFrom, currentThrough)
        }
        fun wire(row: ChoiceRow<Int?>) {
            row.changed = ::commit
            dialog.panel.put(row, 48, 6)
        }
        rows.forEach(::wire)
        val clearFrom = navigation().apply {
            text = "Clear From date"
            setOnClickListener {
                updating = true
                fromYear.pick(null)
                fromMonth.pick(null)
                fromDay.pick(null)
                updating = false
                currentFrom = null
                currentThrough = bound(throughYear.choice, throughMonth.choice, throughDay.choice, end = true)
                onApply(currentFrom, currentThrough)
            }
        }
        dialog.panel.put(clearFrom, 46, 8)
        val clearThrough = navigation().apply {
            text = "Clear Through date"
            setOnClickListener {
                updating = true
                throughYear.pick(null)
                throughMonth.pick(null)
                throughDay.pick(null)
                updating = false
                currentThrough = null
                currentFrom = bound(fromYear.choice, fromMonth.choice, fromDay.choice, end = false)
                onApply(currentFrom, currentThrough)
            }
        }
        dialog.panel.put(clearThrough, 46, 6)
        dialog.boxScroll(menuBoxHeight(dialog.panel.childCount, menuRowCapacity(160)))
        dialog.open(fromYear, 520)
    }

    private fun libraryConfirmCountry(country: String, onConfirm: () -> Unit, onBack: () -> Unit) {
        val dialog = Menu("Certification country")
        dialog.onBack = onBack
        val body = label("Change the Library certification country to " +
            "${libraryCountryName(country)} ($country)?\n\n" +
            "Certification include and exclude values will be cleared because rating names differ by country.",
            13, muted).apply {
            maxLines = 5
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        dialog.panel.put(body, 104, 2)
        val change = button("Change country").apply {
            Cinema.primary(this)
            setOnClickListener {
                dialog.onBack = null
                dialog.dismiss()
                onConfirm()
            }
        }
        val cancel = button("Cancel").apply {
            setOnClickListener { dialog.goBack() }
        }
        dialog.pin(cancel, 46, 8)
        dialog.pin(change, 46, 6)
        dialog.open(cancel, 480)
    }

    private fun ratingOptions(current: Double?): List<Double?> {
        val values = (0..100).map { it / 10.0 }.toMutableList()
        if (current != null && values.none { kotlin.math.abs(it - current) < 0.0001 }) values += current
        values.sort()
        return listOf(null) + values
    }

    private fun voteOptions(current: Int?): List<Int?> {
        val values = (0..500).map { it * 100 }.toMutableList()
        if (current != null && current !in values) values += current
        values.sort()
        return listOf(null) + values
    }

    private fun popularityOptions(current: Double?): List<Double?> {
        val values = (0..200).map { it.toDouble() }.toMutableList()
        if (current != null && values.none { kotlin.math.abs(it - current) < 0.0001 }) values += current
        values.sort()
        return listOf(null) + values
    }

    private fun openFilterEditor(
        title: String,
        onBack: () -> Unit,
        onChanged: () -> Unit,
        focusRow: String? = null,
        load: () -> Pair<LibraryFilters, String>,
        save: (LibraryFilters) -> Unit
    ) {
        val (initialFilters, country) = load()
        var filters = initialFilters
        fun reopen(focus: String?) = openFilterEditor(title, onBack, onChanged, focus, load, save)
        fun persist(next: LibraryFilters) {
            filters = next
            save(next)
            onChanged()
        }
        val dialog = Menu(title, inline = true)
        dialog.onBack = onBack
        val focusable = linkedMapOf<String, View>()

        fun setting(key: String, rowTitle: String, value: String, icon: Int,
                    click: () -> Unit): SettingRow {
            val row = SettingRow(this).apply {
                this.title = rowTitle
                this.value = value
                setIcon(icon)
                setChevron(true)
                setOnFocusChangeListener { _, focused ->
                    if (focused) dialog.alignListEdge(this)
                }
                setOnClickListener {
                    dialog.onBack = null
                    dialog.dismiss()
                    click()
                }
            }
            focusable[key] = row
            dialog.panel.put(row, 48, 6)
            return row
        }

        setting("language", "Original language",
            librarySetSummary(filters.includeLanguages, filters.excludeLanguages),
            R.drawable.sparkles) {
            val current = load().first
            libraryValuePicker("Original language", libraryLanguageOptions,
                current.includeLanguages, current.excludeLanguages,
                onApply = { include, exclude ->
                    save(load().first.copy(includeLanguages = include, excludeLanguages = exclude))
                    onChanged()
                },
                onBack = { reopen("language") })
        }
        setting("country", "Country of origin",
            librarySetSummary(filters.includeCountries, filters.excludeCountries),
            R.drawable.expand) {
            val current = load().first
            libraryValuePicker("Country of origin", libraryCountryOptions,
                current.includeCountries, current.excludeCountries,
                onApply = { include, exclude ->
                    save(load().first.copy(includeCountries = include, excludeCountries = exclude))
                    onChanged()
                },
                onBack = { reopen("country") })
        }
        setting("release", "Release date",
            libraryDateSummary(filters.releaseFrom, filters.releaseThrough),
            R.drawable.countdown) {
            val current = load().first
            libraryDateEditor("Release date", current.releaseFrom, current.releaseThrough,
                onApply = { from, through ->
                    val base = load().first
                    val next = base.copy(releaseFrom = from, releaseThrough = through)
                    if (next.releaseFromCheck()) {
                        save(next)
                        onChanged()
                    }
                },
                onBack = { reopen("release") })
        }
        setting("genre", "Genre",
            librarySetSummary(filters.includeGenres, filters.excludeGenres),
            R.drawable.star) {
            val current = load().first
            libraryValuePicker("Genre", libraryGenreOptions,
                current.includeGenres, current.excludeGenres,
                onApply = { include, exclude ->
                    save(load().first.copy(includeGenres = include, excludeGenres = exclude))
                    onChanged()
                },
                onBack = { reopen("genre") })
        }
        setting("certification", "Certification",
            libraryCertificationSummary(filters, country),
            R.drawable.certification) {
            val (current, currentCountry) = load()
            libraryValuePicker("Certification · $currentCountry",
                libraryCertificationOptions(currentCountry).map { it to it },
                current.includeCertifications, current.excludeCertifications,
                onApply = { include, exclude ->
                    save(load().first.copy(includeCertifications = include,
                        excludeCertifications = exclude))
                    onChanged()
                },
                onBack = { reopen("certification") },
                addCustom = true)
        }
        setting("certificationCountry", "Certification country",
            libraryCountryLabel(country, libraryCountryName(country)),
            R.drawable.info) {
            libraryCountryPicker("Certification country", country,
                onBack = { reopen("certificationCountry") },
                onPick = { picked ->
                    if (picked == country) reopen("certificationCountry")
                    else libraryConfirmCountry(picked, onConfirm = {
                        libraryChangeCountry(picked, onChanged)
                        reopen(null)
                    }, onBack = { reopen("certificationCountry") })
                })
        }

        val rating = ChoiceRow<Double?>(this, "Minimum TMDB rating",
            ratingOptions(filters.minRating), filters.minRating, continuous = true) { value ->
            value?.let { String.format(Locale.US, "%.1f+", it) } ?: "Any"
        }.apply {
            changed = { persist(filters.copy(minRating = choice)) }
        }
        dialog.panel.put(rating, 48, 6)

        val votes = ChoiceRow<Int?>(this, "Minimum vote count",
            voteOptions(filters.minVotes), filters.minVotes, continuous = true) { value ->
            value?.let { String.format(Locale.US, "%,d+", it) } ?: "Any"
        }.apply {
            changed = { persist(filters.copy(minVotes = choice)) }
        }
        dialog.panel.put(votes, 48, 6)

        val popularity = ChoiceRow<Double?>(this, "Minimum popularity",
            popularityOptions(filters.minPopularity), filters.minPopularity, continuous = true) { value ->
            value?.let { String.format(Locale.US, "%.0f+", it) } ?: "Any"
        }.apply {
            changed = { persist(filters.copy(minPopularity = choice)) }
        }
        dialog.panel.put(popularity, 48, 6)

        val clear = button("Clear all filters").apply {
            setOnClickListener {
                dialog.onBack = null
                dialog.dismiss()
                save(LibraryFilters())
                onChanged()
                reopen(null)
            }
        }
        dialog.panel.put(clear, 46, 8)
        dialog.boxScroll(menuBoxHeight(dialog.panel.childCount, menuRowCapacity(150)))
        dialog.open(focusable[focusRow] ?: focusable.values.firstOrNull(), 620)
    }

    private fun LibraryFilters.releaseFromCheck(): Boolean =
        releaseFrom == null || releaseThrough == null || !releaseFrom.isAfter(releaseThrough)

    private fun openLibraryMenu(onChanged: () -> Unit, focusId: String? = null) {
        val prefs = Wallpapers.prefs(this)
        val state = LibraryStore.load(prefs)
        val dialog = Menu("Library", inline = true)
        val focusRows = linkedMapOf<String, View>()
        var fallback: View? = null

        val global = SettingRow(this).apply {
            title = "Global filters"
            value = libraryFiltersSummary(state.globalFilters, state.certificationCountry)
            setIcon(R.drawable.sparkles)
            setChevron(true)
            setOnFocusChangeListener { _, focused ->
                if (focused) dialog.alignListEdge(this)
            }
            setOnClickListener {
                dialog.onBack = null
                dialog.dismiss()
                openFilterEditor("Global filters",
                    onBack = { openLibraryMenu(onChanged, focusId = "global") },
                    onChanged = onChanged,
                    load = {
                        val latest = LibraryStore.load(prefs)
                        latest.globalFilters to latest.certificationCountry
                    },
                    save = { filters -> LibraryStore.update(prefs) { it.copy(globalFilters = filters) } })
            }
        }
        focusRows["global"] = global
        dialog.panel.put(global, 48, 4)

        if (state.enabled.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
                addView(label("No lists enabled", 16))
                addView(label("Turn on a saved list or add one to generate wallpapers.", 12, muted)
                    .apply { maxLines = 2 })
            }
            dialog.panel.put(empty, 64, 2)
        }

        fun entryRow(entry: LibraryEntry): SettingRow {
            val row = SettingRow(this).apply {
                title = entry.title
                setSubtitle(libraryEntryValue(entry))
                setIcon(providerIcon(entry.provider))
                setChevron(true)
                contentDescription = "${entry.title}, ${entry.provider}, ${libraryEntryValue(entry)}. " +
                    "Right or OK opens details."
                setOnFocusChangeListener { _, focused ->
                    if (focused) dialog.alignListEdge(this)
                }
                setOnClickListener {
                    dialog.onBack = null
                    dialog.dismiss()
                    openEntryDetails(entry.id, onChanged)
                }
            }
            focusRows[entry.id] = row
            return row
        }

        val enabled = state.enabled
        if (enabled.isNotEmpty()) {
            dialog.panel.put(section("Enabled"), 24, 8)
            for (entry in enabled) dialog.panel.put(entryRow(entry), 48, 6)
        }
        val saved = state.entries.filterNot { it.enabled }
        if (saved.isNotEmpty()) {
            dialog.panel.put(section(if (state.enabled.isEmpty()) "Saved lists" else "Saved"), 24, 8)
            for (entry in saved) dialog.panel.put(entryRow(entry), 48, 6)
        }

        val add = navigation().apply {
            text = "Add a list"
            icons(R.drawable.expand, R.drawable.arrow_right)
            isFocusable = true
            setOnFocusChangeListener { _, focused ->
                if (focused) dialog.alignListEdge(this)
            }
            setOnClickListener {
                dialog.onBack = null
                dialog.dismiss()
                val first = state.enabled.firstOrNull() ?: state.entries.firstOrNull()
                chooseSource(first?.source ?: Source.TRENDING,
                    first?.media ?: MediaFilter.BOTH,
                    onBack = { openLibraryMenu(onChanged, focusId = "add") }) { source, media ->
                    val list = if (source.custom) selectedLists[source] else null
                    val latest = LibraryStore.load(prefs)
                    val id = "${source.name}|${list?.key.orEmpty()}"
                    if (source.custom && list == null) {
                        openLibraryMenu(onChanged)
                    } else if (latest.entries.none { it.id == id }) {
                        val cap = prefs.getInt("chosenBatch", prefs.getInt("batch", 40)).coerceIn(1, 100)
                        val entry = LibraryEntry(source, list, media, enabled = true, titleCap = cap)
                        LibraryStore.update(prefs) { it.copy(entries = it.entries + entry) }
                        onChanged()
                        openLibraryMenu(onChanged, focusId = entry.id)
                    } else {
                        onChanged()
                        openLibraryMenu(onChanged, focusId = id)
                    }
                }
            }
        }
        dialog.panel.put(add, 48, 8)
        focusRows["add"] = add
        val exclusions = SettingRow(this).apply {
            title = "Excluded titles"
            value = ExcludedTitles.titles(this@SettingsActivity).size.toString()
            setIcon(R.drawable.info)
            setChevron(true)
            setOnClickListener { openExcludedTitles { value = ExcludedTitles.titles(this@SettingsActivity).size.toString() } }
        }
        dialog.panel.put(exclusions, 48, 8)
        fallback = add
        if (state.enabled.isEmpty()) {
            val firstSaved = saved.firstOrNull()?.let { focusRows[it.id] }
            if (firstSaved != null) fallback = firstSaved
        } else fallback = enabled.firstOrNull()?.let { focusRows[it.id] } ?: fallback

        val initial = focusRows[focusId] ?: fallback
        dialog.boxScroll(menuBoxHeight(dialog.panel.childCount + 2, menuRowCapacity(130)))
        dialog.open(initial, 620)
    }

    private fun openExcludedTitles(onChanged: () -> Unit) {
        val dialog = Menu("Excluded titles", inline = true)
        val thumbnail = WallpaperPreview(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            Cinema.preview(this, subtle = true)
        }
        val artwork = FrameLayout(this).apply {
            addView(thumbnail, FrameLayout.LayoutParams(dp(216), dp(122), Gravity.START or Gravity.CENTER_VERTICAL))
        }
        val note = label("Select a title to restore it.", 12, muted)
        val placeholder = label("No saved artwork for this title", 13, muted)
        artwork.addView(placeholder, FrameLayout.LayoutParams(-1, -1))
        dialog.pinTop(artwork, 122, 4)
        dialog.pinTop(note, 30, 4)
        fun showArtwork(title: String) {
            thumbnail.tag = title
            thumbnail.setImageDrawable(null)
            thumbnail.visibility = View.INVISIBLE
            placeholder.visibility = View.VISIBLE
            val file = ExcludedTitles.thumbnail(this, title)
            Wallpapers.previews.execute {
                val bitmap = BitmapFactory.decodeFile(file.path)
                runOnUiThread {
                    if (isDestroyed || !dialog.isShowing || thumbnail.tag != title) {
                        bitmap?.recycle()
                    } else if (bitmap != null) {
                        thumbnail.setImageBitmap(bitmap)
                        thumbnail.visibility = View.VISIBLE
                        placeholder.visibility = View.GONE
                    }
                }
            }
        }
        val app = applicationContext
        val titles = ExcludedTitles.titles(this).sortedWith(String.CASE_INSENSITIVE_ORDER)
        if (titles.isEmpty()) {
            artwork.visibility = View.GONE
            note.visibility = View.GONE
            dialog.panel.put(label("No excluded titles", 15, muted), 48, 4)
        }
        var initial: View? = null
        for (title in titles) {
            val row = SettingRow(this).apply {
                this.title = title
                setChevron(true)
                setOnFocusChangeListener { _, focused -> if (focused) showArtwork(title) }
                setOnClickListener {
                    val confirm = Menu("Restore title?")
                    confirm.panel.put(label("“$title” can return the next time you generate wallpapers.", 14, muted)
                        .apply { maxLines = 3 }, 72, 6)
                    val cancel = button("Cancel").apply { setOnClickListener { confirm.dismiss() } }
                    val restore = button("Restore").apply { Cinema.primary(this) }
                    confirm.pin(cancel, 46, 6)
                    confirm.pin(restore, 46, 6)
                    restore.setOnClickListener {
                        restore.isEnabled = false
                        cancel.isEnabled = false
                        Wallpapers.worker.execute {
                            val result = runCatching { ExcludedTitles.restore(app, title) }
                            runOnUiThread {
                                if (isDestroyed) return@runOnUiThread
                                confirm.dismiss()
                                result.onSuccess {
                                    onChanged()
                                    if (dialog.isShowing) {
                                        dialog.dismiss()
                                        openExcludedTitles(onChanged)
                                    }
                                }.onFailure {
                                    android.util.Log.w("Lobbycard", "Restore excluded title failed: ${it.javaClass.simpleName}")
                                    Toast.makeText(this@SettingsActivity, (it as? SourceError)?.message
                                        ?: "Couldn’t restore this title. Try again.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                    confirm.open(cancel, 460)
                }
            }
            dialog.panel.put(row, 48, 4)
            if (initial == null) initial = row
        }
        dialog.open(initial, 520)
        if (thumbnail.tag == null) titles.firstOrNull()?.let(::showArtwork)
    }

    private fun openEntryDetails(entryId: String, onChanged: () -> Unit, focus: String? = null) {
        val prefs = Wallpapers.prefs(this)
        val state = LibraryStore.load(prefs)
        var current = state.entries.firstOrNull { it.id == entryId }
        if (current == null) {
            openLibraryMenu(onChanged)
            return
        }
        val dialog = Menu(current.title, inline = true)
        dialog.onBack = { openLibraryMenu(onChanged, focusId = entryId) }
        val rows = linkedMapOf<String, View>()
        fun persist(change: (LibraryEntry) -> LibraryEntry) {
            val next = runCatching { change(current!!) }.getOrElse {
                Toast.makeText(this, it.message ?: "Couldn’t update this list.", Toast.LENGTH_LONG).show()
                return
            }
            current = libraryUpdateEntry(entryId, onChanged) { next } ?: current
        }
        val note = label("Changes apply next time you generate.", 12, muted)
        dialog.panel.put(note, 24, 0)

        val enabledRow = ChoiceRow(this, "Enabled", listOf(false, true), current!!.enabled) {
            if (it) "On" else "Off"
        }.apply {
            changed = { persist { it.copy(enabled = choice) } }
        }
        rows["enabled"] = enabledRow
        dialog.panel.put(enabledRow, 48, 6)

        val capRow = ChoiceRow(this, "Number of titles", (1..100).toList(), current!!.titleCap,
            continuous = true) { "Up to $it ${if (it == 1) "title" else "titles"}" }.apply {
            changed = { persist { it.copy(titleCap = choice) } }
        }
        rows["cap"] = capRow
        dialog.panel.put(capRow, 48, 6)

        val mediaRow = ChoiceRow(this, "Media", MediaFilter.entries, current!!.media) {
            it.libraryLabelFor(current!!.provider)
        }.apply {
            changed = { persist { it.copy(media = choice) } }
        }
        rows["media"] = mediaRow
        dialog.panel.put(mediaRow, 48, 6)

        val filterModeRow = ChoiceRow(this, "Filters", ListFilterSource.entries,
            current!!.filterSource) {
            if (it == ListFilterSource.GLOBAL) {
                val n = state.globalFilters.ruleCount
                "Global filters · $n ${if (n == 1) "rule" else "rules"}"
            } else {
                val n = current!!.customFilters.ruleCount
                "Custom filters · $n ${if (n == 1) "rule" else "rules"}"
            }
        }.apply {
            changed = {
                persist { it.copy(filterSource = choice) }
                dialog.onBack = null
                dialog.dismiss()
                openEntryDetails(entryId, onChanged, focus = "filters")
            }
        }
        rows["filters"] = filterModeRow
        dialog.panel.put(filterModeRow, 48, 6)

        if (current!!.filterSource == ListFilterSource.CUSTOM) {
            val custom = SettingRow(this).apply {
                title = "Custom filters"
                value = libraryFiltersSummary(current!!.customFilters, state.certificationCountry)
                setIcon(R.drawable.sparkles)
                setChevron(true)
                setOnFocusChangeListener { _, focused ->
                    if (focused) dialog.alignListEdge(this)
                }
                setOnClickListener {
                    dialog.onBack = null
                    dialog.dismiss()
                    openFilterEditor("Filters · ${current!!.title}",
                        onBack = { openEntryDetails(entryId, onChanged, focus = "customFilters") },
                        onChanged = onChanged,
                        load = {
                            val s = LibraryStore.load(prefs)
                            (s.entries.firstOrNull { it.id == entryId }?.customFilters
                                ?: LibraryFilters()).to(s.certificationCountry)
                        },
                        save = { filters ->
                            libraryUpdateEntry(entryId, onChanged) { it.copy(customFilters = filters) }
                        })
                }
            }
            rows["customFilters"] = custom
            dialog.panel.put(custom, 48, 6)
        }

        val report = LibraryReportStore.read(prefs)[entryId]
        if (report != null) {
            val text = buildString {
                append("Last generation: ${report.selected} ")
                append(if (report.selected == 1) "title" else "titles")
                if (report.excluded > 0) append(" · ${report.excluded} excluded by filters")
                if (report.missingMetadata > 0)
                    append(" · ${report.missingMetadata} skipped for missing metadata")
            }
            val row = label(text, 12, muted).apply {
                maxLines = 2
                setPadding(dp(12), 0, dp(12), 0)
            }
            dialog.panel.put(row, 34, 2)
        }

        val remove = button("Remove from Library").apply {
            Cinema.exclude(this)
            setOnClickListener {
                dialog.onBack = null
                dialog.dismiss()
                libraryRemoveConfirm(entryId, current!!.title, onChanged)
            }
        }
        rows["remove"] = remove
        dialog.panel.put(remove, 46, 10)

        val initial = rows[focus] ?: enabledRow
        dialog.boxScroll(menuBoxHeight(dialog.panel.childCount + 1, menuRowCapacity(150)))
        dialog.open(initial, 560)
    }

    private fun libraryRemoveConfirm(entryId: String, title: String, onChanged: () -> Unit) {
        val prefs = Wallpapers.prefs(this)
        val dialog = Menu("Remove from Library")
        dialog.onBack = { openEntryDetails(entryId, onChanged, focus = "remove") }
        val body = label("Remove $title?\n\nSaved lists and generated wallpapers stay; only the Library entry is removed.",
            13, muted).apply {
            maxLines = 4
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        dialog.panel.put(body, 84, 2)
        val remove = button("Remove").apply {
            Cinema.exclude(this)
            setOnClickListener {
                dialog.onBack = null
                dialog.dismiss()
                LibraryStore.update(prefs) { state ->
                    state.copy(entries = state.entries.filterNot { it.id == entryId })
                }
                onChanged()
                openLibraryMenu(onChanged)
            }
        }
        val cancel = button("Cancel").apply { setOnClickListener { dialog.goBack() } }
        dialog.pin(cancel, 46, 8)
        dialog.pin(remove, 46, 6)
        dialog.open(cancel, 480)
    }

    private fun libraryLists(source: Source, connected: Boolean, select: (Source, MediaFilter) -> Unit, back: () -> Unit) {
        val prefs = Wallpapers.prefs(this)
        var saved = LibraryList.saved(prefs, source)
        val active = selectedLists[source]
        val discover = source == Source.TMDB_DISCOVER
        val library = source in listOf(Source.JELLYFIN_LIST, Source.EMBY_LIST, Source.PLEX_LIST)
        val dialog = Menu(if (discover) "TMDB Discover" else "${source.provider} lists", inline = true)
        dialog.onBack = back
        var initial: View? = null
        fun reopen() = libraryLists(source, connected, select, back)
        fun choose(item: LibraryList) {
            LibraryList.update(prefs, source, item)
            selectedLists[source] = item
            select(source, item.media)
        }
        fun listRow(item: LibraryList, parent: Menu): View {
            val selected = active?.key == item.key
            val media = saved.firstOrNull { it.key == item.key }?.media ?: item.media
            val options = if (discover) listOf(media) else MediaFilter.entries
            return ChoiceRow(this, (if (selected) "✓  " else "") + item.title,
                options, media, choiceSpaceDp = 86) { it.labelFor(source.provider) }.apply {
                textSize = 14f
                setOnFocusChangeListener { _, focused ->
                    if (focused) parent.alignListEdge(this)
                }
                setOnClickListener {
                    parent.dismiss()
                    choose(item.copy(media = choice))
                }
            }
        }
        fun action(name: String, click: () -> Unit) {
            val row = navigation().apply {
                text = name
                icons(providerIcon(source.provider), R.drawable.arrow_right)
                setOnClickListener { click() }
            }
            dialog.panel.put(row, 48, 6)
            if (initial == null) initial = row
        }
        fun browse(section: ListSection) {
            val page = Menu(section.label, inline = true)
            page.onBack = ::reopen
            val status = label("Loading ${source.provider} lists…", 12, muted).apply { maxLines = 2 }
            val close = button("Back").apply { setOnClickListener { page.goBack() } }
            page.boxScroll(menuBoxHeight(6, menuRowCapacity(196)))
            page.panel.put(status, 40, 8)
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
                        if (entries.isEmpty()) status.setText(R.string.lists_empty)
                        else page.panel.removeView(status)
                        var preferred: View? = null
                        for (item in entries) {
                            val row = listRow(item, page)
                            page.panel.put(row, 48, 6)
                            if (preferred == null || active?.key == item.key) preferred = row
                        }
                        preferred?.requestFocus()
                    }.onFailure {
                        android.util.Log.w("Lobbycard", "${source.provider} lists failed: ${it.javaClass.simpleName}")
                        status.text = (it as? SourceError)?.message ?: "Couldn’t load lists. Check your account and Wi-Fi."
                    }
                }
            }
        }
        if (discover) {
            action("Create a list") {
                dialog.dismiss()
                discoverForm(null, ::choose, ::reopen)
            }
        } else {
            if (!library) action("Add public list") {
                dialog.dismiss()
                listLinkForm(source, ::choose, ::reopen)
            }
            for (section in source.sections(connected)) {
                action(section.label) { browse(section) }
            }
        }
        val fixedRows = dialog.panel.childCount
        fun showSaved() {
            dialog.panel.removeViews(fixedRows, dialog.panel.childCount - fixedRows)
            if (saved.isEmpty()) return
            dialog.panel.put(section("Saved on this TV"), 26, 8)
            for (item in saved) {
                val row = listRow(item, dialog)
                dialog.panel.put(row, 48, 6)
                if (item.key == active?.key) initial = row
            }
            if (discover) action("Edit a list") {
                dialog.dismiss()
                savedListPicker("Edit a list", saved, ::reopen) { old ->
                    discoverForm(old, { item ->
                        LibraryList.update(prefs, source, item, old.key)
                        selectedLists[source] = item
                        select(source, item.media)
                    }, ::reopen)
                }
            }
            action("Remove a list") {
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
                    val target = dialog.panel.getChildAt(first)?.takeIf { it.isFocusable } ?: dialog.focusInitial()
                    target?.requestFocus()
                    Toast.makeText(this, R.string.phone_lists_updated, Toast.LENGTH_SHORT).show()
                }
            }
        }
        val address = ListWebServer.openPhone(session)
        dialog.onPageClosed = { ListWebServer.closePhone(session) }
        dialog.setOnDismissListener { ListWebServer.closePhone(session) }
        dialog.pinTop(phoneCard(dialog, address, if (discover) "TMDB Discover" else "${source.provider} lists"), 150, 6)
        dialog.top.setPadding(0, 0, 0, dp(8))
        dialog.boxScroll(menuBoxHeight(4, menuRowCapacity(310)))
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
        dialog.pin(button("Add list").apply {
            setOnClickListener {
                val url = link.text.toString().trim()
                val name = title.text.toString()
                val choice = media.choice
                isEnabled = false
                setText(R.string.checking_list)
                Wallpapers.worker.execute {
                    val result = runCatching { source.resolveLink(applicationContext, url, name, choice) }
                    runOnUiThread {
                        if (isDestroyed || !dialog.isShowing) return@runOnUiThread
                        isEnabled = true
                        text = "Add list"
                        result.onSuccess { item ->
                            dialog.dismiss()
                            choose(item)
                        }.onFailure { error ->
                            link.error = (error as? SourceError)?.message ?: getString(R.string.list_address_hint, example)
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
        fun EditText.value() = text.toString().trim()
        dialog.pin(button(if (previous == null) "Add list" else "Update list").apply {
            setOnClickListener {
                val filters = Discover(kind.choice, (if (kind.choice) movieGenre else tvGenre).choice,
                    sort.choice, language.value(), country.value(), from.value(), until.value(), rating.value(),
                    votes.value(), if (kind.choice) cert.value() else "", if (kind.choice) region.value() else "")
                val item = try { filters.asList(title.value()) } catch (error: SourceError) {
                    Toast.makeText(this@SettingsActivity, error.message ?: "Check your filters.", Toast.LENGTH_LONG).show()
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
            15, if (address != null) white else muted).apply {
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
                               focusProvider: String? = null,
                               done: (String) -> Unit) {
        val dialog = Menu("Accounts", inline = true)
        val ready = Source.TRENDING.provider in saved
        val preferred = focusProvider ?: if (ready) current.provider else Source.TRENDING.provider
        var initial: View? = null
        accountRows.forEachIndexed { group, providers ->
            if (group > 0) {
                dialog.panel.put(View(this).apply { setBackgroundColor(Cinema.edge) }, 1, 6)
            }
            for (provider in providers) {
                val stored = provider in saved
                val available = ready || provider == "TMDB"
                val row = SettingRow(this).apply {
                    title = provider
                    value = if (available) accountState(provider, stored) else "Needs TMDB"
                    setIcon(accountIcon(provider), colorful = true)
                    setConnected(stored)
                    setChevron(available)
                    setOnClickListener {
                        if (!available) return@setOnClickListener
                        manageAccountFor(provider, stored, { message ->
                            done(message)
                            Toast.makeText(this@SettingsActivity, message, Toast.LENGTH_SHORT).show()
                            loadSaved { updated ->
                                if (!dialog.isShowing || isFinishing) return@loadSaved
                                dialog.dismiss()
                                manageAccounts(current, updated, provider, done)
                            }
                        }, onBack = { requestFocus() })
                    }
                }
                dialog.panel.put(row, 39, 1)
                if (preferred == provider) initial = row
            }
        }
        dialog.open(initial, 600)
    }

    private fun trackingAccount(provider: String, saved: Boolean, done: (String) -> Unit,
                                onBack: (() -> Unit)? = null, savedClientId: String = "") {
        val source = sourceFor(provider)
        val traktClientId = BuildConfig.TRAKT_CLIENT_ID.ifBlank { savedClientId }
        val canPair = BuildConfig.AUTH_ORIGIN.isNotEmpty() ||
            (provider == "Trakt" && traktClientId.isNotEmpty()) ||
            (provider == "Simkl" && BuildConfig.SIMKL_CLIENT_ID.isNotEmpty())
        if (!saved && canPair) {
            pair(provider, done, onBack, traktClientId.takeIf { provider == "Trakt" && it.isNotBlank() })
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
            val reopen: () -> Unit = { trackingAccount(provider, saved, done, onBack, savedClientId) }
            menu.onBack = null
            menu.dismiss()
            if (!canPair) providerAccess(provider, saved, done, reopen)
            else pair(provider, done, reopen, traktClientId.takeIf { provider == "Trakt" && it.isNotBlank() })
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

    private inner class PairingPanel(private val menu: Menu, address: String = "") {
        private val tile = 146
        private val side = dp(tile)
        val qr = qrImage(side)
        val url = label(address, 16)
        val code = label("", 26, white)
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

    private fun wetrakrAccount(saved: Boolean, done: (String) -> Unit,
                              onBack: (() -> Unit)? = null, savedClientId: String = "") {
        if (!saved) {
            wetrakrConnect(done, onBack, savedClientId)
            return
        }
        val menu = Menu("WeTrakr")
        menu.onBack = onBack
        val connect = button("Reconnect with device code")
        val message = label(
            "Manage the WeTrakr account connected to this TV.",
            14, muted).apply { maxLines = 4 }
        menu.panel.put(message, 74)
        menu.pin(connect, 46, 10)
        connect.setOnClickListener {
            menu.onBack = null
            menu.dismiss()
            wetrakrConnect(done, { wetrakrAccount(true, done, onBack, savedClientId) }, savedClientId)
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
                    Vault.save(c, Vault.load(c).replace("WeTrakr", null)!!)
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

    private fun wetrakrConnect(done: (String) -> Unit, onBack: (() -> Unit)? = null,
                               savedClientId: String = "") {
        val api = WeTrakrApi()
        val menu = Menu("Connect to WeTrakr")
        val embedded = BuildConfig.WETRAKR_CLIENT_ID.ifBlank { savedClientId }
        menu.onBack = onBack
        menu.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val panel = menu.panel
        val client = EditText(this).apply {
            typeface = inter
            textSize = 14f
            setTextColor(white)
            setHintTextColor(muted)
            hint = "WeTrakr public client ID"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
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
                    Vault.save(c, Vault.load(c).replace("WeTrakr", account)!!)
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
            client.text.clear()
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
        val api = Activation(embeddedTraktClient =
            clientId?.takeIf { provider == "Trakt" } ?: BuildConfig.TRAKT_CLIENT_ID)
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
                    Vault.save(c, requireNotNull(Vault.load(c).replace("Plex", null)))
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
                    Vault.save(c, requireNotNull(Vault.load(c).replace("Plex", account)))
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
            .followRedirects(false).followSslRedirects(false)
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
        val code = label("", 32, white).apply {
            isSingleLine = true
            maxLines = 1
            letterSpacing = 0.08f
            setTextIsSelectable(false)
        }
        val message = label("Requesting a code…", 14, muted)
        menu.panel.put(label("In Jellyfin on a signed-in device, open Settings → Quick Connect.",
            14, muted).apply { maxLines = 2 }, 46)
        menu.panel.put(label("Enter this code:", 14, muted), 26)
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
                    Vault.save(c, requireNotNull(Vault.load(c).replace(Source.JELLYFIN, account)))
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
        val dialog = Menu("About", inline = true)
        dialog.hideTitle()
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
                    outline.setRoundRect(0, 0, view.width, view.height, dp(13).toFloat())
                }
            }
            clipToOutline = true
        }
        val badge = label("Checking for updates…", 12, white).apply {
            gravity = Gravity.CENTER
            setPadding(dp(9), 0, dp(9), 0)
            background = roundedBox(Color.rgb(42, 42, 48), 14)
        }
        val version = label("Version ${BuildConfig.VERSION_NAME}", 12, muted)
        val whatsNew = button("What’s new").apply {
            textSize = 12f
            icons(R.drawable.sparkles)
            compoundDrawablePadding = dp(5)
        }
        fun updateWhatsNewDot() {
            val unseen = NewChanges.unseenWhatsNew(
                Wallpapers.prefs(this@SettingsActivity).getString(NewChanges.PREFS_WHATS_NEW_SEEN, ""))
            whatsNew.setPadding(dp(8), 0, dp(9), 0)
            whatsNew.contentDescription = if (unseen) "What’s new, new changes" else "What’s new"
        }
        updateWhatsNewDot()
        val whatsNewFrame = FrameLayout(this).apply {
            addView(whatsNew, FrameLayout.LayoutParams(-2, dp(26)))
        }
        val pills = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(badge, LinearLayout.LayoutParams(-2, dp(26)))
            addView(whatsNewFrame, LinearLayout.LayoutParams(-2, dp(26)).apply { leftMargin = dp(6) })
        }
        val heroText = CinemaColumn(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label("Lobbycard", 22, white), LinearLayout.LayoutParams(-1, dp(26)))
            addView(version, LinearLayout.LayoutParams(-1, dp(16)))
            addView(pills, LinearLayout.LayoutParams(-1, dp(26)).apply { topMargin = dp(3) })
        }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(8), dp(9), dp(8))
            background = roundedBox(boxFill, 14, boxStroke)
            addView(icon, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(heroText, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        }
        panel.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        panel.put(label(
            "Cinematic movie and TV wallpapers for Android TV. Render on your TV or connect to your own Lobbycard server.",
            12, muted).apply { maxLines = 2 }, 30, 4)

        val githubText = CinemaColumn(this).apply {
            addView(label("Lobbycard on GitHub", 15, white).apply {
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.star, 0, 0, 0)
                compoundDrawablePadding = dp(7)
                compoundDrawableTintList = android.content.res.ColorStateList.valueOf(white)
            })
            addView(label("Scan with your phone to view the project.", 11, muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }
        val qrSide = dp(60)
        val qr = qrImage(qrSide).apply {
            contentDescription = "GitHub QR code"
            setImageBitmap(qrBitmap(PROJECT_URL, qrSide))
        }
        val github = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox(boxFill, 14, boxStroke)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            addView(githubText, LinearLayout.LayoutParams(0, -2, 1f))
            addView(qr, LinearLayout.LayoutParams(qrSide, qrSide).apply { leftMargin = dp(10) })
        }
        panel.addView(github, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        val updates = linkRow("Check for updates") { }
        panel.put(updates, 38, 4)
        val download = button("").apply { visibility = View.GONE }
        panel.put(download, 38, 2)
        val credits = navigation().apply {
            text = "Credits & licenses"
            icons(R.drawable.info, R.drawable.arrow_right)
            setOnClickListener { aboutCreditsMenu() }
        }
        panel.put(credits, 38, 2)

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
            badge.setTextColor(white)
            badge.background = roundedBox(
                if (available) Color.rgb(50, 50, 55) else Color.rgb(42, 42, 48), 14,
                if (available) 0x66ffffff else null)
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
            badge.text = "Checking for updates…"
            badge.setTextColor(white)
            badge.background = roundedBox(Color.rgb(42, 42, 48), 14)
            UpdateChecker.refresh(applicationContext) { result ->
                checking = false
                if (isDestroyed || !dialog.isShowing) return@refresh
                render(result)
                if (download.visibility == View.VISIBLE && announce) download.requestFocus()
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
            }
        }
        dialog.open(updates, 620)
        check(false)
    }

    /** Keep these notes with the installed build so they also work offline. */
    private fun whatsNewMenu(onSeen: () -> Unit = {}) {
        val notesVersion = NewChanges.notesVersion()
        val dialog = Menu("What’s new", notesVersion, inline = true)
        fun feature(icon: Int, title: String, description: String) {
            val iconBox = FrameLayout(this).apply {
                background = roundedBox(Color.rgb(44, 44, 49), 10)
            }
            iconBox.addView(ImageView(this).apply {
                setImageResource(icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageTintList(android.content.res.ColorStateList.valueOf(accent))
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
                    "Selected rows and buttons highlight in a neutral light tone without growing past their cards.")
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
                    "Add public lists from TMDB and tracking services, or browse account lists and Jellyfin collections under Library.")
                feature(R.drawable.mode, "Build a TMDB Discover search",
                    "Save filters for movies or TV series. Choose genre, language, country, dates, rating and more.")
                feature(R.drawable.sparkles, "Manage lists from your phone",
                    "Scan the QR code in a list menu to save lists on the TV.")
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
            "1.7.2" -> {
                feature(R.drawable.wallpaper, "On-demand preview fix",
                    "The preview reloads the selected wallpaper if it left the cache. If the server is offline, the preview shows an unavailable message.")
            }
            else -> {
                feature(R.drawable.sparkles, "One Library, mixed lists",
                    "Open Library to add built-in feeds and saved lists, turn each on or off, and mix them in one shuffled rotation with a title cap per list.")
                feature(R.drawable.wallpaper, "Filters for every list",
                    "Set global filters for language, country, release date, rating, votes, genre, certification and popularity, or use custom filters on one list.")
                feature(R.drawable.mode, "See what was skipped",
                    "List details show selected, excluded and missing-metadata counts after generation. Empty include means any value; exclude wins. No server update is needed.")
            }
        }
        onSeen()
        dialog.open(null, 588)
    }

    private fun aboutCreditsMenu() {
        val dialog = Menu("Credits & licenses", inline = true)
        val panel = dialog.panel
        fun group(title: String, vararg lines: String) {
            val card = CinemaColumn(this).apply {
                background = roundedBox(Color.rgb(30, 29, 37), 14, Color.rgb(60, 57, 68))
                setPadding(dp(12), dp(6), dp(12), dp(6))
                addView(label(title, 15, accent))
                for (line in lines) {
                    addView(label(line, 13, muted),
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
                }
            }
            panel.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        group("Code credits & license",
            "Lobbycard is licensed under Apache License 2.0.",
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
        dialog.open(null, 560)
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
        val tmdb = provider == "TMDB"
        val mediaServer = provider == "Jellyfin" || provider == "Emby"
        val mdb = provider == "MDBList"
        val simkl = provider == "Simkl"
        val client = field(when {
            tmdb -> "TMDB API key or read token"
            mediaServer -> "$provider server URL"
            mdb -> "MDBList API key"
            simkl -> "Simkl Client ID (AUTH V2)"
            else -> "$provider client ID"
        }, secret = tmdb || mdb, uri = mediaServer)
        if (simkl) client.setText(Wallpapers.prefs(this).getString("publicSimklClient", "").orEmpty())
        val username = if (mediaServer) field("$provider username", secret = false) else null
        val access = when {
            mediaServer -> field("$provider password")
            tmdb || mdb || simkl -> null
            provider == "Trakt" -> field("Public Trakt username", secret = false)
            else -> field("Access token")
        }
        val message = label(when {
            provider == "Jellyfin" -> "Use HTTPS or a trusted home network. Approve Quick Connect on a signed-in Jellyfin device."
            provider == "Emby" -> "Sign in with a local Emby server account. Lobbycard only saves the session."
            tmdb -> "This product uses the TMDB API but is not endorsed or certified by TMDB."
            mdb -> "Used for movie and TV ratings in Standalone mode on this TV."
            provider == "Trakt" -> "History, Watchlist and Favorites share this account."
            simkl -> "Enter your public AUTH V2 Client ID, then approve the TV code on Simkl."
            else -> ""
        }, 12, muted)
        if (provider == "Jellyfin") {
            val quick = button("Quick Connect")
            panel.put(quick, 46, 10)
            quick.setOnClickListener {
                val url = client.text.toString().trim()
                if (url.isBlank()) {
                    message.text = "Enter the $provider server URL first."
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
            mediaServer -> "Sign in"
            simkl -> "Connect with code"
            saved -> "Replace access"
            else -> "Use this account"
        })
        val remove = button(if (tmdb) "Remove all saved access" else "Remove $provider access")
        dialog.pin(message, 44, 6)
        dialog.pin(save, 46, 8)
        if (saved) dialog.pin(remove, 46, 8)
        fun update(account: Account?, user: String = "") {
            if (mediaServer && account != null) message.text = "Signing in…"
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
                            mediaServer && account != null -> requireNotNull(old.replace(provider,
                                Catalog(old).jellyfin.login(account.client, user, account.access, emby = provider == "Emby")))
                            tmdb -> old.replace(Source.TRENDING, Account(requireNotNull(account).client, old.ratings))!!
                            mdb -> old.withRatings(account?.client)
                            else -> requireNotNull(old.replace(provider, account))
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
                            mdb -> "MDBList key saved."
                            mediaServer -> "$provider connected."
                            else -> "Access updated."
                        }
                        done(text)
                    }.onFailure {
                        save.isEnabled = true
                        remove.isEnabled = true
                        message.text = when {
                            mediaServer -> "Couldn’t sign in. Check the URL, account and connection."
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
                mediaServer -> {
                    val user = username!!.text.toString().trim()
                    if (user.isBlank()) username.requestFocus()
                    else update(Account(key, access?.text?.toString().orEmpty()), user)
                }
                tmdb || mdb -> update(Account(key, ""))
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
    private var onShellBack: (() -> Unit)? = null
    private var onLibraryLeft: (() -> Boolean)? = null
    private var syncListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var updateCheck: (() -> Unit)? = null

    private fun ratingControls(panel: CinemaColumn, movie: Boolean,
                               current: () -> Look, backups: Boolean = false, update: (Look) -> Unit): View {
        val split = ChoiceRow(this, "Rotten Tomatoes", listOf(false, true), current().splitRt(movie)) {
            if (it) "Split" else "Combined"
        }
        if (!backups) panel.put(split, 48, 2)
        panel.put(label(getString(R.string.rating_order_controls), 12, muted).apply {
            setPadding(dp(12), 0, dp(12), 0)
        }, 28)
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
            if (index >= 0) slots[index - first].requestFocus()
        }
        split.changed = {
            update(current().setSplitRt(movie, split.choice))
            display()
        }
        slots.forEachIndexed { slot, row ->
            row.setOnFocusChangeListener { _, focused ->
                row.alpha = if (focused || keys[first + slot] in activeKeys()) 1f else 0.52f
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
        val empty = label(getString(R.string.region_no_results), 13, muted).apply { visibility = View.GONE }
        menu.panel.put(empty, 42, 6)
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
            empty.visibility = if (codes.isEmpty()) View.VISIBLE else View.GONE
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

    private fun lookMenu(theme: Theme, card: CachedCard?, resolution: Resolution,
                         showPreview: (View?, Boolean) -> Unit,
                         onResolutionChanged: (Resolution) -> Unit, onChanged: (Theme) -> Unit) {
        val dialog = Menu("Customize look", inline = true)
        var look = Look.load(this)
        var selectedTheme = theme
        val sections = LookPage.entries
        var selectedSection = sections.first()
        val pages = FrameLayout(this)
        val sectionList = CinemaColumn(this).apply { gravity = Gravity.TOP }
        val sectionRowHeight = 48
        val sectionScroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = View.MeasureSpec.getSize(heightMeasureSpec)
                val row = dp(sectionRowHeight)
                val height = if (available >= row) available / row * row else available
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST))
            }
        }.apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            isSmoothScrollingEnabled = false
            addView(sectionList)
        }
        val editor = FrameLayout(this).apply {
            addView(sectionScroll, FrameLayout.LayoutParams(-1, -1))
            addView(pages, FrameLayout.LayoutParams(-1, -1))
            pages.visibility = View.GONE
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Live wallpaper preview"
            Cinema.preview(this, subtle = true)
        }
        val previewFrame = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = View.MeasureSpec.getSize(widthMeasureSpec)
                val maxHeight = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED)
                    Int.MAX_VALUE else View.MeasureSpec.getSize(heightMeasureSpec)
                var frameWidth = width
                var frameHeight = frameWidth * 9 / 16
                if (frameHeight > maxHeight) {
                    frameHeight = maxHeight
                    frameWidth = frameHeight * 16 / 9
                }
                image.measure(View.MeasureSpec.makeMeasureSpec(frameWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(frameHeight, View.MeasureSpec.EXACTLY))
                setMeasuredDimension(width, frameHeight)
            }
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                val left = (width - image.measuredWidth) / 2
                image.layout(left, 0, left + image.measuredWidth, image.measuredHeight)
            }
        }.apply {
            addView(image, FrameLayout.LayoutParams(-1, -1))
        }
        val caption = previewCaption("Preparing preview…")
        val inspect = button("Enlarge preview").apply {
            Cinema.primary(this)
        }
        val returnToEditing = button("Return to editing").apply {
            Cinema.primary(this)
            visibility = View.GONE
        }
        val previewColumn = CinemaColumn(this).apply {
            gravity = Gravity.TOP
            addView(previewFrame, LinearLayout.LayoutParams(-1, -2))
            addView(caption, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            put(returnToEditing, 48, 4)
        }
        val preview = LookPreview(this, image, caption)
        val controlsColumn = CinemaColumn(this).apply {
            gravity = Gravity.TOP
            put(inspect, 48, 4)
            put(Space(this@SettingsActivity), 8)
            addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        dialog.top.addView(controlsColumn, LinearLayout.LayoutParams(-1, -1))
        dialog.top.visibility = View.VISIBLE
        var fallbackMovie = true
        var closeUp = true
        fun refreshPreview() {
            val movie = when (selectedSection) {
                LookPage.BACKDROP, LookPage.ADJUSTMENTS -> null
                LookPage.BOXES -> return preview.update(look, selectedTheme, look.movieRatings.isNotEmpty(),
                    if (closeUp) LookPreview.Example.BOXES else null)
                LookPage.SIZES -> look.movieRatings.isNotEmpty()
                LookPage.MOVIES -> true
                LookPage.TV -> false
                LookPage.FALLBACK -> return preview.update(look, selectedTheme, fallbackMovie, LookPreview.Example.FALLBACK)
                LookPage.RELEASE -> return preview.update(look, selectedTheme, null, LookPreview.Example.RELEASE)
                LookPage.STREAMING -> return preview.update(look, selectedTheme, null, LookPreview.Example.STREAMING)
            }
            preview.update(look, selectedTheme, movie)
        }
        fun saveChange(updated: Look, theme: Theme = selectedTheme) {
            if (updated != look || theme != selectedTheme) {
                look = updated
                selectedTheme = theme
                Look.save(this, look, selectedTheme)
                onChanged(selectedTheme)
            }
            refreshPreview()
        }
        var updateGrain: () -> Unit = {}
        var updateSectionVisibility: () -> Unit = {}
        var closeLookDetail: (() -> Unit)? = null
        var updateHeading: () -> Unit = {}
        fun page(section: LookPage): View {
            val controls = CinemaColumn(this).apply { gravity = Gravity.TOP }
            fun slider(title: String, range: IntRange, value: Int, unit: String,
                       change: (Int) -> Look): ChoiceRow<Int> {
                val row = ChoiceRow(this, title, range.toList(), value, continuous = true) { "$it$unit" }
                row.changed = { saveChange(change(row.choice)) }
                controls.put(row, 48, 2)
                return row
            }
            if (section == LookPage.BACKDROP) {
                fun toggle(title: String, value: Boolean): ChoiceRow<Boolean> {
                    val row = ChoiceRow(this, title, listOf(false, true), value) { if (it) "On" else "Off" }
                    controls.put(row, 48, 2)
                    return row
                }
                val artwork = toggle("Artwork only", look.artworkOnly)
                val info = toggle("Show information", look.showInformation)
                val gradient = toggle("Gradient", look.gradientEnabled)
                val themeRow = ChoiceRow(this, "Theme", Theme.entries, selectedTheme) {
                    if (it == Theme.COLOR) "Color" else "Dark"
                }
                controls.put(themeRow, 48, 2)
                val note = label("", 13, muted)
                controls.put(note, 48, 2)
                fun updateBackdrop() {
                    info.visibility = if (look.artworkOnly) View.GONE else View.VISIBLE
                    gradient.visibility = info.visibility
                    themeRow.visibility = if (look.drawsGradient) View.VISIBLE else View.GONE
                    note.text = when {
                        look.artworkOnly -> "Switch off to edit your other settings."
                        look.drawsGradient -> "See Adjustments for size and shading."
                        else -> "Turn on Gradient to adjust size and theme."
                    }
                    updateSectionVisibility()
                }
                fun change(updated: Look) {
                    saveChange(updated)
                    updateBackdrop()
                }
                artwork.changed = { change(look.copy(artworkOnly = artwork.choice)) }
                info.changed = { change(look.copy(showInformation = info.choice)) }
                gradient.changed = { change(look.copy(gradientEnabled = gradient.choice)) }
                themeRow.changed = {
                    saveChange(look, themeRow.choice)
                    updateGrain()
                }
                updateBackdrop()
            } else if (section == LookPage.ADJUSTMENTS) {
                slider("Artwork size", 66..100, Math.round(look.backdropScale * 100), "%") {
                    look.copy(backdropScale = it / 100f)
                }
                slider("Gradient strength", Look.MIN_GRADIENT..Look.MAX_GRADIENT, look.gradient, "%") {
                    look.copy(gradient = it)
                }
                val grain = slider("Grain", Look.MIN_GRAIN..Look.MAX_GRAIN, look.grain, "") { look.copy(grain = it) }
                updateGrain = {
                    grain.visibility = if (selectedTheme == Theme.COLOR) View.VISIBLE else View.GONE
                }
                updateGrain()
            } else if (section == LookPage.BOXES) {
                val finish = ChoiceRow(this, "Finish", BoxFinish.entries, look.boxStyle.finish) { it.title }
                controls.put(finish, 48, 2)
                finish.changed = {
                    saveChange(look.copy(boxStyle = look.boxStyle.copy(finish = finish.choice)))
                }
                slider("Corner radius", 0..100, look.boxStyle.radius, "%") {
                    look.copy(boxStyle = look.boxStyle.copy(radius = it))
                }
                slider("Strength", 0..100, look.boxStyle.strength, "%") {
                    look.copy(boxStyle = look.boxStyle.copy(strength = it))
                }
                val tint = ChoiceRow(this, "Tint", listOf(false, true), look.boxStyle.dark) {
                    if (it) "Dark" else "Bright"
                }
                controls.put(tint, 48, 2)
                tint.changed = { saveChange(look.copy(boxStyle = look.boxStyle.copy(dark = tint.choice))) }
                val zoom = ChoiceRow(this, "Preview", listOf(true, false), closeUp) {
                    if (it) "Close-up" else "Wallpaper"
                }
                controls.put(zoom, 48, 2)
                zoom.changed = {
                    closeUp = zoom.choice
                    refreshPreview()
                }
            } else if (section == LookPage.SIZES) {
                slider("Box size", Look.RATING_SIZES, look.ratingSize, "%") { look.copy(ratingSize = it) }
                val names = ChoiceRow(this, "Provider names", listOf(true, false), look.ratingLabels) {
                    if (it) "On" else "Off"
                }
                controls.put(names, 48, 2)
                val size = slider("Name size", Look.RATING_SIZES, look.ratingLabelSize, "%") {
                    look.copy(ratingLabelSize = it)
                }
                fun showSize() {
                    size.visibility = if (names.choice) View.VISIBLE else View.INVISIBLE
                }
                names.changed = {
                    saveChange(look.copy(ratingLabels = names.choice))
                    showSize()
                }
                showSize()
            } else if (section == LookPage.FALLBACK) {
                val toggle = ChoiceRow(this, "Use backups", listOf(false, true), look.ratingFallback) {
                    if (it) "On" else "Off"
                }
                controls.put(toggle, 48, 2)
                toggle.changed = { saveChange(look.copy(ratingFallback = toggle.choice)) }
                fun minimum(movie: Boolean) {
                    val row = ChoiceRow(this, if (movie) "Movie minimum" else "TV minimum", (0..10).toList(),
                        if (movie) look.movieMinimum else look.tvMinimum, continuous = true) {
                        if (it == 0) "Off" else it.toString()
                    }
                    controls.put(row, 48, 2)
                    row.setOnFocusChangeListener { _, focused ->
                        if (focused) {
                            fallbackMovie = movie
                            refreshPreview()
                        }
                    }
                    row.changed = {
                        saveChange(if (movie) look.copy(movieMinimum = row.choice) else look.copy(tvMinimum = row.choice))
                    }
                }
                minimum(true)
                minimum(false)
                val order = navigation().apply {
                    text = getString(R.string.backup_providers)
                    icons(R.drawable.star, R.drawable.arrow_right)
                    setOnClickListener {
                        val section = pages.getChildAt(sections.indexOf(selectedSection))
                        val detail = CinemaColumn(this@SettingsActivity)
                        val initial = ratingControls(detail, false, { look }, backups = true) { saveChange(it) }
                        val list = ScrollView(this@SettingsActivity).apply { addView(detail) }
                        closeLookDetail = {
                            pages.removeView(list)
                            section.visibility = View.VISIBLE
                            closeLookDetail = null
                            updateHeading()
                            requestFocus()
                        }
                        pages.addView(list, FrameLayout.LayoutParams(-1, -1))
                        initial.requestFocus()
                        section.visibility = View.GONE
                        updateHeading()
                    }
                }
                controls.put(order, 48, 2)
                controls.put(label("Only available scores can fill gaps.", 13, muted), 48, 2)
            } else if (section == LookPage.RELEASE || section == LookPage.STREAMING) {
                fun <T> option(title: String, values: List<T>, current: T,
                               format: (T) -> String, change: Availability.(T) -> Availability) {
                    val row = ChoiceRow(this, title, values, current, continuous = values.size > 6, format = format)
                    controls.put(row, 48, 2)
                    row.changed = { saveChange(look.copy(availability = look.availability.change(row.choice))) }
                }
                fun toggle(title: String, value: Boolean, change: Availability.(Boolean) -> Availability) {
                    option(title, listOf(true, false), value, { if (it) "On" else "Off" }, change)
                }
                val a = look.availability
                if (section == LookPage.RELEASE) {
                    option("Show", AvailabilityMode.entries, a.mode, { it.title }) { copy(mode = it) }
                    val region = navigation().apply {
                        setSingleLine()
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        icons(0, R.drawable.arrow_right)
                    }
                    region.text = getString(R.string.region_value, a.regionLabel)
                    region.setOnClickListener {
                        regionMenu(look.availability.region) { code ->
                            saveChange(look.copy(availability = look.availability.copy(region = code)))
                            region.text = getString(R.string.region_value, look.availability.regionLabel)
                        }
                    }
                    controls.put(region, 48, 2)
                    toggle("Release date", a.dates) { copy(dates = it) }
                    toggle("Countdown", a.countdown) { copy(countdown = it) }
                    toggle("In theaters", a.cinemas) { copy(cinemas = it) }
                } else {
                    toggle("Streaming", a.streaming) { copy(streaming = it) }
                    toggle("Rent & buy", a.purchases) { copy(purchases = it) }
                    option("Max services", (1..5).toList(), a.limit, { it.toString() }) { copy(limit = it) }
                    option("Position", listOf(false, true), a.servicesFirst,
                        { if (it) "Before ratings" else "After ratings" }) { copy(servicesFirst = it) }
                    toggle("Divider", a.divider) { copy(divider = it) }
                }
            } else {
                ratingControls(controls, section == LookPage.MOVIES, { look }) { saveChange(it) }
            }
            return ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(controls, FrameLayout.LayoutParams(-1, -2))
            }
        }
        // Lay out every page up front so rapid D-pad presses always find the next row.
        val panels = sections.map { page(it).also { panel ->
            pages.addView(panel, FrameLayout.LayoutParams(-1, -1))
        } }.toMutableList()
        fun showControls() {
            val selected = sections.indexOf(selectedSection)
            panels.forEachIndexed { index, panel ->
                panel.visibility = if (index == selected) View.VISIBLE else View.GONE
            }
            refreshPreview()
        }
        val sectionRows = linkedMapOf<LookPage, Button>()
        fun showSections() {
            sectionScroll.visibility = View.VISIBLE
            pages.visibility = View.GONE
            sectionRows.getValue(selectedSection).requestFocus()
            updateHeading()
        }
        for (section in sections) {
            val row = navigation().apply {
                text = section.title
                maxLines = 2
                icons(0, R.drawable.arrow_right)
                setOnFocusChangeListener { _, focused ->
                    if (focused) {
                        selectedSection = section
                        showControls()
                    }
                }
                setOnClickListener {
                    selectedSection = section
                    showControls()
                    sectionScroll.visibility = View.GONE
                    pages.visibility = View.VISIBLE
                    updateHeading()
                    panels[sections.indexOf(section)].getFocusables(View.FOCUS_FORWARD)
                        .firstOrNull { it !is ScrollView }?.requestFocus()
                }
                setOnKeyListener { _, key, event ->
                    if (key == KeyEvent.KEYCODE_DPAD_RIGHT && event.action == KeyEvent.ACTION_DOWN) {
                        performClick()
                        true
                    } else false
                }
            }
            sectionRows[section] = row
            sectionList.put(row, sectionRowHeight)
            if (section == LookPage.BACKDROP) {
                val output = ChoiceRow(this, "Resolution", Resolution.entries, resolution) { it.label }
                output.changed = { onResolutionChanged(output.choice) }
                sectionList.put(output, sectionRowHeight)
            }
        }
        var previewExpanded = false
        fun expandPreview(expand: Boolean) {
            previewExpanded = expand
            caption.visibility = if (expand) View.GONE else View.VISIBLE
            previewFrame.layoutParams = LinearLayout.LayoutParams(-1,
                if (expand) 0 else -2, if (expand) 1f else 0f)
            returnToEditing.visibility = if (expand) View.VISIBLE else View.GONE
            showPreview(previewColumn, expand)
            if (expand) returnToEditing.requestFocus() else inspect.requestFocus()
            updateHeading()
        }
        inspect.setOnClickListener { expandPreview(!previewExpanded) }
        returnToEditing.setOnClickListener { expandPreview(false) }
        dialog.interceptBack = {
            when {
                previewExpanded -> { expandPreview(false); true }
                closeLookDetail != null -> { closeLookDetail?.invoke(); true }
                pages.visibility == View.VISIBLE -> { showSections(); true }
                else -> false
            }
        }
        updateSectionVisibility = {
            sectionRows.forEach { (section, row) ->
                row.visibility = if (when (section) {
                    LookPage.BACKDROP -> true
                    LookPage.ADJUSTMENTS -> look.drawsGradient
                    else -> look.drawsInformation
                }) View.VISIBLE else View.GONE
            }
        }
        updateSectionVisibility()
        fun resetSection() {
            saveChange(selectedSection.reset(look),
                if (selectedSection == LookPage.BACKDROP) Theme.COLOR else selectedTheme)
            val index = sections.indexOf(selectedSection)
            pages.removeViewAt(index)
            val updated = page(selectedSection)
            panels[index] = updated
            pages.addView(updated, index, FrameLayout.LayoutParams(-1, -1))
            updateGrain()
            showControls()
            Toast.makeText(this, "${selectedSection.title} reset. Generate to update wallpapers.",
                Toast.LENGTH_SHORT).show()
        }
        updateHeading = {
            when {
                closeLookDetail != null -> dialog.setHeading(getString(R.string.backup_providers))
                pages.visibility == View.VISIBLE -> dialog.setHeading(selectedSection.title, ::resetSection)
                else -> dialog.setHeading("Customize look")
            }
        }
        dialog.onPageClosed = {
            preview.close()
            showPreview(null, false)
        }
        dialog.open(inspect, 900)
        showPreview(previewColumn, false)
        preview.load(card)
        showControls()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode != KeyEvent.KEYCODE_BACK) {
            lastExitBackAt = 0L
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && event.action == KeyEvent.ACTION_DOWN &&
            onLibraryLeft?.invoke() == true) return true
        return super.dispatchKeyEvent(event)
    }

    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (onShellBack != null) onShellBack?.invoke()
        else if (settingsPages.isNotEmpty()) {
            lastExitBackAt = 0L
            settingsPages.last().handleBack()
        } else if (confirmExit != null) confirmExit?.invoke()
        else warnBeforeExit()
    }

    private fun screensaverSetup() {
        val dialog = Menu(getString(R.string.screensaver_setup), inline = true)
        val side = dp(112)
        val qr = qrImage(side).apply {
            contentDescription = getString(R.string.screensaver_guide)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setImageBitmap(qrBitmap("$PROJECT_URL/blob/main/docs/screensaver.md", side))
        }
        val details = CinemaColumn(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(getString(R.string.screensaver_google_tv), 16).apply {
                maxLines = 2
                setLineSpacing(0f, 1.05f)
            }, LinearLayout.LayoutParams(-1, -2))
            addView(label(getString(R.string.screensaver_scan), 13, muted).apply {
                setLineSpacing(0f, 1.05f)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            addView(label(getString(R.string.screensaver_guide_path), 11, muted).apply {
                setLineSpacing(0f, 1.05f)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        }
        dialog.panel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(qr, LinearLayout.LayoutParams(side, side))
            addView(details, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(16) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        val settings = navigation().apply {
            setText(R.string.screensaver_settings)
            icons(R.drawable.screensaver, R.drawable.arrow_right)
            setOnClickListener {
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_DREAM_SETTINGS))
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(this@SettingsActivity, R.string.screensaver_no_shortcut,
                        Toast.LENGTH_LONG).show()
                } catch (_: SecurityException) {
                    Toast.makeText(this@SettingsActivity, R.string.screensaver_restricted,
                        Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.pinTop(settings, 48, 4)
        dialog.open(settings, 536)
    }

    private fun screensaverMenu() {
        val dialog = Menu(getString(R.string.screensaver_title), inline = true)
        val options = ScreensaverOptions.load(this)
        val duration = ChoiceRow(this, "Show each wallpaper", ScreensaverOptions.intervals,
            options.seconds) { ScreensaverOptions.duration(it) }
        val fade = ChoiceRow(this, "Transition", listOf(true, false), options.crossfade) {
            if (it) "Crossfade" else "Cut"
        }
        val shuffle = ChoiceRow(this, "Shuffle", listOf(false, true), options.shuffle) {
            if (it) "On" else "Off"
        }
        fun selected() = ScreensaverOptions(duration.choice, fade.choice, shuffle.choice)
        listOf(duration, fade, shuffle).forEach { row ->
            row.changed = { selected().save(this) }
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
        for (row in listOf(duration, fade, shuffle)) dialog.panel.put(row, 48)
        val setup = navigation().apply {
            setText(R.string.screensaver_setup)
            icons(R.drawable.screensaver, R.drawable.arrow_right)
            setOnClickListener { screensaverSetup() }
        }
        dialog.panel.put(setup, 48, 6)
        dialog.boxScroll(menuBoxHeight(4, menuRowCapacity(294, 48), 48))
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
                              onChanged: () -> Unit, heightDp: Int = 48) {
        val row = ChoiceRow(this, channel.label, listOf(false, true), channel.key in selected) {
            if (it) "On" else "Off"
        }
        row.changed = {
            if (row.choice) selected.add(channel.key) else selected.remove(channel.key)
            onChanged()
        }
        dialog.panel.put(row, heightDp)
        row.setOnFocusChangeListener { view, focused ->
            if (focused) dialog.alignListEdge(view)
        }
    }

    private fun appChannelsMenu(group: List<FocusChannel>, selected: MutableSet<String>, onChanged: () -> Unit) {
        val dialog = Menu(group.first().app, inline = true)
        val rowHeight = 48
        group.forEach { channelSwitch(dialog, it, selected, onChanged, rowHeight) }
        dialog.fitWholeRows(rowHeight)
        dialog.open(dialog.panel.getChildAt(0), 448)
    }

    private fun channelsCategory() {
        val dialog = Menu("Channels", inline = true)
        val prefs = Wallpapers.prefs(this)
        val app = applicationContext
        val follow = ChoiceRow(this, getString(R.string.follow_title), listOf(false, true),
            prefs.getBoolean(FocusPlayback.PREF, false)) { if (it) "On" else "Off" }
        val delay = ChoiceRow(this, getString(R.string.focus_delay), FocusPlayback.delays,
            FocusPlayback.delayMs(this)) { if (it == 0) "Instant" else "$it ms" }
        fun showFocusOptions() {
            delay.visibility = if (follow.choice) View.VISIBLE else View.GONE
        }
        showFocusOptions()
        follow.changed = {
            prefs.edit().putBoolean(FocusPlayback.PREF, follow.choice).apply()
            showFocusOptions()
            FocusPlayback.shared.reset()
            if (!follow.choice) {
                Wallpapers.worker.execute {
                    if (!prefs.getBoolean(FocusPlayback.PREF, false)) FocusPlayback.folder(app).deleteRecursively()
                }
            }
            Wallpapers.notifyProvider(app)
            FocusPlayback.shared.refreshChannels(app, force = true, delay = 600)
        }
        delay.changed = { prefs.edit().putInt(FocusPlayback.DELAY_PREF, delay.choice).apply() }

        val options = ChannelOptions.load(prefs)
        val limit = ChoiceRow(this, "Items per channel", ChannelOptions.limits, options.limit) { it.toString() }
        val selected = options.selected.toMutableSet()
        fun persist() {
            ChannelOptions(selected.toSet(), limit.choice).save(prefs.edit()).apply()
            FocusPlayback.shared.refreshChannels(app, force = true, delay = 600)
        }
        limit.changed = { persist() }
        fun show() {
            val rowHeight = 44
            dialog.panel.removeAllViews()
            dialog.top.removeAllViews()
            dialog.pinTop(follow, rowHeight)
            dialog.pinTop(delay, rowHeight)
            when {
                Build.VERSION.SDK_INT < 26 -> {
                    val hint = label(getString(R.string.channels_unavailable), 14, muted)
                        .apply { setPadding(dp(12), 0, 0, 0) }
                    dialog.panel.put(hint, 48)
                }
                !FocusChannels.allowed(this) -> {
                    val allow = SettingRow(this).apply {
                        title = "Allow TV listings"
                        value = "Off"
                        setChevron(true)
                    }
                    allow.setOnClickListener {
                        if (!dialog.isShowing) return@setOnClickListener
                        afterListingsPermission = {
                            if (!isDestroyed && dialog.isShowing &&
                                FocusChannels.allowed(this@SettingsActivity)) {
                                show()
                                limit.requestFocus()
                            }
                        }
                        requestPermissions(arrayOf(FocusChannels.PERMISSION), 601)
                    }
                    dialog.panel.put(allow, 48)
                    dialog.panel.put(label(getString(R.string.channels_hint), 12, muted).apply {
                        setPadding(dp(12), 0, dp(12), 0)
                    }, 52, 4)
                }
                else -> {
                    dialog.pinTop(limit, rowHeight)
                    dialog.fitWholeRows(rowHeight)
                    val loading = label("Finding TV channels…", 14, muted)
                        .apply { setPadding(dp(12), 0, 0, 0) }
                    dialog.panel.put(loading, rowHeight)
                    Wallpapers.previews.execute {
                        val channels = try { FocusChannels.discover(app) } catch (e: Exception) {
                            android.util.Log.w("Lobbycard", "Cannot list TV channels: ${e.javaClass.simpleName}")
                            emptyList()
                        }
                        runOnUiThread {
                            if (!dialog.isShowing || isDestroyed ||
                                settingsPages.lastOrNull() !== dialog) return@runOnUiThread
                            if (channels.isEmpty()) {
                                loading.setText(R.string.channels_unavailable)
                                return@runOnUiThread
                            }
                            dialog.panel.removeAllViews()
                            channelSwitch(dialog, FocusChannels.watchNext, selected, ::persist,
                                rowHeight)
                            for (group in FocusChannels.byApp(channels)) {
                                val row = SettingRow(this).apply {
                                    title = group.first().app
                                    setIcon(0)
                                    setChevron(true)
                                    useSettingsSurface()
                                    // Match ChoiceRow's text inset when the leading icon is hidden.
                                    setPadding(dp(2), 0, dp(6), 0)
                                }
                                fun showCount() = row.setValueBadge(getString(R.string.channels_count,
                                    group.count { it.key in selected }, group.size))
                                showCount()
                                row.setOnClickListener {
                                    appChannelsMenu(group, selected) {
                                        showCount()
                                        persist()
                                    }
                                }
                                dialog.panel.put(row, rowHeight)
                                row.setOnFocusChangeListener { view, focused ->
                                    if (focused) dialog.alignListEdge(view)
                                }
                            }
                        }
                    }
                }
            }
            dialog.pinTop(View(this).apply { setBackgroundColor(Cinema.edge) }, 1, 8)
            dialog.pinTop(Space(this), 6)
        }
        show()
        dialog.open(follow, 448)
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
        ListWebServer.start(applicationContext)
        var theme = Look.theme(prefs.all)
        var size = Resolution.entries.firstOrNull {
            it.name == prefs.getString("chosenResolution", prefs.getString("resolution", null))
        } ?: Resolution.UHD
        var batch = prefs.getInt("chosenBatch", prefs.getInt("batch", 40))
        var familyOnly = prefs.getBoolean("familyOnly", false)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(40), dp(36), dp(40), dp(32))
            setBackgroundColor(0xff0c0c0d.toInt())
        }
        val categoryRail = CinemaColumn(this).apply {
            gravity = Gravity.TOP
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = roundedBox(Cinema.settingsRail, 18, 0xff303031.toInt())
        }
        val railScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(categoryRail, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val brandHeight = 38
        val railGap = 16
        val rail = CinemaColumn(this).apply {
            gravity = Gravity.TOP
            put(ImageView(this@SettingsActivity).apply {
                setImageResource(R.drawable.lobby_logo)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(8), dp(4), dp(14), dp(4))
                contentDescription = "Lobbycard"
            }, brandHeight)
            addView(railScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(railGap) })
        }
        val workArea = FrameLayout(this).apply { clipChildren = false }
        val categoryPreview = FrameLayout(this)
        val settingsBody = LinearLayout(this).apply {
            isBaselineAligned = false
            addView(workArea, LinearLayout.LayoutParams(0, -1, 1f))
            addView(categoryPreview, LinearLayout.LayoutParams(0, -1))
        }
        root.addView(rail, LinearLayout.LayoutParams(dp(188), -1))
        root.addView(settingsBody, LinearLayout.LayoutParams(0, -1, 1f).apply {
            marginStart = dp(32)
            topMargin = dp(brandHeight + railGap)
        })
        val cachedPreview = WallpaperPreview(this).apply {
            setImageResource(R.drawable.scenery)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            Cinema.preview(this, subtle = true)
        }
        val cachedCaption = previewCaption(getString(R.string.settings_preview_empty))
        val cachedPreviewColumn = CinemaColumn(this).apply {
            gravity = Gravity.TOP
            addView(cachedPreview, LinearLayout.LayoutParams(-1, -2))
            addView(cachedCaption, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        categoryPreview.addView(cachedPreviewColumn, FrameLayout.LayoutParams(-1, -2))
        val screenWidth = resources.displayMetrics.widthPixels
        val previewWidth = minOf(screenWidth * 35 / 100, dp(330), screenWidth - dp(610))
        var cachedPreviewFile: String? = null
        var cachedPreviewStreamed = false
        var cachedPreviewLabel = ""
        fun updateCachedPreview(card: CachedCard?, streamed: Boolean, themeLabel: String = "") {
            val description = when {
                card == null -> getString(R.string.settings_preview_empty)
                themeLabel.isBlank() -> card.title
                else -> previewThemeCaption(themeLabel, card.title)
            }
            val label = description.toString()
            if (cachedPreviewFile == card?.file && cachedPreviewStreamed == streamed &&
                cachedPreviewLabel == label) return
            cachedPreviewFile = card?.file
            cachedPreviewStreamed = streamed
            cachedPreviewLabel = label
            cachedCaption.text = description
            cachedPreview.tag = null
            cachedPreview.setImageResource(R.drawable.scenery)
            if (card != null && previewWidth >= dp(120)) showFile(cachedPreview, card.file, streamed, previewWidth) {
                cachedPreview.setImageResource(R.drawable.scenery)
                cachedCaption.setText(R.string.preview_unavailable)
            }
        }

        var mode = Mode.valueOf(prefs.getString("chosenMode", prefs.getString("mode", Mode.SERVER.name))!!)
        var storage = ServerStorage.saved(prefs.getString(ServerStorage.PREF, null))
        val feed = Source.entries.firstOrNull { it.name == prefs.getString("source", null) } ?: Source.TRENDING
        if (feed.custom) LibraryList.applied(prefs, feed)?.let { selectedLists[feed] = it }
        var media = runCatching {
            MediaFilter.valueOf(prefs.getString("sourceMedia", MediaFilter.BOTH.name)!!)
        }.getOrDefault(MediaFilter.BOTH)
        selectedLists[feed]?.let { media = it.media }
        var serverAddress = prefs.getString("chosenServerAddress", prefs.getString("address", "")).orEmpty()
        var savedAccounts: Set<String>? = null
        var selectedCategory = SettingsCategory.LIBRARY
        var expandedPreview = false
        var running = false
        var suppressAuto = false
        var autoMode = false
        var autoCategory: SettingsCategory? = null
        var pendingEnter: SettingsCategory? = null
        currentCategory = selectedCategory
        val categoryButtons = linkedMapOf<SettingsCategory, SettingRow>()
        val categoryActions = mutableMapOf<SettingsCategory, () -> Unit>()
        val openers = mutableMapOf<View, View?>()

        val connect = button("Generate").apply { Cinema.primary(this) }
        val exclude = button("Exclude").apply {
            textSize = 13f
            setPadding(dp(10), 0, dp(10), 0)
            Cinema.exclude(this)
            compoundDrawablePadding = dp(5)
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                KeyBadgeDrawable(this@SettingsActivity, "✕", 19,
                    Cinema.white, 0x24ffffff), null, null, null)
        }
        val status = label("", 12, muted).apply {
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setLineSpacing(0f, 0.95f)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val heading = label("", 16).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val saved = label("", 12, muted).apply {
            setSingleLine(true)
            visibility = View.GONE
        }
        val counter = label("", 14)
        val caption = label("", 12, muted).apply {
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val updateBanner = button("").apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(9), 0, dp(9), 0)
        }
        val updateBannerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(updateBanner, LinearLayout.LayoutParams(-2, dp(26)))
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
        val preview = WallpaperPreview(this).apply {
            setImageResource(R.drawable.scenery)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Wallpaper preview. Up or down to browse. OK for full screen."
            isFocusable = false
            Cinema.preview(this, subtle = true)
        }
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addView(connect, LinearLayout.LayoutParams(0, dp(46), 1f))
            addView(exclude, LinearLayout.LayoutParams(dp(150), dp(46)).apply { marginStart = dp(12) })
        }
        val actionGap = dp(8)
        val actionHeight = dp(46)
        val generateBody = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val availW = View.MeasureSpec.getSize(widthMeasureSpec)
                val availH = View.MeasureSpec.getSize(heightMeasureSpec)
                val maxPreviewH = (availH - actionHeight - actionGap).coerceAtLeast(1)
                var pw = availW
                var ph = (pw * 9 + 8) / 16
                if (ph > maxPreviewH) {
                    ph = maxPreviewH
                    pw = (ph * 16 + 8) / 9
                }
                preview.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY))
                actionRow.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(actionHeight, View.MeasureSpec.EXACTLY))
                setMeasuredDimension(availW, availH)
            }
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                val pw = preview.measuredWidth
                val ph = preview.measuredHeight
                val left = (width - pw) / 2
                preview.layout(left, 0, left + pw, ph)
                actionRow.layout(left, ph + actionGap, left + pw, ph + actionGap + actionHeight)
            }
        }.apply {
            addView(preview, FrameLayout.LayoutParams(-1, -1))
            addView(actionRow, FrameLayout.LayoutParams(-1, -1))
        }
        val footerRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addView(heading, LinearLayout.LayoutParams(0, -1, 1f))
            addView(updateBannerRow, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            addView(saved, LinearLayout.LayoutParams(-2, -1).apply { marginStart = dp(10) })
            addView(counter, LinearLayout.LayoutParams(-2, -1).apply { marginStart = dp(8) })
        }
        val footerRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addView(caption, LinearLayout.LayoutParams(-2, -1))
            addView(status, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(10) })
        }
        val generateFooter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(3))
            addView(footerRow1, LinearLayout.LayoutParams(-1, dp(28)))
            addView(footerRow2, LinearLayout.LayoutParams(-1, dp(32)))
        }
        val footerHeight = dp(66)
        val footerGap = dp(8)
        val generatePage = object : LinearLayout(this@SettingsActivity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = View.MeasureSpec.getSize(widthMeasureSpec)
                val height = View.MeasureSpec.getSize(heightMeasureSpec)
                val bodyHeight = (height - footerHeight - footerGap).coerceAtLeast(1)
                val maxPreviewH = (bodyHeight - actionHeight - actionGap).coerceAtLeast(1)
                var pw = width
                var ph = (pw * 9 + 8) / 16
                if (ph > maxPreviewH) {
                    ph = maxPreviewH
                    pw = (ph * 16 + 8) / 9
                }
                generateBody.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(bodyHeight, View.MeasureSpec.EXACTLY))
                generateFooter.measure(
                    View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(footerHeight, View.MeasureSpec.EXACTLY))
                setMeasuredDimension(width, height)
            }
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                val width = r - l
                val height = b - t
                val bodyHeight = (height - footerHeight - footerGap).coerceAtLeast(0)
                val columnWidth = generateFooter.measuredWidth
                val left = ((width - columnWidth) / 2).coerceAtLeast(0)
                generateBody.layout(0, 0, width, bodyHeight)
                generateFooter.layout(left, bodyHeight + footerGap, left + columnWidth,
                    bodyHeight + footerGap + generateFooter.measuredHeight)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            addView(generateBody)
            addView(generateFooter)
        }
        workArea.addView(generatePage, FrameLayout.LayoutParams(-1, -1))

        for (category in SettingsCategory.entries) {
            val categoryRow = SettingRow(this).apply {
                title = category.title
                useSettingsSurface(navigateRight = false)
                setIcon(when (category) {
                    SettingsCategory.LIBRARY -> R.drawable.sparkles
                    SettingsCategory.APPEARANCE -> R.drawable.wallpaper
                    SettingsCategory.ROTATION -> R.drawable.countdown
                    SettingsCategory.CHANNELS -> R.drawable.channels
                    SettingsCategory.SCREENSAVER -> R.drawable.screensaver
                    SettingsCategory.MODE -> R.drawable.mode
                    SettingsCategory.ACCOUNTS -> R.drawable.account
                    SettingsCategory.GENERATE -> R.drawable.expand
                    SettingsCategory.ABOUT -> R.drawable.info
                })
                setChevron(false)
                contentDescription = "${category.title}, settings category"
            }
            categoryButtons[category] = categoryRow
            categoryRail.put(categoryRow, 42, 1)
        }

        fun updatePreviewLayout() {
            val show = expandedPreview || (previewWidth >= dp(120) &&
                selectedCategory != SettingsCategory.GENERATE && selectedCategory != SettingsCategory.ABOUT)
            categoryPreview.visibility = if (show) View.VISIBLE else View.GONE
            workArea.visibility = if (expandedPreview) View.GONE else View.VISIBLE
            categoryPreview.layoutParams = LinearLayout.LayoutParams(
                if (expandedPreview) 0 else previewWidth.coerceAtLeast(0), -1,
                if (expandedPreview) 1f else 0f).apply {
                marginStart = if (expandedPreview) 0 else dp(24)
            }
        }
        fun showAppearancePreview(content: View?, expand: Boolean) {
            val column = content ?: cachedPreviewColumn
            if (categoryPreview.getChildAt(0) !== column) {
                categoryPreview.removeAllViews()
                categoryPreview.addView(column, FrameLayout.LayoutParams(-1, -1))
            }
            expandedPreview = expand
            updatePreviewLayout()
        }
        fun updateCategoryLayout() {
            updatePreviewLayout()
            val topMargin = if (selectedCategory == SettingsCategory.GENERATE) 0 else dp(brandHeight + railGap)
            val layout = settingsBody.layoutParams as LinearLayout.LayoutParams
            if (layout.topMargin != topMargin) {
                layout.topMargin = topMargin
                settingsBody.layoutParams = layout
            }
            categoryButtons.forEach { (category, row) ->
                row.isSelected = category == selectedCategory
            }
        }
        fun showPageOnTop(page: View) {
            for (index in 0 until workArea.childCount) workArea.getChildAt(index).visibility = View.GONE
            workArea.addView(page, FrameLayout.LayoutParams(-1, -1))
        }
        fun autoShowCategory(category: SettingsCategory) {
            if (running) return
            pendingEnter = null
            if (settingsPages.isNotEmpty()) {
                for (page in settingsPages.toList().asReversed()) page.dismiss()
            }
            openers.clear()
            autoCategory = category
            if (category == SettingsCategory.GENERATE) {
                autoMode = false
                for (index in 0 until workArea.childCount) workArea.getChildAt(index).visibility = View.GONE
                generatePage.visibility = View.VISIBLE
                return
            }
            autoMode = true
            generatePage.visibility = View.GONE
            categoryRail.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            categoryActions[category]?.invoke()
        }
        fun selectCategory(category: SettingsCategory) {
            if (selectedCategory == category) {
                updateCategoryLayout()
                return
            }
            selectedCategory = category
            currentCategory = category
            updateCategoryLayout()
            autoShowCategory(category)
        }
        fun enterCategory(category: SettingsCategory) {
            if (running) return
            if (category == SettingsCategory.GENERATE) {
                autoMode = false
                pendingEnter = null
                for (index in 0 until workArea.childCount) {
                    val child = workArea.getChildAt(index)
                    if (child !== generatePage) child.visibility = View.GONE
                }
                generatePage.visibility = View.VISIBLE
                if (!connect.requestFocus()) preview.requestFocus()
                return
            }
            val page = settingsPages.lastOrNull()
            if (page != null && page.isCategoryRootPage(category)) {
                autoMode = false
                pendingEnter = null
                categoryRail.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                page.focusInitial()?.requestFocus()
            } else {
                pendingEnter = category
            }
        }
        exitCategoryPage = {
            autoMode = false
            pendingEnter = null
            categoryRail.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            suppressAuto = true
            categoryButtons[selectedCategory]?.requestFocus()
            suppressAuto = false
        }
        showSettingsPage = { page ->
            val menu = settingsPages.last()
            val auto = autoMode && selectedCategory == autoCategory
            openers[page] = currentFocus
            if (auto) {
                showPageOnTop(page)
                if (pendingEnter == selectedCategory || !menu.isCategoryRootPage(selectedCategory)) {
                    pendingEnter = null
                    autoMode = false
                    categoryRail.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    menu.focusInitial()?.requestFocus()
                }
            } else {
                categoryRail.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                showPageOnTop(page)
                menu.focusInitial()?.requestFocus()
            }
        }
        hideSettingsPage = { page ->
            val focusedInside = page.hasFocus()
            val host = page.parent as? FrameLayout
            if (host != null) {
                host.removeView(page)
                if (host.childCount > 0) {
                    host.getChildAt(host.childCount - 1).visibility = View.VISIBLE
                }
            }
            if (settingsPages.isEmpty()) {
                categoryRail.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                if (autoCategory == selectedCategory) autoMode = false
            }
            val opener = openers.remove(page)
            if (focusedInside) {
                suppressAuto = true
                opener?.takeIf { it.isShown }?.requestFocus()
                suppressAuto = false
                if (settingsPages.isEmpty() && selectedCategory != SettingsCategory.GENERATE) {
                    workArea.post {
                        if (!isDestroyed && settingsPages.isEmpty() &&
                            selectedCategory != SettingsCategory.GENERATE && currentFocus === opener) {
                            autoShowCategory(selectedCategory)
                        }
                    }
                }
            }
        }
        updateBanner.setOnClickListener {
            categoryButtons.getValue(SettingsCategory.ABOUT).requestFocus()
        }
        categoryButtons.forEach { (category, row) ->
            row.setOnFocusChangeListener { _, focused ->
                if (focused && !suppressAuto) {
                    if (selectedCategory != category) {
                        selectCategory(category)
                    } else if (settingsPages.isEmpty() && category != SettingsCategory.GENERATE) {
                        autoShowCategory(category)
                    }
                }
            }
            row.setOnClickListener { enterCategory(category) }
            row.setOnKeyListener { _, key, event ->
                if (key == KeyEvent.KEYCODE_DPAD_RIGHT && event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) enterCategory(category)
                    true
                } else false
            }
        }
        fun leaveToRail(target: View) {
            target.setOnKeyListener { _, key, event ->
                if (key == KeyEvent.KEYCODE_DPAD_LEFT && event.action == KeyEvent.ACTION_DOWN) {
                    categoryButtons.getValue(SettingsCategory.GENERATE).requestFocus()
                    true
                } else false
            }
        }
        leaveToRail(connect)
        connect.setOnKeyListener { _, key, event ->
            when {
                key == KeyEvent.KEYCODE_DPAD_LEFT && event.action == KeyEvent.ACTION_DOWN -> {
                    categoryButtons.getValue(SettingsCategory.GENERATE).requestFocus()
                    true
                }
                key == KeyEvent.KEYCODE_DPAD_UP && event.action == KeyEvent.ACTION_DOWN && preview.isFocusable -> {
                    preview.requestFocus(); true
                }
                else -> false
            }
        }
        exclude.setOnKeyListener { _, key, event ->
            when {
                key == KeyEvent.KEYCODE_DPAD_UP && event.action == KeyEvent.ACTION_DOWN && preview.isFocusable -> {
                    preview.requestFocus(); true
                }
                key == KeyEvent.KEYCODE_DPAD_LEFT && event.action == KeyEvent.ACTION_DOWN -> {
                    connect.requestFocus(); true
                }
                else -> false
            }
        }
        updateCategoryLayout()

        fun focusedInRail(): Boolean {
            val focus = currentFocus ?: return false
            var view: View? = focus
            while (view != null) {
                if (view === rail) return true
                view = view.parent as? View
            }
            return false
        }
        onLibraryLeft = {
            if (selectedCategory == SettingsCategory.GENERATE || running) false
            else if (focusedInRail() || expandedPreview) true
            else if (currentFocus is ChoiceRow<*>) false
            else if (settingsPages.lastOrNull()?.isCategoryRootPage(selectedCategory) == true ||
                currentFocus == null) {
                exitCategoryPage?.invoke()
                true
            } else false
        }
        fun handleShellBack() {
            val focus = currentFocus
            var inWork = false
            var view: View? = focus
            while (view != null) {
                if (view === workArea) { inWork = true; break }
                view = view.parent as? View
            }
            when {
                settingsPages.isNotEmpty() && !focusedInRail() -> {
                    lastExitBackAt = 0L
                    settingsPages.last().handleBack()
                }
                settingsPages.isNotEmpty() -> warnBeforeExit()
                confirmExit != null -> {
                    lastExitBackAt = 0L
                    confirmExit?.invoke()
                }
                inWork -> {
                    lastExitBackAt = 0L
                    categoryButtons[selectedCategory]?.requestFocus()
                }
                else -> warnBeforeExit()
            }
        }
        onShellBack = ::handleShellBack
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                onShellBack?.invoke() ?: warnBeforeExit()
            }
        }
        categoryActions[SettingsCategory.ABOUT] = ::aboutMenu
        categoryActions[SettingsCategory.CHANNELS] = { channelsCategory() }
        categoryActions[SettingsCategory.SCREENSAVER] = { screensaverMenu() }

        fun generateLabel() = if (mode == Mode.SERVER) {
            if (prefs.contains("serverJob")) "View server progress" else "Generate on server"
        } else
            if (batch == 1) "Generate wallpaper" else "Generate up to $batch"
        fun refreshAccounts() {
            loadSaved { saved ->
                if (isDestroyed) return@loadSaved
                savedAccounts = saved
                updateCategoryLayout()
            }
        }
        fun controls() {
            val local = mode == Mode.STANDALONE
            val library = LibraryStore.load(prefs)
            connect.text = generateLabel()
            connect.isEnabled = library.enabled.isNotEmpty()
            status.text = when {
                library.enabled.isEmpty() -> "Enable a list in Library to generate."
                local -> "Generate wallpapers on this TV."
                else -> prefs.getString("serverProgress", "This TV selects titles. Your server renders them.")
            }
            updateCategoryLayout()
        }
        fun openMode(focusAddress: Boolean = false) {
            val dialog = Menu("Mode", inline = true)
            val modeRow = ChoiceRow(this, "Render wallpapers", Mode.entries, mode) {
                if (it == Mode.SERVER) "Server" else "Standalone"
            }
            val address = EditText(this).apply {
                typeface = inter
                textSize = 14f
                setTextColor(white)
                setHintTextColor(muted)
                hint = "Server address"
                contentDescription = "Server address"
                setSingleLine()
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                imeOptions = EditorInfo.IME_ACTION_DONE
                setText(serverAddress)
                Cinema.field(this)
                setSelectAllOnFocus(true)
            }
            val storageRow = ChoiceRow(this, "Storage", ServerStorage.entries, storage) { it.label }
            fun updateModeFields() {
                val server = modeRow.choice == Mode.SERVER
                storageRow.visibility = if (server) View.VISIBLE else View.GONE
                address.visibility = storageRow.visibility
            }
            modeRow.changed = {
                mode = modeRow.choice
                prefs.edit().putString("chosenMode", mode.name).apply()
                updateModeFields()
                controls()
            }
            storageRow.changed = {
                storage = storageRow.choice
                prefs.edit().putString(ServerStorage.PREF, storage.name).apply()
            }
            address.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    serverAddress = s?.toString()?.trim().orEmpty()
                    prefs.edit().putString("chosenServerAddress", serverAddress).apply()
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
            dialog.panel.put(modeRow, 48, 6)
            dialog.panel.put(address, 48, 6)
            dialog.panel.put(storageRow, 48, 6)
            updateModeFields()
            dialog.open(if (focusAddress && mode == Mode.SERVER) address else modeRow, 460)
        }
        categoryActions[SettingsCategory.MODE] = { openMode() }
        categoryActions[SettingsCategory.LIBRARY] = { openLibraryMenu(onChanged = ::controls) }
        var loadingAccounts = false
        categoryActions[SettingsCategory.ACCOUNTS] = {
            if (!loadingAccounts) {
                loadingAccounts = true
                loadSaved { saved ->
                    loadingAccounts = false
                    if (isFinishing || isDestroyed || selectedCategory != SettingsCategory.ACCOUNTS ||
                        settingsPages.isNotEmpty()) return@loadSaved
                    savedAccounts = saved
                    manageAccounts(feed, saved) {
                        controls()
                        refreshAccounts()
                        status.text = it
                    }
                }
            }
        }
        var displayedFile: String? = null
        fun showCached() {
            val cards = Wallpapers.playableCards(this)
            if (cards.isEmpty()) {
                updateCachedPreview(null, false)
                preview.tag = null
                displayedFile = null
                preview.isFocusable = false
                preview.setOnClickListener(null)
                preview.isClickable = false
                preview.setImageResource(R.drawable.scenery)
                heading.text = ""
                saved.visibility = View.GONE
                counter.text = ""
                val savedAny = cachedCards(prefs.all).any {
                    File(Wallpapers.folder(this), it.file).isFile
                }
                caption.text = if (familyOnly && savedAny)
                    "No family-rated wallpapers saved. Apply to generate."
                else "Generate wallpapers to see them here."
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
                updateCachedPreview(card, streamed != null, streamed?.theme?.name ?: prefs.getString("theme", "").orEmpty())
                showFile(preview, card.file, streamed != null, 960) {
                    preview.setImageResource(R.drawable.scenery)
                    caption.setText(R.string.preview_unavailable)
                }
                heading.text = card.title
                counter.text = boxed("", "${index + 1} / ${cards.size}")
                caption.text = boxed("", streamed?.theme?.name ?: prefs.getString("theme", "")!!, cached.label)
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
                onPreviewReturn = { file ->
                    displayedFile = file
                    showCached()
                }
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(this, PreviewActivity::class.java)
                    .putStringArrayListExtra("files", ArrayList(cards.map { it.file }))
                    .putExtra("file", cards[index].file).putExtra("streamed", streamed != null), PreviewActivity.REQUEST)
            }
            preview.isFocusable = true
            preview.setOnFocusChangeListener { _, focused ->
                heading.setTextColor(white)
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
                    val app = applicationContext
                    val host = if (streamed != null) streamed.address else prefs.getString("address", null)
                        ?.takeIf { prefs.getString("mode", null) == Mode.SERVER.name && it.isNotBlank() }
                    exclude.isEnabled = false
                    Wallpapers.worker.execute {
                        val local = runCatching { Wallpapers.exclude(app, card.file, title, host) }
                        val server = local.isSuccess && (host == null || runCatching {
                            Server(host, Theme.COLOR, token = ServerTokens.get(app, host)).exclude(title)
                        }.onFailure {
                            android.util.Log.w("Lobbycard", "Server exclude failed: ${it.javaClass.simpleName}")
                        }.isSuccess)
                        runOnUiThread {
                            if (isDestroyed) return@runOnUiThread
                            exclude.isEnabled = true
                            status.text = when {
                                local.isFailure -> "Couldn’t exclude “$title”."
                                !server -> "Excluded “$title” on this TV. Couldn’t update the server."
                                else -> "Excluded “$title”. Manage it in Library → Excluded titles."
                            }
                            if (selectedCategory == SettingsCategory.GENERATE) {
                                if (displayedFile == null) connect.requestFocus() else preview.requestFocus()
                            }
                        }
                    }
                }
                confirmDialog.open(cancel, 460)
            }
            connect.text = generateLabel()
        }
        var warning: Menu? = null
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
            val host = serverAddress
            val selected = mode
            val chosenSource = feed
            val chosenList = selectedLists[chosenSource]
            if (LibraryStore.load(prefs).enabled.isEmpty()) {
                status.text = "Enable a list in Library to generate."
                return
            }
            if (!Vault.configured(this)) {
                categoryButtons.getValue(SettingsCategory.ACCOUNTS).requestFocus()
                enterCategory(SettingsCategory.ACCOUNTS)
                return
            }
            if (selected == Mode.SERVER && host.isEmpty()) {
                categoryButtons.getValue(SettingsCategory.MODE).requestFocus()
                openMode(focusAddress = true)
                status.text = "Enter the server address and port."
                return
            }
            val chosen = theme
            val output = size
            status.text = if (selected == Mode.SERVER) "Sending Library to the server…"
                else "Generating ${output.label} wallpapers on this TV…"
            running = true
            categoryButtons.forEach { (category, row) -> row.isEnabled = category == SettingsCategory.GENERATE }
            guardExit()
            exclude.isEnabled = false
            connect.requestFocus()
            connect.text = if (selected == Mode.SERVER) "Cancel request" else "Cancel"
            val requested = batch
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
                    exclude.isEnabled = true
                    connect.text = generateLabel()
                    connect.isEnabled = LibraryStore.load(prefs).enabled.isNotEmpty()
                    categoryButtons.values.forEach { it.isEnabled = true }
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
                            else "Couldn’t generate. Check your lists, accounts and Wi-Fi."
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
        categoryActions[SettingsCategory.APPEARANCE] = {
            val card = Wallpapers.playableCards(this).find { it.file == displayedFile }
            lookMenu(theme, card, size, ::showAppearancePreview, onResolutionChanged = { resolution ->
                size = resolution
                prefs.edit().putString("chosenResolution", resolution.name).apply()
                status.setText(R.string.resolution_changed)
            }) { savedTheme ->
                theme = savedTheme
                FocusPlayback.shared.refreshChannels(applicationContext, force = true, delay = 600)
                status.text = "Look saved. Generate wallpapers to apply it."
            }
        }
        categoryActions[SettingsCategory.ROTATION] = {
            val dialog = Menu("Rotation", inline = true)
            val panel = dialog.panel
            val amount = ChoiceRow(this, "Batch size", (1..100).toList(), batch, continuous = true) { it.toString() }
            val selectedArtwork = ArtworkSelection.saved(prefs.getString("artworkSelection", null))
            val artwork = ChoiceRow(this, "Backdrops per title", ArtworkSelection.entries, selectedArtwork) { it.label }
            val autoRow = ChoiceRow(this, "Auto-generate", listOf(12, 24, 48, 168, 0),
                prefs.getInt("autoGenerate", 24)) { hours ->
                when (hours) {
                    12 -> "12 hours"
                    24 -> "24 hours"
                    48 -> "2 days"
                    168 -> "7 days"
                    else -> "Off"
                }
            }
            val familyRow = ChoiceRow(this, "Family ratings", listOf(false, true), familyOnly) {
                if (it) "Family only" else "All ratings"
            }
            fun row(button: Button) {
                panel.put(button, 48)
                button.setOnFocusChangeListener { view, focused ->
                    if (focused) dialog.alignListEdge(view)
                }
            }
            row(amount)
            amount.setOnClickListener {
                amount.pick(listOf(1, 5, 10, 20, 40, 60, 100).firstOrNull { it > amount.choice } ?: 1)
            }
            row(artwork)
            row(autoRow)
            row(familyRow)
            amount.changed = {
                batch = amount.choice
                prefs.edit().putInt("chosenBatch", batch).apply()
                connect.text = generateLabel()
            }
            artwork.changed = {
                prefs.edit().putString("artworkSelection", artwork.choice.name).apply()
                status.text = "Generate wallpapers to apply your changes."
            }
            autoRow.changed = { prefs.edit().putInt("autoGenerate", autoRow.choice).apply() }
            familyRow.changed = {
                familyOnly = familyRow.choice
                prefs.edit().putBoolean("familyOnly", familyOnly).apply()
                FocusPlayback.shared.reset()
                Wallpapers.notifyProvider(this)
                FocusPlayback.shared.refreshChannels(applicationContext, force = true, delay = 600)
                showCached()
                status.text = "Generate to refresh your wallpapers."
            }
            dialog.open(amount, 400)
        }
        connect.setOnClickListener { refresh() }
        setContentView(root)
        controls()
        refreshAccounts()
        showCached()
        syncListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (!isDestroyed) {
                if (key == "excludedTitles") showCached()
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
        categoryButtons.getValue(SettingsCategory.LIBRARY).requestFocus()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PreviewActivity.REQUEST) {
            val callback = onPreviewReturn
            onPreviewReturn = null
            if (resultCode == RESULT_OK) data?.getStringExtra("file")?.let { callback?.invoke(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        updateCheck?.invoke()
    }

    override fun onDestroy() {
        while (settingsPages.isNotEmpty()) settingsPages.last().dismiss()
        showSettingsPage = null
        hideSettingsPage = null
        syncListener?.let { Wallpapers.prefs(this).unregisterOnSharedPreferenceChangeListener(it) }
        syncListener = null
        updateCheck = null
        ListWebServer.stop()
        super.onDestroy()
    }
}

class PreviewActivity : Activity() {
    companion object {
        const val REQUEST = 602
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        immersive()
        val name = intent.getStringExtra("file") ?: return finish()
        val files = intent.getStringArrayListExtra("files").orEmpty().ifEmpty { listOf(name) }
        var index = files.indexOf(name).coerceAtLeast(0)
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
        fun display() {
            unavailable.visibility = View.GONE
            setResult(RESULT_OK, Intent().putExtra("file", files[index]))
            showFile(view, files[index], streamed, resources.displayMetrics.widthPixels, fade = true) {
                unavailable.visibility = View.VISIBLE
            }
        }
        view.setOnKeyListener { _, key, event ->
            val step = when (key) {
                KeyEvent.KEYCODE_DPAD_UP -> -1
                KeyEvent.KEYCODE_DPAD_DOWN -> 1
                else -> return@setOnKeyListener false
            }
            if (event.action == KeyEvent.ACTION_DOWN && files.size > 1) {
                index = (index + step + files.size) % files.size
                display()
            }
            true
        }
        view.requestFocus()
        display()
    }
}
