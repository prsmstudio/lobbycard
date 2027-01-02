package tv.lobbycard

import android.content.Context
import android.database.ContentObserver
import android.media.tv.TvContract
import android.os.Binder
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import okhttp3.Call
import okhttp3.Response
import tv.projectivy.plugin.wallpaperprovider.api.Event
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper
import java.io.File
import java.io.InterruptedIOException
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Only the current focus render owns these calls; normal generation uses the same HTTP pool. */
internal class FocusCalls {
    private var active: Call? = null
    private val cancellation = CountDownLatch(1)
    val cancelled get() = cancellation.count == 0L
    fun cancelledWithin(ms: Long) = cancellation.await(ms, TimeUnit.MILLISECONDS)

    @Synchronized fun begin(call: Call) {
        if (cancelled) throw InterruptedIOException("Focus changed")
        active = call
    }

    @Synchronized fun end() { active = null }

    @Synchronized fun cancel() {
        cancellation.countDown()
        active?.cancel()
    }
}

internal fun <T> Call.readResponse(calls: FocusCalls?, read: (Response) -> T): T {
    calls?.begin(this)
    return try { execute().use(read) } finally { calls?.end() }
}

/** Only Projectivy and our own process may start lookups or read browsing artwork. */
internal fun isLauncherCaller(c: Context): Boolean {
    val uid = Binder.getCallingUid()
    return uid == Process.myUid() || c.packageManager.getPackagesForUid(uid)?.contains("com.spocky.projengmenu") == true
}

internal data class FocusRequest(
    val title: FocusedTitle, val mode: Mode, val address: String, val theme: Theme,
    val size: Resolution, val look: Look, val family: Boolean, val excluded: Set<String>,
    val day: String
) {
    val calls = FocusCalls()
    // Only date-sensitive badges need a fresh image at midnight.
    private val identity by lazy {
        val fields = listOf(title.normalized, title.movie, title.year, mode, address, theme, size,
            look.signature(), look.availability.country, family, excluded.sorted())
        val key = (if (look.artworkOnly) fields + Wallpapers.ARTWORK_ONLY_REVISION else fields).joinToString("\u0000")
        UUID.nameUUIDFromBytes(key.toByteArray()).toString()
    }
    val filename get() = "$identity.jpg"
    val datedFilename by lazy { "${UUID.nameUUIDFromBytes("$identity/$day".toByteArray())}.jpg" }
    private var dated = false
    var resolvedTitlePath: String? = null
        private set
    val outputName get() = if (dated) datedFilename else filename
    fun cached(dir: File): File? = File(dir, filename).takeIf { it.isFile }
        ?: File(dir, datedFilename).takeIf { it.isFile }

    companion object {
        fun load(c: Context, title: FocusedTitle): FocusRequest {
            val p = Wallpapers.prefs(c)
            val mode = Mode.valueOf(p.getString("mode", Mode.SERVER.name)!!)
            return FocusRequest(title, mode,
                if (mode == Mode.SERVER) p.getString("address", "").orEmpty() else "",
                Look.theme(p.all), Resolution.valueOf(p.getString("resolution", Resolution.UHD.name)!!),
                Look.load(c), p.getBoolean("familyOnly", false),
                p.getStringSet("excludedTitles", emptySet()).orEmpty().toSet(), LocalDate.now().toString())
        }
    }

    fun saved(c: Context): Wallpaper? {
        if (title.year != null) return null // Batch records do not carry the release year.
        val data = Wallpapers.prefs(c).all
        if (look.artworkOnly && ((data["renderRevision"] as? Int) ?: 0) < Wallpapers.ARTWORK_ONLY_REVISION) return null
        if (data["renderedLook"] != look.signature() || data["theme"] != theme.name ||
            data["resolution"] != size.name) return null
        val match = rotationCards(data, family, excluded).filter {
            it.id != null && !it.stale(day) && title.matches(it.title) &&
                (title.movie == null || title.movie == it.id.startsWith("movie/"))
        }.distinctBy { it.titlePath }.singleOrNull() ?: return null
        if (!File(Wallpapers.folder(c), match.file).isFile) return null
        return tmdbWallpaper("content://${c.packageName}.wallpapers/${match.file}", match.title, match.titlePath)
    }

    fun render(c: Context, temp: File, current: () -> Boolean): Boolean {
        if (!Vault.configured(c) || (mode == Mode.SERVER && address.isBlank())) return false
        val catalog = Catalog(Vault.load(c), calls)
        val id = catalog.focusedTitle(title, excluded) ?: return false
        if (!current()) return false
        if (mode == Mode.SERVER) {
            Server(address, theme, family, ServerTokens.get(c, address), look).focused(temp, id, calls)
            dated = look.drawsInformation && look.availability.mode != AvailabilityMode.OFF
            if (size == Resolution.HD) Wallpapers.downsampleServerImage(temp)
        } else {
            val film = catalog.details(id, look)
            if (!current() || film.backdrop.isBlank() || film.title in excluded ||
                (family && !isFamilyRated(film.certification))) return false
            dated = film.badges.any { it.icon != "provider" && ratingKey(it.icon) == null }
            Renderer(c).render(catalog::artwork, film, theme, temp, size, look)
        }
        resolvedTitlePath = id.path
        return true
    }
}

internal typealias FocusRenderer = (FocusRequest, Context, File, () -> Boolean) -> Boolean

/** The timer's rotation remains independent of transient Projectivy program focus. */
internal class FocusPlayback(
    private val render: FocusRenderer = { request, context, file, current -> request.render(context, file, current) },
    private val notify: (Context) -> Unit = { Wallpapers.notifyProvider(it) }
) {
    companion object {
        const val PREF = "followFocusedTitle"
        const val SEEN = "followFocusedTitleSeen"
        const val DELAY_PREF = "focusDelayMs"
        val delays = (0..500 step 100).toList()
        fun delayMs(c: Context) = Wallpapers.prefs(c).getInt(DELAY_PREF, 300).takeIf { it in delays } ?: 300
        val shared = FocusPlayback()
        fun folder(c: Context) = File(c.cacheDir, "focused")
        fun trim(dir: File, prepared: Set<String> = emptySet()) {
            val files = dir.listFiles().orEmpty()
            files.filter { it.extension == "jpg" && it.name !in prepared }
                .sortedByDescending { it.lastModified() }.drop(20).forEach { it.delete() }
            files.filter { it.extension == "tmdb" && !File(dir, "${it.nameWithoutExtension}.jpg").exists() }
                .forEach { it.delete() }
        }
    }

    private var selected: FocusRequest? = null
    private var visible: Wallpaper? = null
    private var overrideShown = false
    private var pending: ScheduledFuture<*>? = null
    private var scan: ScheduledFuture<*>? = null
    private var observer: ContentObserver? = null
    private var lastScan = -1L
    private var warming: FocusRequest? = null
    private var prepared = emptySet<String>()

    /** Run while the provider is in use. Recheck on bind, on listings changes and after settings edits. */
    @Synchronized fun refreshChannels(c: Context, force: Boolean = false, delay: Long = 0) {
        if (Build.VERSION.SDK_INT < 26) return
        val now = SystemClock.elapsedRealtime()
        if (!force && lastScan >= 0 && now - lastScan < 15 * 60_000L) return
        lastScan = now
        scan?.cancel(false)
        if (force && delay == 0L) warming?.calls?.cancel()
        scan = Wallpapers.worker.schedule({ scanChannels(c) }, delay, TimeUnit.MILLISECONDS)
    }

    private fun enabled(c: Context) = Wallpapers.prefs(c).getBoolean(PREF, false) && FocusChannels.allowed(c)

    private fun scanChannels(c: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val options = ChannelOptions.load(Wallpapers.prefs(c))
        try {
            if (options.selected.isEmpty() || !enabled(c)) {
                observer?.let { c.contentResolver.unregisterContentObserver(it) }
                observer = null
                if (prepared.isNotEmpty()) trim(folder(c))
                prepared = emptySet()
                return
            }
            if (observer == null) {
                val changes = object : ContentObserver(null) {
                    override fun onChange(selfChange: Boolean) = refreshChannels(c, force = true, delay = 3000)
                }
                observer = changes
                for (uri in listOf(TvContract.Channels.CONTENT_URI, TvContract.PreviewPrograms.CONTENT_URI,
                    TvContract.WatchNextPrograms.CONTENT_URI)) {
                    c.contentResolver.registerContentObserver(uri, true, changes)
                }
            }
            val requests = FocusChannels.titles(c, options).map { FocusRequest.load(c, it) }
                .filterNot { it.excluded.any(it.title::matches) }
            val pins = requests.flatMap { listOf(it.filename, it.datedFilename) }.toSet()
            prepared = pins
            trim(folder(c), pins)
            Log.d("Lobbycard", "Channel preparation: ${requests.size} distinct titles")
            warm(c, ArrayDeque(requests), pins)
        } catch (e: Exception) {
            Log.w("Lobbycard", "Channel listings unavailable: ${e.javaClass.simpleName}")
        }
    }

    // A single queued step gives new focus requests priority and keeps 4K memory use bounded.
    private fun warm(c: Context, queue: ArrayDeque<FocusRequest>, pins: Set<String>) {
        if (prepared !== pins || queue.isEmpty() || !enabled(c)) return
        val next = synchronized(this) {
            if (pending?.isDone == false) null else queue.removeFirst().also { warming = it }
        }
        if (next != null) {
            try {
                if (next.cached(folder(c)) == null && next.saved(c) == null) {
                    prepare(c, next) {
                        !next.calls.cancelled && enabled(c) && next == FocusRequest.load(c, next.title)
                    }
                }
            } finally {
                synchronized(this) { warming = null }
                // A foreground miss interrupted this transfer. Retry it after the other rows.
                if (next.calls.cancelled) queue.addLast(next.copy())
            }
        }
        if (queue.isNotEmpty()) Wallpapers.worker.schedule({ warm(c, queue, pins) }, 250, TimeUnit.MILLISECONDS)
    }

    @Synchronized fun reset() {
        pending?.cancel(false)
        selected?.calls?.cancel()
        pending = null
        selected = null
        visible = null
        overrideShown = false
    }

    /** null asks for the regular batch. Empty means no update for this dynamic event. */
    fun request(c: Context, event: Event?): List<Wallpaper>? {
        val next: FocusRequest
        val image: Wallpaper
        val delay: Long
        val target: File?
        synchronized(this) {
            if (event !is Event.ProgramCardFocused || !Wallpapers.prefs(c).getBoolean(PREF, false)) {
                return otherEvent(c, event)
            }
            val title = FocusedTitle.parse(event.title, event.type) ?: return leave()
            next = FocusRequest.load(c, title)
            if (next == selected) {
                visible?.let { return listOf(it) }
                if (pending?.isDone == false) return emptyList()
            }
            if (next.excluded.any(title::matches)) return leave()
            pending?.cancel(false)
            pending = null
            selected?.calls?.cancel()
            selected = next
            visible = null
            target = next.cached(folder(c))
            delay = delayMs(c).toLong()
            val cached = target?.let { wallpaper(c, next, it.name) } ?: next.saved(c)
            if (cached == null) {
                // Only the generation worker does network I/O and 4K rendering.
                warming?.takeIf { it.filename != next.filename }?.calls?.cancel()
                pending = Wallpapers.worker.schedule({ generate(c, next) }, delay, TimeUnit.MILLISECONDS)
                return emptyList()
            }
            image = cached
        }
        // Projectivy can coalesce update broadcasts. Return prepared art on the original
        // background Binder call, releasing the lock so the next focus event can cancel it.
        try {
            if (delay > 0 && next.calls.cancelledWithin(delay)) return emptyList()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return emptyList()
        }
        synchronized(this) {
            if (!current(c, next)) return emptyList()
            target?.setLastModified(System.currentTimeMillis())
            visible = image
            overrideShown = true
            Log.d("Lobbycard", "Returning prepared wallpaper directly")
            return listOf(image)
        }
    }

    private fun leave(): List<Wallpaper>? {
        val restore = overrideShown
        reset()
        return if (restore) null else emptyList()
    }

    private fun otherEvent(c: Context, event: Event?): List<Wallpaper>? {
        val focusEvent = event is Event.ProgramCardFocused || event is Event.CardFocused
        if (!Wallpapers.prefs(c).getBoolean(PREF, false)) {
            reset()
            return if (focusEvent) emptyList() else null
        }
        if (focusEvent) return leave()
        val last = selected ?: return null
        if (last != FocusRequest.load(c, last.title)) {
            reset()
            return null
        }
        return visible?.let { listOf(it) }
    }

    private fun wallpaper(c: Context, request: FocusRequest, name: String): Wallpaper {
        val path = request.resolvedTitlePath ?: try {
            titleFile(File(folder(c), name)).readText()
        } catch (_: java.io.IOException) {
            null
        }
        return tmdbWallpaper("content://${c.packageName}.wallpapers/focus/$name", request.title.name, path)
    }

    private fun titleFile(image: File) = File(image.parentFile, "${image.nameWithoutExtension}.tmdb")

    @Synchronized private fun current(c: Context, request: FocusRequest) =
        selected === request && Wallpapers.prefs(c).getBoolean(PREF, false) &&
            FocusRequest.load(c, request.title) == request

    private fun generate(c: Context, request: FocusRequest) {
        if (!current(c, request)) return
        val target = request.cached(folder(c)) ?: prepare(c, request) { current(c, request) } ?: return
        publish(c, request, wallpaper(c, request, target.name))
    }

    private fun publish(c: Context, request: FocusRequest, image: Wallpaper) {
        synchronized(this) {
            if (!current(c, request)) return
            visible = image
            overrideShown = true
            pending = null
        }
        Log.d("Lobbycard", "Focused wallpaper ready")
        if (current(c, request)) notify(c)
    }

    private fun prepare(c: Context, request: FocusRequest, current: () -> Boolean): File? {
        val dir = folder(c)
        val temp = File(dir, "incoming")
        try {
            if (!current()) return null
            dir.mkdirs()
            Wallpapers.requireSpace(dir)
            temp.delete()
            if (!render(request, c, temp, current) || !current()) {
                if (current()) Log.d("Lobbycard", "No matching focused wallpaper")
                return null
            }
            Wallpapers.validateImage(temp)
            val target = File(dir, request.outputName)
            if (!current()) return null
            val metadata = titleFile(target)
            try {
                request.resolvedTitlePath?.let(metadata::writeText)
            } catch (e: java.io.IOException) {
                metadata.delete()
                Log.w("Lobbycard", "Could not cache focused wallpaper attribution: ${e.javaClass.simpleName}")
            }
            if (!temp.renameTo(target)) {
                metadata.delete()
                return null
            }
            trim(dir, prepared)
            return target
        } catch (e: Exception) {
            if (!request.calls.cancelled) Log.w("Lobbycard", "Keeping wallpaper after focus lookup: ${e.javaClass.simpleName}")
            return null
        } finally {
            temp.delete()
        }
    }
}
