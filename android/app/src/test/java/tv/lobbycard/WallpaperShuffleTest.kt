package tv.lobbycard

import org.junit.Assert.*
import org.junit.Test
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper
import kotlin.random.Random

class WallpaperShuffleTest {
    private fun wallpaper(file: String, source: String) = Wallpaper(file, source = source)
    private val first = wallpaper("a1", "a")
    private val second = wallpaper("a2", "a")
    private val third = wallpaper("b1", "b")
    private val fourth = wallpaper("b2", "b")

    @Test fun playsEachWallpaperBeforeRepeatingAndSpacesBackdropsOfTheSameTitle() {
        val player = WallpaperShuffle(Random(8))
        val pool = listOf(first, second, third, fourth, first)
        val sequence = List(12) { player.next(pool).single() }
        sequence.chunked(4).forEach { assertEquals(pool.toSet(), it.toSet()) }
        assertTrue(sequence.zipWithNext().all { (a, b) -> a.source != b.source })
    }

    @Test fun avoidsThePreviousStillAtTheCycleBoundaryEvenForOneTitle() {
        val player = WallpaperShuffle(Random(3))
        val pool = listOf(first, second)
        assertTrue(List(6) { player.next(pool).single() }.zipWithNext().all { (a, b) -> a != b })
    }

    @Test fun removesUnavailableWallpapersAndIncludesNewOnesInTheCurrentCycle() {
        val player = WallpaperShuffle(Random(3))
        assertEquals(listOf(first), player.next(listOf(first)))
        assertEquals(listOf(third), player.next(listOf(first, third)))
        assertEquals(listOf(fourth), player.next(listOf(first, fourth)))
        assertEquals(listOf(first), player.next(listOf(first)))
        assertTrue(player.next(emptyList()).isEmpty())
    }
}
