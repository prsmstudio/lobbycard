package tv.lobbycard

import android.content.Context
import android.content.ContextWrapper
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.net.Uri
import android.os.IBinder
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import tv.projectivy.plugin.wallpaperprovider.api.Event
import tv.projectivy.plugin.wallpaperprovider.api.IWallpaperProviderService
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class FocusPlaybackDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val context = object : ContextWrapper(app) {
        override fun getSharedPreferences(name: String, mode: Int) =
            app.getSharedPreferences("focus-test-$name", mode)
        override fun getCacheDir() = File(app.cacheDir, "focus-test")
        override fun getFilesDir() = File(app.filesDir, "focus-test")
    }

    private fun program(name: String) = Event.ProgramCardFocused(title = name, type = 0)
    private fun image(file: File) {
        val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        bitmap.recycle()
    }

    @Test fun wallpaperServiceServesCachedFocusThroughItsProvider() {
        val connected = CountDownLatch(1)
        lateinit var api: IWallpaperProviderService
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                api = IWallpaperProviderService.Stub.asInterface(service)
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        val prefs = Wallpapers.prefs(app)
        val before = prefs.all[FocusPlayback.PREF] as? Boolean
        val previousDelay = prefs.all[FocusPlayback.DELAY_PREF] as? Int
        val title = "Device test ${java.util.UUID.randomUUID()}"
        val request = FocusRequest.load(app, requireNotNull(FocusedTitle.parse(title, 0)))
        val file = File(FocusPlayback.folder(app).apply { mkdirs() }, request.filename)
        val metadata = File(file.parentFile, "${file.nameWithoutExtension}.tmdb")
        assertTrue(app.bindService(Intent(app, WallpaperService::class.java), connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue(connected.await(5, TimeUnit.SECONDS))
            image(file)
            metadata.writeText("movie/42")
            prefs.edit().putBoolean(FocusPlayback.PREF, true).putInt(FocusPlayback.DELAY_PREF, 300).apply()
            val result = api.getWallpapers(program(title)).single()
            val uri = Uri.parse(result.uri)
            assertEquals("/focus/${file.name}", uri.path)
            assertEquals("TMDB", result.author)
            assertEquals("https://www.themoviedb.org/movie/42", result.source)
            val data = app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            assertArrayEquals(file.readBytes(), data)
            prefs.edit().putBoolean(FocusPlayback.PREF, false).apply()
            assertTrue(api.getWallpapers(program(title)).isEmpty())
            assertThrows(java.io.FileNotFoundException::class.java) {
                app.contentResolver.openInputStream(uri)?.close()
            }
        } finally {
            app.unbindService(connection)
            FocusPlayback.shared.reset()
            file.delete()
            metadata.delete()
            if (previousDelay == null) prefs.edit().remove(FocusPlayback.DELAY_PREF).apply()
            else prefs.edit().putInt(FocusPlayback.DELAY_PREF, previousDelay).apply()
            if (before == null) prefs.edit().remove(FocusPlayback.PREF).apply()
            else prefs.edit().putBoolean(FocusPlayback.PREF, before).apply()
        }
    }

    @Test fun rotationAttributionUsesTheTitlePageForBothStorageModes() {
        val prefs = Wallpapers.prefs(context)
        val dir = Wallpapers.folder(context).apply { mkdirs() }
        val card = CachedCard("fixture.jpg", "A show", "tv/42/backdrop.jpg", null)
        val local = File(dir, card.file)
        try {
            image(local)
            prefs.edit().clear().putString("file", card.file).putString("title", card.title)
                .putString("sourceId", card.id).apply()
            val downloaded = Wallpapers.rotation(context).single()
            assertEquals("TMDB", downloaded.author)
            assertEquals("https://www.themoviedb.org/tv/42", downloaded.source)
            assertEquals(card.title, downloaded.title)

            val batch = PlaybackBatch("localhost:5000", Theme.COLOR, Resolution.HD,
                listOf(PlaybackImage(card, "http://localhost:5000/image/fixture.jpg")))
            prefs.edit().putString(ServerPlayback.MANIFEST, batch.json()).apply()
            val streamed = Wallpapers.rotation(context).single()
            assertEquals(downloaded.copy(uri = "content://${context.packageName}.wallpapers/stream/${card.file}"), streamed)

            val legacy = tmdbWallpaper(downloaded.uri, "A & B", null)
            assertEquals("https://www.themoviedb.org/search?query=A%20%26%20B", legacy.source)
        } finally {
            prefs.edit().clear().apply()
            local.delete()
        }
    }

    /** Optional real TvProvider fixture: a shell-owned row with First…Fourth in descending weight. */
    @Test fun channelPreparationYieldsToFocusAndResumesWithoutPublishing() {
        val id = InstrumentationRegistry.getArguments().getString("fixtureChannel")
        org.junit.Assume.assumeTrue(id != null && android.os.Build.VERSION.SDK_INT >= 26)
        val options = ChannelOptions(setOf("com.android.shell/$id"), 3)
        val prefs = Wallpapers.prefs(context)
        options.save(prefs.edit().clear().putBoolean(FocusPlayback.PREF, true)).apply()
        val dir = FocusPlayback.folder(context)
        dir.deleteRecursively()
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val ready = CountDownLatch(4)
        val renders = mutableListOf<String>()
        val notified = java.util.concurrent.LinkedBlockingQueue<Unit>()
        val player = FocusPlayback({ request, _, file, current ->
            if (started.count > 0) {
                started.countDown()
                resume.await(4, TimeUnit.SECONDS)
            }
            if (current()) {
                renders.add(request.title.name)
                image(file)
                ready.countDown()
                true
            } else false
        }, { notified.add(Unit) })
        try {
            assertTrue(FocusChannels.allowed(context))
            assertEquals(options, ChannelOptions.load(prefs))
            player.refreshChannels(context)
            assertTrue(started.await(4, TimeUnit.SECONDS))
            player.request(context, program("Outside"))
            resume.countDown()
            assertTrue(ready.await(6, TimeUnit.SECONDS))
            Wallpapers.worker.submit {}.get(4, TimeUnit.SECONDS)
            assertEquals(listOf("Outside", "Second", "Third", "First"), renders)
            assertEquals(1, notified.size)
            notified.remove()
            assertEquals("Outside", player.request(context, Event.TimeElapsed)?.single()?.title)
            for (title in listOf("First", "Second", "Third")) {
                val hit = requireNotNull(player.request(context, program(title))).single()
                assertEquals(title, hit.title)
                assertTrue(File(dir, hit.uri.substringAfterLast('/')).isFile)
            }
            assertTrue(notified.isEmpty())
            assertEquals(4, dir.listFiles()?.size)
            assertTrue(Wallpapers.playableCards(context).isEmpty())
        } finally {
            resume.countDown()
            prefs.edit().clear().apply()
            player.reset()
            player.refreshChannels(context, force = true)
            Wallpapers.worker.submit {}.get(4, TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }

    @Test fun cachedCardsWaitForFocusToSettleBetweenTwoPresses() {
        val prefs = Wallpapers.prefs(context)
        prefs.edit().clear().putBoolean(FocusPlayback.PREF, true).apply()
        val dir = FocusPlayback.folder(context).apply { mkdirs() }
        val player = FocusPlayback({ _, _, _, _ -> error("Unexpected render") }, { error("Unexpected broadcast") })
        val caller = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            for (name in listOf("Between", "Last")) {
                val request = FocusRequest.load(context, requireNotNull(FocusedTitle.parse(name, 0)))
                image(File(dir, request.filename))
            }
            val started = CountDownLatch(1)
            val first = caller.submit<Boolean> {
                started.countDown()
                requireNotNull(player.request(context, program("Between"))).isEmpty()
            }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            assertThrows(java.util.concurrent.TimeoutException::class.java) { first.get(240, TimeUnit.MILLISECONDS) }
            val start = System.nanoTime()
            assertEquals("Last", player.request(context, program("Last"))?.single()?.title)
            assertTrue(first.get(2, TimeUnit.SECONDS))
            assertTrue(System.nanoTime() - start >= TimeUnit.MILLISECONDS.toNanos(300))
            assertEquals("Last", player.request(context, Event.TimeElapsed)?.single()?.title)
            assertEquals("Last", player.request(context, program("Last"))?.single()?.title)
            prefs.edit().putInt(FocusPlayback.DELAY_PREF, 0).apply()
            assertEquals("Between", player.request(context, program("Between"))?.single()?.title)
        } finally {
            caller.shutdownNow()
            player.reset()
            dir.deleteRecursively()
            prefs.edit().clear().apply()
        }
    }

    @Test fun fastMovesOnlyRenderLastProgramAndLeavingRestoresTheBatch() {
        val ready = java.util.concurrent.LinkedBlockingQueue<Unit>()
        val rendered = mutableListOf<String>()
        val player = FocusPlayback({ request, _, file, _ ->
            rendered.add(request.title.name)
            image(file)
            true
        }, { ready.add(Unit) })
        val prefs = Wallpapers.prefs(context)
        prefs.edit().clear().apply()
        val dir = FocusPlayback.folder(context)
        dir.deleteRecursively()
        try {
            assertEquals(emptyList<Any>(), player.request(context, program("Off")))
            assertNull(player.request(context, Event.TimeElapsed))
            prefs.edit().putBoolean(FocusPlayback.PREF, true).apply()
            val before = prefs.all
            player.request(context, program("Skipped"))
            player.request(context, program("Focus"))
            assertNotNull(ready.poll(4, TimeUnit.SECONDS))
            assertEquals(listOf("Focus"), rendered)
            val result = requireNotNull(player.request(context, Event.TimeElapsed)).single()
            assertEquals("Focus", result.title)
            assertTrue(result.uri.contains("/focus/"))
            assertEquals(before, prefs.all)
            assertTrue(Wallpapers.playableCards(context).isEmpty())
            assertNull(player.request(context, Event.CardFocused()))
            assertNull(player.request(context, Event.TimeElapsed))
            assertEquals(listOf(result), player.request(context, program("Focus")))
            assertTrue(ready.isEmpty())
            assertEquals(listOf(result), player.request(context, Event.TimeElapsed))
            assertEquals(listOf("Focus"), rendered)
            prefs.edit().putBoolean("familyOnly", true).apply()
            assertNull(player.request(context, Event.TimeElapsed))
            prefs.edit().putStringSet("excludedTitles", setOf("Focus")).apply()
            assertTrue(requireNotNull(player.request(context, program("Focus"))).isEmpty())
        } finally {
            player.reset()
            dir.deleteRecursively()
            prefs.edit().clear().apply()
        }
    }

    @Test fun departingDuringRenderCannotPublishTheOldImage() {
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val notified = CountDownLatch(1)
        val player = FocusPlayback({ _, _, file, _ ->
            started.countDown()
            resume.await(3, TimeUnit.SECONDS)
            image(file)
            true
        }, { notified.countDown() })
        val prefs = Wallpapers.prefs(context)
        prefs.edit().clear().putBoolean(FocusPlayback.PREF, true).apply()
        val dir = FocusPlayback.folder(context)
        dir.deleteRecursively()
        try {
            player.request(context, program("Old"))
            assertTrue(started.await(4, TimeUnit.SECONDS))
            player.request(context, Event.CardFocused())
            resume.countDown()
            Wallpapers.worker.submit {}.get(4, TimeUnit.SECONDS)
            assertEquals(1L, notified.count)
            assertTrue(dir.listFiles().isNullOrEmpty())
            assertNull(player.request(context, Event.TimeElapsed))
        } finally {
            resume.countDown()
            player.reset()
            dir.deleteRecursively()
            prefs.edit().clear().apply()
        }
    }

    @Test fun matchingBatchImageNeedsNoLookupOrSecondCopy() {
        val prefs = Wallpapers.prefs(context)
        val file = File(Wallpapers.folder(context).apply { mkdirs() }, "first.jpg")
        val player = FocusPlayback(notify = { error("Unexpected broadcast") })
        try {
            image(file)
            prefs.edit().clear().putBoolean(FocusPlayback.PREF, true).putString("title", "Sample")
                .putString("file", file.name).putString("sourceId", "movie/7")
                .putString("renderedLook", "").putString("theme", "COLOR").putString("resolution", "UHD").apply()
            val result = requireNotNull(player.request(context, program("Sample"))).single()
            assertEquals("content://${context.packageName}.wallpapers/first.jpg", result.uri)
            assertNull(player.request(context, Event.CardFocused()))
        } finally {
            player.reset()
            file.delete()
            prefs.edit().clear().apply()
        }
    }
}
