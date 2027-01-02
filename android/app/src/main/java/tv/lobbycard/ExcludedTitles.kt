package tv.lobbycard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.UUID

/** Retains a small private copy of the exact wallpaper selected for exclusion. */
internal object ExcludedTitles {
    private const val PREF = "excludedTitles"
    private fun key(title: String) = UUID.nameUUIDFromBytes(title.encodeToByteArray()).toString()
    fun serverKey(title: String) = "excludedServer_${key(title)}"
    fun titles(c: Context) = Wallpapers.prefs(c).getStringSet(PREF, emptySet()).orEmpty().toSet()
    fun thumbnail(c: Context, title: String) = File(c.filesDir, "excluded/${key(title)}.jpg")

    fun retainArtwork(c: Context, title: String, image: File) {
        try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(image.path, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (options.outWidth / options.inSampleSize > 480 ||
                options.outHeight / options.inSampleSize > 270) options.inSampleSize *= 2
            val bitmap = BitmapFactory.decodeFile(image.path, options) ?: return
            try {
                val target = AtomicFile(thumbnail(c, title))
                val stream = target.startWrite()
                try {
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream))
                        throw IOException("Couldn’t encode the thumbnail.")
                    target.finishWrite(stream)
                } catch (e: Exception) {
                    target.failWrite(stream)
                    throw e
                }
            } finally {
                bitmap.recycle()
            }
        } catch (e: IOException) {
            Log.w("Lobbycard", "Could not retain excluded wallpaper thumbnail: ${e.javaClass.simpleName}")
        }
    }

    /** Call on the wallpaper worker so restoration cannot race an exclusion or generation. */
    fun restore(c: Context, title: String) {
        val prefs = Wallpapers.prefs(c)
        val excluded = titles(c)
        if (title !in excluded) return
        prefs.getString(serverKey(title), null)?.let { host ->
            Server(host, Theme.COLOR, token = ServerTokens.get(c, host)).restoreExcluded(title)
        }
        if (!prefs.edit().putStringSet(PREF, excluded - title).remove(serverKey(title)).commit())
            throw IOException("Couldn’t update the TV’s exclusion list.")
        AtomicFile(thumbnail(c, title)).delete()
        Wallpapers.notifyProvider(c)
    }
}
