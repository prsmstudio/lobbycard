package tv.lobbycard

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class RendererDeviceTest {
    @Test fun renderOfflineWithBundledFontsAndMovieMetadata() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val renderer = Renderer(context)
        val film = filmDetails(true, JSONObject("""
            {"title":"Offline test","backdrop_path":"/sample.png","release_date":"2025-01-01",
             "overview":"A test of the bundled fonts and wallpaper renderer.","runtime":102}
        """), null)
        val bytes = ByteArrayOutputStream()
        val sample = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        sample.eraseColor(0xff366699.toInt())
        sample.compress(Bitmap.CompressFormat.PNG, 100, bytes)
        sample.recycle()
        val output = File.createTempFile("render", ".jpg", context.cacheDir)
        try {
            for (theme in Theme.entries) for (size in Resolution.entries) {
                renderer.render({ bytes.toByteArray() }, film, theme, output, size)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(output.path, bounds)
                assertEquals("image/jpeg", bounds.outMimeType)
                assertEquals(size.width, bounds.outWidth)
                assertEquals(size.height, bounds.outHeight)
                output.delete()
            }
        } finally {
            output.delete()
        }
    }
}
