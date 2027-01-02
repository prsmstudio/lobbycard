package tv.lobbycard

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import okhttp3.HttpUrl.Companion.toHttpUrl

class ServerPlaybackDeviceTest {
    @Test fun preloadsFourPreservesJpegBoundsCacheAndRotatesOffline() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(app.cacheDir, "on-demand-device-test").apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("on-demand-device-test", Context.MODE_PRIVATE)
            override fun sendBroadcast(intent: android.content.Intent?) = Unit
        }
        val jpeg = ByteArrayOutputStream().also { out ->
            val image = Bitmap.createBitmap(3840, 2160, Bitmap.Config.ARGB_8888)
            try { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, out)) }
            finally { image.recycle() }
        }.toByteArray()
        val socket = ServerSocket(0)
        val hits = AtomicInteger()
        val server = thread(isDaemon = true) {
            try {
                while (!socket.isClosed) socket.accept().use { client ->
                    val request = client.getInputStream().bufferedReader()
                    while (!request.readLine().isNullOrEmpty()) Unit
                    hits.incrementAndGet()
                    val out = client.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\nConnection: close\r\n\r\n".encodeToByteArray())
                    out.write(jpeg)
                    out.flush()
                }
            } catch (e: IOException) {
                if (!socket.isClosed) throw e
            }
        }
        val prefs = Wallpapers.prefs(context)
        val host = "http://127.0.0.1:${socket.localPort}"
        val rows = (1..12).map { id ->
            TitleId(true, id) to Card("Title $id", "$host/image/$id.jpg".toHttpUrl(), null, "PG")
        }
        val batch = PlaybackBatch.create(host, Theme.COLOR, Resolution.UHD, "first", rows)
        try {
            prefs.edit().clear().apply()
            assertEquals(ServerStorage.DOWNLOAD, ServerStorage.saved(null))
            ServerPlayback.publish(context, batch.copy(images = batch.images.take(1)), prefs.edit())
            ServerPlayback.publish(context, batch, prefs.edit())
            assertEquals(4, hits.get())
            assertEquals(12, Wallpapers.rotation(context).size)
            assertEquals(4, Wallpapers.playableCards(context).size)
            val fifth = batch.images[4].card.file
            assertArrayEquals(jpeg, ServerPlayback.resolve(context, fifth)?.readBytes())
            assertArrayEquals(jpeg, ServerPlayback.resolve(context, fifth)?.readBytes())
            assertEquals(5, hits.get())

            for (entry in batch.images.subList(5, 11))
                assertNotNull(ServerPlayback.resolve(context, entry.card.file))
            assertEquals(11, hits.get())
            assertEquals(8, Wallpapers.playableCards(context).size)
            val cached = Wallpapers.playableCards(context).first()
            socket.close()
            val replacement = PlaybackBatch.create(host, Theme.DARK, Resolution.UHD, "second", rows)
            assertTrue(runCatching { ServerPlayback.publish(context, replacement, prefs.edit()) }.isFailure)
            assertEquals(batch, ServerPlayback.current(context))
            assertNull(ServerPlayback.resolve(context, batch.images.last().card.file))
            assertEquals(8, Wallpapers.rotation(context).size)
            assertArrayEquals(jpeg, ServerPlayback.resolve(context, cached.file)?.readBytes())
            Wallpapers.exclude(context, cached.file, cached.title)
            assertNull(ServerPlayback.resolve(context, cached.file))
            assertEquals(7, Wallpapers.rotation(context).size)
            val thumbnail = ExcludedTitles.thumbnail(context, cached.title)
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(thumbnail.path, options)
            assertEquals(480, options.outWidth)
            assertEquals(270, options.outHeight)
            ExcludedTitles.restore(context, cached.title)
            assertFalse(thumbnail.exists())
            assertFalse(cached.title in ExcludedTitles.titles(context))
            assertFalse(ServerPlayback.file(context, cached.file).exists())
            assertFalse(ServerPlayback.current(context)!!.images.any { it.card.title == cached.title })
        } finally {
            socket.close()
            server.join(1000)
            prefs.edit().clear().apply()
            ServerPlayback.clearFiles(context)
            root.deleteRecursively()
        }
    }
}
