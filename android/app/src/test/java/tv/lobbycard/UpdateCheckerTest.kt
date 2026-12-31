package tv.lobbycard

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class UpdateCheckerTest {
    @Test fun downloadRejectsModifiedShortAndOversizedPayloads() {
        val apk = UpdateApk("1.0.0", 3,
            "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        val out = java.io.ByteArrayOutputStream()
        ApkUpdate.copy(apk, "abc".byteInputStream(), out) { assertEquals(100, it) }
        assertEquals("abc", out.toString())
        for (bad in listOf("abd", "ab", "abcd")) {
            assertThrows(IllegalArgumentException::class.java) {
                ApkUpdate.copy(apk, bad.byteInputStream(), out) {}
            }
        }
    }

    @Test fun onlyNewStableOfficialApksWithDigestsAreOffered() {
        val apk = UpdateApk("0.9.3", 3000000, "sha256:" + "a".repeat(64))
        val asset = JSONObject().put("name", apk.name).put("browser_download_url", apk.url)
            .put("size", apk.size).put("state", "uploaded").put("digest", apk.digest)
        val release = JSONObject().put("tag_name", "v0.9.3").append("assets", asset)
        fun offered() = UpdateChecker.release(release, "0.9.2").apk
        assertEquals(apk, offered())
        assertFalse(UpdateChecker.release(release, "0.9.3").available)
        assertFalse(UpdateChecker.release(release, "1.0.0").available)
        for (flag in listOf("draft", "prerelease")) {
            release.put(flag, true)
            assertNull(offered())
            release.put(flag, false)
        }
        for ((field, invalid) in listOf("name" to "other.apk", "digest" to "sha256:bad",
            "size" to Long.MAX_VALUE, "browser_download_url" to "https://example.org/${apk.name}")) {
            val original = asset.get(field)
            asset.put(field, invalid)
            assertNull(offered())
            asset.put(field, original)
        }
        release.remove("assets")
        assertNull(offered())
    }

    @Test fun multipleReleaseAssetsUseTheUniversalUpdate() {
        val apk = UpdateApk("1.7.2", 4500000, "sha256:" + "c".repeat(64))
        val release = JSONObject().put("tag_name", "v1.7.2")
        for (suffix in listOf("-arm64-v8a", "-armeabi-v7a", "-x86", "-x86_64", "")) {
            val name = "lobbycard-1.7.2$suffix.apk"
            release.append("assets", JSONObject().put("name", name)
                .put("browser_download_url", apk.url.replace(apk.name, name))
                .put("size", apk.size).put("state", "uploaded").put("digest", apk.digest))
        }
        assertEquals(apk, UpdateChecker.release(release, "1.7.1").apk)
        assertFalse(UpdateChecker.release(release, "1.7.2").available)
    }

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
