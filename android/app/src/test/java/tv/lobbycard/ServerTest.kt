package tv.lobbycard

import org.junit.Assert.*
import org.junit.Test

class ServerTest {
    @Test fun legacyCacheDefaultsTo4KAndResolutionChangesResetRotation() {
        val saved = mapOf("address" to "host", "theme" to "COLOR", "file" to "a.jpg", "title" to "A")
        assertEquals("", companionSlot(saved, "host", Theme.COLOR, "B", size = Resolution.UHD))
        assertNull(companionSlot(saved, "host", Theme.COLOR, "B", size = Resolution.HD))
        val hd = saved + ("resolution" to Resolution.HD.name)
        assertEquals("", companionSlot(hd, "host", Theme.COLOR, "B", size = Resolution.HD))
        assertNull(companionSlot(hd, "host", Theme.COLOR, "B", size = Resolution.UHD))
    }

    private val server = Server("localhost:5000", Theme.DARK)

    @Test fun themeAndAction() {
        assertEquals("http://localhost:5000/api/wallpaper/status?theme=DARK", server.endpoint.toString())
        val card = server.parse("""{"title":"Test","imageUrl":"http://localhost:5000/image/Test.jpg?theme=DARK","actionUrl":"jellyfin://items/123","certification":"PG"}""")
        assertEquals("jellyfin://items/123", card.action)
        assertEquals("PG", card.certification)
        assertEquals("DARK", card.image.queryParameter("theme"))
    }

    @Test fun familyFilterAndCertificationInStatus() {
        val family = Server("localhost:5000", Theme.DARK, true)
        assertEquals("http://localhost:5000/api/wallpaper/status?theme=DARK&family=1",
            family.endpoint.toString())
        assertEquals("", server.parse("""{"title":"Test","imageUrl":"/image/Test.jpg"}""").certification)
    }

    @Test fun renderRequestContainsOnlyTypedIdsAndFamilySetting() {
        val body = org.json.JSONObject(renderBody(listOf(TitleId(true, 42, "jellyfin://items/private"),
            TitleId(false, 42)), true, Theme.COLOR))
        assertEquals(3, body.length())
        assertEquals("COLOR", body.getString("theme"))
        assertTrue(body.getBoolean("family"))
        assertEquals("movie/42", body.getJSONArray("titles").getString(0))
        assertEquals("tv/42", body.getJSONArray("titles").getString(1))
        assertFalse(body.toString().contains("private"))
    }

    @Test fun batchKeepsBothMatchingCardsInTvOrder() {
        val rows = """{"cards":[{"path":"tv/42","title":"Series","imageUrl":"/image/s.jpg"},
            {"path":"movie/42","title":"Film","imageUrl":"/image/f.jpg"},
            {"path":"movie/13","title":"Other","imageUrl":"/image/o.jpg"}]}"""
        val film = TitleId(true, 42)
        val cards = server.parseBatch(rows, listOf(film, TitleId(false, 42), film))
        assertEquals(listOf("Film", "Series"), cards.map { it.second.title })
    }

    @Test fun rejectsOtherHosts() {
        assertThrows(IllegalArgumentException::class.java) {
            server.parse("""{"title":"Test","imageUrl":"http://other.invalid/image/Test.jpg"}""")
        }
    }

    @Test fun ignoresUnsupportedActions() {
        assertNull(server.parse("""{"title":"Test","imageUrl":"/image/Test.jpg","actionUrl":"intent://test"}""").action)
    }

    @Test fun acceptsOnlyJellyfinItemLinks() {
        assertEquals("abcd-1234", jellyfinItemId("jellyfin://items/abcd-1234"))
        for (link in listOf(null, "", "jellyfin://items/", "jellyfin://items/1?x=2",
                "jellyfin://items/../../file", "intent://items/1")) {
            assertNull(jellyfinItemId(link))
        }
    }

    @Test fun rotationKeepsDistinctTitlesWithinOneSource() {
        val saved = mapOf("address" to "host", "theme" to "COLOR", "file" to "a.jpg",
            "title" to "A", "previous_file" to "b.jpg", "previous_title" to "B")
        assertEquals("", companionSlot(saved, "host", Theme.COLOR, "C"))
        assertEquals("previous_", companionSlot(saved, "host", Theme.COLOR, "A"))
        assertNull(companionSlot(saved, "other", Theme.COLOR, "C"))
        assertNull(companionSlot(saved, "host", Theme.DARK, "C"))
        assertNull(companionSlot(saved, "host", Theme.COLOR, "C", Mode.STANDALONE))
        assertEquals("", companionSlot(saved + ("mode" to "STANDALONE"), "", Theme.COLOR, "C", Mode.STANDALONE))
    }
}
