package tv.lobbycard

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** The renderer runs independently. Serialize incremental imports with local generation. */
internal object ServerSync {
    private const val JOB_ID = 1942
    private val scheduled = AtomicBoolean()
    private var failures = 0

    fun start(c: Context) {
        resume(c)
        val info = JobInfo.Builder(JOB_ID, ComponentName(c, RenderSyncService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()
        runCatching { c.getSystemService(JobScheduler::class.java).schedule(info) }
            .onFailure { Log.w("Lobbycard", "Background scheduling failed: ${it.javaClass.simpleName}") }
    }

    fun resume(context: Context, delay: Long = 0) {
        val c = context.applicationContext
        if (!Wallpapers.prefs(c).contains("serverJob") || !scheduled.compareAndSet(false, true)) return
        Wallpapers.worker.schedule({
            try {
                sync(c)
                failures = 0
            } catch (e: Exception) {
                failures++
                Log.w("Lobbycard", "Server sync retry: ${e.javaClass.simpleName}")
                Wallpapers.prefs(c).edit().putString("serverProgress", "Server sync delayed. Retrying…").apply()
            } finally {
                scheduled.set(false)
                if (failures < 10) resume(c, minOf(60L, 2L shl failures))
                else failures = 0
            }
        }, delay, TimeUnit.SECONDS)
    }

    private fun sync(c: Context) {
        val p = Wallpapers.prefs(c)
        val id = p.getString("serverJob", null) ?: return
        val address = p.getString("address", "")!!
        val theme = Theme.valueOf(p.getString("theme", "COLOR")!!)
        val job = Server(address, theme).job()
        if (job.optString("id") != id) {
            p.edit().remove("serverJob").putString("serverProgress", "Server job replaced. Cached titles kept.").apply()
            return
        }
        val rows = job.getJSONArray("ready")
        val ready = (0 until rows.length()).map { rows.getString(it) }.toSet()
        val state = job.getString("state")
        if (ready.size > p.getInt("serverReady", 0)) {
            Wallpapers.fetch(c, address, theme, Mode.SERVER, Source.valueOf(p.getString("source", "")!!),
                Resolution.valueOf(p.getString("resolution", "")!!), p.getInt("batch", 1),
                automatic = true, media = MediaFilter.valueOf(p.getString("sourceMedia", "")!!), ready = ready)
        }
        val count = "${ready.size}/${job.getInt("total")}"
        val message = when (state) {
            "running" -> "Rendering $count · You can leave Lobbycard."
            "complete" -> "Ready · $count wallpapers"
            "partial" -> "$count ready · Some titles were unavailable."
            "cancelled" -> "Cancelled · $count ready"
            else -> "Render $state · Cached wallpapers kept."
        }
        p.edit().putString("serverProgress", message).putInt("serverReady", ready.size).apply {
            if (state != "running") remove("serverJob")
        }.apply()
    }
}

/** Keep the import eligible when the activity closes; retry after process death. */
class RenderSyncService : JobService() {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    override fun onStartJob(params: JobParameters): Boolean {
        if (!Wallpapers.prefs(this).contains("serverJob")) return false
        ServerSync.resume(this)
        val deadline = android.os.SystemClock.elapsedRealtime() + 8 * 60_000L
        handler.postDelayed(object : Runnable {
            override fun run() {
                val pending = Wallpapers.prefs(this@RenderSyncService).contains("serverJob")
                if (!pending || android.os.SystemClock.elapsedRealtime() >= deadline)
                    jobFinished(params, pending)
                else handler.postDelayed(this, 3000)
            }
        }, 3000)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        handler.removeCallbacksAndMessages(null)
        return Wallpapers.prefs(this).contains("serverJob")
    }
}
