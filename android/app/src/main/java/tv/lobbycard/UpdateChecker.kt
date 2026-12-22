package tv.lobbycard

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class UpdateCheck(
    val current: String,
    val latest: String? = null,
    val available: Boolean = false,
    val error: String? = null,
    val apk: UpdateApk? = null
)

internal data class UpdateApk(val version: String, val size: Long, val digest: String) {
    val name get() = "lobbycard-$version.apk"
    val url get() = "${UpdateChecker.PROJECT_URL}/releases/download/v$version/$name"
}

/** Only advertise published releases with a matching installable asset. */
internal object UpdateChecker {
    const val PROJECT_URL = "https://github.com/prsmstudio/lobbycard"
    private const val repo = "prsmstudio/lobbycard"
    private const val api = "https://api.github.com/repos/$repo"
    private const val prefLatest = "updateLatest"
    private const val prefChecked = "updateCheckedAt"
    private const val prefError = "updateError"
    private val http = OkHttpClient.Builder().followRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS).build()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lobbycard-update").apply { isDaemon = true }
    }

    fun versionParts(value: String): List<Int> {
        val clean = value.trim().removePrefix("v").removePrefix("V")
        val core = clean.substringBefore('-').substringBefore('+')
        val parts = core.split('.').mapNotNull { it.toIntOrNull() }
        return if (parts.isEmpty() || parts.size != core.split('.').size) emptyList() else parts
    }

    fun compareVersions(left: String, right: String): Int {
        val a = versionParts(left)
        val b = versionParts(right)
        if (a.isEmpty() || b.isEmpty()) return 0
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    fun isNewer(latest: String, current: String): Boolean =
        versionParts(latest).isNotEmpty() && versionParts(current).isNotEmpty() &&
            compareVersions(latest, current) > 0

    private fun fetch(url: String): Pair<Int, String> {
        val request = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Lobbycard/${BuildConfig.VERSION_NAME}")
            .build()
        http.newCall(request).execute().use { response ->
            val source = response.body?.source()
            val body = if (source != null && !source.request(512L * 1024)) {
                source.readByteArray().decodeToString()
            } else ""
            return response.code to body
        }
    }

    internal fun release(body: JSONObject, current: String): UpdateCheck {
        val tag = body.optString("tag_name")
        val unavailable = UpdateCheck(current, error = "unavailable")
        if (body.optBoolean("draft") || body.optBoolean("prerelease") ||
            !tag.matches(Regex("v[0-9]{1,8}\\.[0-9]{1,8}\\.[0-9]{1,8}"))) return unavailable
        val version = tag.drop(1)
        if (!isNewer(version, current)) return UpdateCheck(current, version)
        val assets = body.optJSONArray("assets") ?: return unavailable
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val apk = UpdateApk(version, asset.optLong("size"), asset.optString("digest"))
            if (asset.optString("name") == apk.name && asset.optString("browser_download_url") == apk.url &&
                asset.optString("state") == "uploaded" && apk.size in 1..64L * 1024 * 1024 &&
                apk.digest.matches(Regex("sha256:[0-9a-f]{64}")))
                return UpdateCheck(current, version, available = true, apk = apk)
        }
        return unavailable
    }

    fun check(current: String = BuildConfig.VERSION_NAME): UpdateCheck {
        return try {
            val (status, body) = fetch("$api/releases/latest")
            when (status) {
                200 -> release(JSONObject(body), current)
                403, 429 -> throw IOException("rate limited")
                404 -> throw IOException("unavailable")
                else -> throw IOException("offline")
            }
        } catch (error: Exception) {
            UpdateCheck(current, error = when (error.message) {
                "unavailable" -> "unavailable"
                "rate limited" -> "rate limited"
                else -> "offline"
            })
        }
    }

    /** Run a check off the UI and render thread; persist the result for the lobby banner. */
    fun refresh(c: Context, onMain: ((UpdateCheck) -> Unit)? = null) {
        val app = c.applicationContext
        executor.execute {
            val result = check()
            runCatching { store(app, result) }
            if (onMain != null) Handler(Looper.getMainLooper()).post { onMain(result) }
        }
    }

    fun store(c: Context, result: UpdateCheck) {
        val editor = Wallpapers.prefs(c).edit()
            .putString(prefError, result.error)
            .putLong(prefChecked, System.currentTimeMillis())
        if (result.latest != null) editor.putString(prefLatest, result.latest) else editor.remove(prefLatest)
        editor.apply()
    }

    fun isPref(key: String?) = key == prefLatest || key == prefError || key == prefChecked

    fun latest(c: Context): String? =
        Wallpapers.prefs(c).getString(prefLatest, null)?.takeIf { it.isNotBlank() }

    fun lastError(c: Context): String? =
        Wallpapers.prefs(c).getString(prefError, null)?.takeIf { it.isNotBlank() }

    fun checkedAt(c: Context): Long = Wallpapers.prefs(c).getLong(prefChecked, 0L)

    fun isStale(c: Context, maxAgeMs: Long = 12 * 3600_000L): Boolean {
        val at = checkedAt(c)
        return at == 0L || System.currentTimeMillis() - at > maxAgeMs
    }

    fun updateAvailable(c: Context): String? =
        latest(c)?.takeIf { isNewer(it, BuildConfig.VERSION_NAME) }

    fun statusLine(result: UpdateCheck): String = when {
        result.available && result.latest != null ->
            "Version ${result.current} · Update v${result.latest} available"
        result.latest != null -> "Version ${result.current} · Up to date"
        result.error == "unavailable" -> "Version ${result.current} · Update check unavailable"
        result.error == "rate limited" -> "Version ${result.current} · Update check rate limited"
        else -> "Version ${result.current} · Couldn’t check for updates"
    }
}
