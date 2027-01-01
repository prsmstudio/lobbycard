package tv.lobbycard

import org.junit.Assert.*
import org.junit.Test

class NewChangesTest {
    @Test fun playbackReleaseHasItsOwnModeIndicator() {
        for (version in listOf("1.7.0", "1.7.0-beta.1")) {
            assertEquals("1.7.0", NewChanges.notesVersion(version))
            assertTrue(NewChanges.unseenWhatsNew("1.6.1", version))
            assertTrue(NewChanges.unseenStorage(null, version))
            assertFalse(NewChanges.unseenStorage("1.7.0", version))
            assertFalse(NewChanges.unseenLibrary(null, version))
        }
        assertFalse(NewChanges.unseenStorage(null, "1.6.1"))
    }

    @Test fun libraryReleaseHasItsOwnReleaseNotesAndLibraryIndicator() {
        for (version in listOf("2.0.0", "2.0.0-beta.1")) {
            assertEquals("2.0.0", NewChanges.notesVersion(version))
            assertTrue(NewChanges.unseenWhatsNew("1.7.2", version))
            assertFalse(NewChanges.unseenWhatsNew("2.0.0", version))
            assertTrue(NewChanges.unseenLibrary(null, version))
            assertFalse(NewChanges.unseenLibrary("2.0.0", version))
            assertFalse(NewChanges.unseenStorage(null, version))
        }
        assertEquals("1.7.2", NewChanges.notesVersion("1.7.2"))
        assertFalse(NewChanges.unseenLibrary(null, "1.7.2"))
    }

    @Test fun customListsHaveTheirOwnReleaseNotesAndLibraryIndicator() {
        for (version in listOf("1.6.1", "1.6.1-beta.3")) {
            assertEquals("1.6.1", NewChanges.notesVersion(version))
            assertTrue(NewChanges.unseenWhatsNew("1.6.0", version))
            assertTrue(NewChanges.unseenLibrary(null, version))
            assertFalse(NewChanges.unseenLibrary("1.6.1", version))
        }
        assertFalse(NewChanges.unseenLibrary(null, "1.6.0"))
    }

    @Test fun focusReleaseShowsNewNotesAfterTheScreensaverRelease() {
        for (version in listOf("1.6.0", "1.6.0-beta.4")) {
            assertEquals("1.6.0", NewChanges.notesVersion(version))
            assertTrue(NewChanges.unseenWhatsNew("1.5.0", version))
            assertFalse(NewChanges.unseenWhatsNew("1.6.0", version))
            assertFalse(NewChanges.unseenAppearance("1.4.0", version))
        }
    }

    @Test fun screensaverReleaseRefreshesNotesWithoutRepeatingArtworkBadges() {
        for (version in listOf("1.5.0", "1.5.0-beta.3")) {
            assertEquals("1.5.0", NewChanges.notesVersion(version))
            assertTrue(NewChanges.unseenWhatsNew("1.4.0", version))
            assertFalse(NewChanges.unseenWhatsNew("1.5.0", version))
            assertFalse(NewChanges.unseenAppearance("1.4.0", version))
        }
    }

    @Test fun artworkReleaseShowsBothIndicatorsOnceAfterTheBadgePatch() {
        assertTrue(UpdateChecker.isNewer("1.4.0", "1.3.1"))
        for (version in listOf("1.4.0", "1.4.0-beta.1")) {
            assertEquals("1.4.0", NewChanges.notesVersion(version))
            assertTrue(NewChanges.unseenWhatsNew("1.3.0", version))
            assertTrue(NewChanges.unseenAppearance("1.3.0", version))
            assertFalse(NewChanges.unseenWhatsNew("1.4.0", version))
            assertFalse(NewChanges.unseenAppearance("1.4.0", version))
        }
    }

    @Test fun badgePatchKeepsFeatureNotesAndBothSeenStates() {
        val patch = "1.3.1"
        assertEquals("1.3.0", NewChanges.notesVersion(patch))
        assertTrue(NewChanges.unseenWhatsNew("1.2.2", patch))
        assertTrue(NewChanges.unseenAppearance(null, patch))
        assertFalse(NewChanges.unseenWhatsNew("1.3.0", patch))
        assertFalse(NewChanges.unseenAppearance("1.3.0", patch))
        assertTrue(UpdateChecker.isNewer(patch, "1.3.0"))
    }

    @Test fun betaBuildsUseTheirReleaseNotesAndBaseVersion() {
        assertEquals("1.2.1", NewChanges.notesVersion("1.2.1-beta.1"))
        assertEquals("1.2.2", NewChanges.notesVersion("1.2.2-beta.1"))
        assertEquals("1.2.2", NewChanges.notesVersion("1.2.2"))
        assertEquals("1.3.0", NewChanges.notesVersion("1.3.0-beta.1"))
        assertEquals("1.3.0", NewChanges.notesVersion("1.3.0"))
        assertEquals("1.3.0", NewChanges.baseVersion("1.3.0-beta.3"))
    }

    @Test fun whatsNewDotClearsOnceReleaseNotesAreSeen() {
        assertTrue(NewChanges.unseenWhatsNew(null, "1.3.0-beta.1"))
        assertTrue(NewChanges.unseenWhatsNew("1.2.2", "1.3.0-beta.1"))
        assertFalse(NewChanges.unseenWhatsNew("1.3.0", "1.3.0-beta.1"))
        assertFalse(NewChanges.unseenWhatsNew("1.2.1", "1.2.1-beta.1"))
        assertFalse(NewChanges.unseenWhatsNew("1.2.2", "1.2.2-beta.1"))
    }

    @Test fun appearanceDotOnlyShowsForTheCurrentReleaseUntilSeen() {
        assertTrue(NewChanges.appearanceHasNew("1.3.0-beta.1"))
        assertFalse(NewChanges.appearanceHasNew("1.2.2-beta.1"))
        assertFalse(NewChanges.appearanceHasNew("1.2.1-beta.1"))
        assertTrue(NewChanges.unseenAppearance(null, "1.3.0-beta.1"))
        assertTrue(NewChanges.unseenAppearance("1.2.2", "1.3.0-beta.1"))
        assertFalse(NewChanges.unseenAppearance("1.3.0", "1.3.0-beta.1"))
        assertFalse(NewChanges.unseenAppearance(null, "1.2.2-beta.1"))
    }
}
