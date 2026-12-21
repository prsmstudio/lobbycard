package tv.lobbycard

import org.junit.Assert.*
import org.junit.Test

class UpdateCheckerTest {
    @Test fun versionComparisonHandlesPrefixesAndMissingParts() {
        assertEquals(listOf(1, 2, 3), UpdateChecker.versionParts("v1.2.3-beta+4"))
        assertTrue(UpdateChecker.isNewer("1.2.4", "1.2.3"))
        assertTrue(UpdateChecker.isNewer("v2.0", "1.9.9"))
        assertFalse(UpdateChecker.isNewer("1.2.3", "v1.2.3"))
        assertFalse(UpdateChecker.isNewer("1.2", "1.2.0"))
        assertFalse(UpdateChecker.isNewer("dev", "1.2.3"))
        assertFalse(UpdateChecker.isNewer("1.2.3", "dev"))
    }

    @Test fun statusLineIncludesCurrentAndAvailableVersions() {
        assertEquals("Version 1.2.3 · Update v1.2.4 available",
            UpdateChecker.statusLine(UpdateCheck("1.2.3", latest = "1.2.4", available = true)))
        assertEquals("Version 1.2.3 · Up to date",
            UpdateChecker.statusLine(UpdateCheck("1.2.3", latest = "1.2.3", available = false)))
        assertEquals("Version 1.2.3 · Update check unavailable",
            UpdateChecker.statusLine(UpdateCheck("1.2.3", error = "unavailable")))
        assertEquals("Version 1.2.3 · Update check rate limited",
            UpdateChecker.statusLine(UpdateCheck("1.2.3", error = "rate limited")))
        assertEquals("Version 1.2.3 · Couldn’t check for updates",
            UpdateChecker.statusLine(UpdateCheck("1.2.3", error = "offline")))
    }
}
