package tv.lobbycard

import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper
import kotlin.random.Random

/** Projectivy chooses from the returned list, so give its timer one wallpaper per turn. */
internal class WallpaperShuffle(private val random: Random = Random.Default) {
    private val played = mutableSetOf<String>()
    private var previous: Wallpaper? = null

    @Synchronized fun next(wallpapers: List<Wallpaper>): List<Wallpaper> {
        val byUri = wallpapers.associateBy { it.uri }
        played.retainAll(byUri.keys)
        if (byUri.isEmpty()) return emptyList()
        if (byUri.keys.all(played::contains)) played.clear()
        val remaining = byUri.values.filterNot { it.uri in played }
        val old = previous
        val candidates = if (old == null) remaining else {
            remaining.filter { title(it) != title(old) }.ifEmpty {
                remaining.filter { it.uri != old.uri }.ifEmpty { remaining }
            }
        }
        val counts = remaining.groupingBy(::title).eachCount()
        // Use a title with more stills while others are available to space them apart.
        val next = candidates.shuffled(random).maxBy { counts.getValue(title(it)) }
        played.add(next.uri)
        previous = next
        return listOf(next)
    }

    private fun title(wallpaper: Wallpaper) = wallpaper.source ?: wallpaper.title ?: wallpaper.uri
}
