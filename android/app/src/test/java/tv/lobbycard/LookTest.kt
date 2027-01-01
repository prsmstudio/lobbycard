package tv.lobbycard

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LookTest {
    @Test fun savedThemeIsSeparateFromTheRenderedBatch() {
        assertEquals(Theme.COLOR, Look.theme(emptyMap<String, String>()))
        assertEquals(Theme.DARK, Look.theme(mapOf("theme" to "DARK")))
        val edited = mapOf("theme" to "COLOR", "lookTheme" to "DARK")
        assertEquals(Theme.DARK, Look.theme(edited))
        assertEquals(Theme.COLOR, Look.theme(edited, useRendered = true))
    }

    @Test fun liquidGlassBendsTheRimAndKeepsTheCenter() {
        val pixels = IntArray(300 * 157) { if (it / 300 in 13..30) 0xffff0000.toInt() else 0xff505050.toInt() }
        for (radius in listOf(0f, 20f, 78f)) {
            val lens = refract(pixels, 300, 157, radius, 1f)
            val edge = lens[4 * 300 + 150]
            assertTrue((edge shr 16 and 255) > (edge and 255))
            assertEquals(pixels[78 * 300 + 150], lens[78 * 300 + 150])
            assertTrue(pixels.contentEquals(refract(pixels, 300, 157, radius, 0f)))
        }
    }

    @Test fun liquidGlassTintsAdaptsAndLightsFromOneSide() {
        fun luma(pixel: Int) = (.2126f * (pixel shr 16 and 255) +
            .7152f * (pixel shr 8 and 255) + .0722f * (pixel and 255)) / 255f
        val mid = IntArray(300 * 157) { 0xff808080.toInt() }
        val bright = liquidGlass(mid, 300, 157, 78f, 1f, false)
        val dark = liquidGlass(mid, 300, 157, 78f, 1f, true)
        assertTrue(bright.all { it ushr 24 == 255 })
        assertTrue(luma(bright[110 * 300 + 150]) > luma(mid[0]))
        assertTrue(luma(dark[110 * 300 + 150]) < luma(mid[0]))
        // Light from the upper left: front rim is brighter than the lower right.
        assertTrue(luma(bright[2 * 300 + 150]) > luma(bright[154 * 300 + 150]))
        // A bright backdrop receives less milky tint than a dark backdrop.
        val lightBackdrop = IntArray(300 * 157) { 0xffd0d0d0.toInt() }
        val darkBackdrop = IntArray(300 * 157) { 0xff202020.toInt() }
        val lifted = luma(liquidGlass(lightBackdrop, 300, 157, 78f, 1f, false)[110 * 300 + 150]) - luma(lightBackdrop[0])
        val liftedMore = luma(liquidGlass(darkBackdrop, 300, 157, 78f, 1f, false)[110 * 300 + 150]) - luma(darkBackdrop[0])
        assertTrue(lifted > 0f && liftedMore > lifted)
        // Zero strength is a pass-through and the material is deterministic.
        assertTrue(mid.contentEquals(liquidGlass(mid, 300, 157, 78f, 0f, false)))
        assertTrue(bright.contentEquals(liquidGlass(mid, 300, 157, 78f, 1f, false)))
    }

    @Test fun liquidGlassUsesOneSharedTintForTheWholeRow() {
        fun luma(pixel: Int) = (.2126f * (pixel shr 16 and 255) +
            .7152f * (pixel shr 8 and 255) + .0722f * (pixel and 255)) / 255f
        fun alpha(base: Int, out: Int) = (luma(out) - luma(base)) / (1f - luma(base))
        val light = IntArray(300 * 157) { 0xffd0d0d0.toInt() }
        val dark = IntArray(300 * 157) { 0xff202020.toInt() }
        val ambient = 0.6f
        val left = liquidGlass(dark, 300, 157, 78f, 1f, false, ambient)[110 * 300 + 150]
        val right = liquidGlass(light, 300, 157, 78f, 1f, false, ambient)[110 * 300 + 150]
        assertEquals(alpha(dark[0], left), alpha(light[0], right), 0.004f)
    }

    @Test fun boxStylesPreserveOldProfilesAndTravelToTheServer() {
        val old = Look.parse("""{"ratingSize":120}""")
        assertEquals(BoxStyle(), old.boxStyle)
        assertFalse(old.toJson().has("boxStyle"))
        assertEquals(BoxStyle(radius = 100, strength = 0), Look.parse(
            """{"boxStyle":{"radius":120,"strength":-1,"finish":"?","tint":"?"}}""").boxStyle)
        for (finish in BoxFinish.entries) {
            val look = old.copy(boxStyle = BoxStyle(finish, 75, 90, true))
            assertEquals(look, Look.parse(look.signature()))
            val request = JSONObject(renderBody(listOf(TitleId(true, 7)), false, Theme.DARK, look))
            assertEquals(look, Look.fromJson(request.getJSONObject("look")))
        }
    }

    @Test fun onlyBlackWordmarksAreWhitened() {
        val pixels = IntArray(100) { 0xff090909.toInt() }
        assertTrue(blackWordmark(pixels))
        pixels[0] = 0xffff0020.toInt()
        pixels[1] = 0xff0000dd.toInt()
        assertFalse(blackWordmark(pixels))
        assertFalse(blackWordmark(intArrayOf(0xff400000.toInt(), 0)))
        assertFalse(blackWordmark(intArrayOf(0)))
    }

    @Test fun orderedRowsAndSplitScoresSurviveRoundTrip() {
        val moved = Look.DEFAULT.move(true, "letterboxd", -1)
        assertEquals(listOf("letterboxd", "imdb", "rt"), moved.rows(true).take(3))
        assertEquals(moved, moved.move(true, "letterboxd", -1))
        assertEquals(moved, moved.move(true, "trakt", -1))
        val split = moved.setSplitRt(true, true).move(true, "rt_audience", -1)
        assertEquals(listOf("letterboxd", "imdb", "rt_audience", "rt_critics"), split.movieRatings)
        assertFalse("rt" in split.rows(true))
        assertEquals(moved, split.setSplitRt(true, false))
        val hidden = split.rank(true, "rt_critics", 0).rank(true, "rt_audience", 0)
        assertEquals(hidden, Look.parse(hidden.signature()))
        assertTrue("rt_critics" in hidden.rows(true))
        assertEquals(Look.DEFAULT.tvRatings, hidden.tvRatings)
    }

    @Test fun extendedRatingsAreOptionalAndNeverDuplicated() {
        val rows = JSONArray("""[{"source":"myanimelist","votes":12,"value":8.7},
            {"source":"rogerebert","value":4,"votes":null},{"source":"metacritic","votes":18,"value":94},
            {"source":"metacriticuser","value":9.4,"votes":213},{"source":"tomatoesaudience","value":85,"votes":8}]""")
        val badges = allRatingBadges(0.0, rows, JSONObject("""{"score":91,"score_average":93}"""))
        val keys = listOf("myanimelist", "rogerebert", "metacritic", "metacriticuser", "score", "score_average",
            "rt_critics", "rt_audience")
        val look = Look.DEFAULT.withRatings(true, keys)
        assertEquals(listOf("8.7", "4", "94", "9.1", "85%"),
            look.orderBadges(true, badges).map { it.value })
        val audience = Look.DEFAULT.orderBadges(true, badges).single()
        assertEquals("85%", audience.value)
        assertEquals("RT Audience", audience.label)
        assertEquals("rt-hot", audience.logo)
        assertTrue(look.orderBadges(true, allRatingBadges(0.0, null)).isEmpty())
        val items = JSONArray("""[{"media_type":"movie","id":1,"release_date":"2020-01-01",
            "original_language":"ja","genre_ids":[16],"backdrop_path":"/a.jpg"}]""")
        val today = java.time.LocalDate.parse("2026-12-27")
        assertTrue(mediaIds(items, today).isEmpty())
        assertEquals(1, mediaIds(items, today, includeAnime = true).size)
    }
    @Test fun zeroPercentWithVotesIsStillARating() {
        val rows = JSONArray("""[{"source":"tomatoes","votes":10,"value":0},
            {"source":"popcorn","votes":0,"value":0}]""")
        val badge = badgeList(true, 0.0, rows).single()
        assertEquals("0%", badge.value)
        assertEquals("rt-rotten", badge.logo)
    }

    @Test fun backupsFillGapsWithoutRepeatingOrDisplacingScores() {
        val raw = JSONArray("""[{"source":"imdb","value":8.1,"votes":80},
            {"source":"tomatoes","value":77,"votes":12,"fresh":1},{"source":"trakt","value":83,"votes":3}]""")
        val all = allRatingBadges(7.9, raw)
        val normal = Look(movieRatings = listOf("rt", "imdb"), tvRatings = listOf("imdb"))
        val fallback = normal.copy(ratingFallback = true, tvMinimum = 2, backups = listOf("imdb", "rt", "trakt", "tmdb"))
        assertEquals(fallback, Look.parse(fallback.signature()))
        assertEquals(listOf("77%", "8.1"), normal.orderBadges(true, all).map { it.value })
        assertEquals("rt-certified", normal.orderBadges(true, all).first().logo)
        assertEquals("RT Critics", normal.orderBadges(true, all).first().label)
        assertEquals(listOf("77%", "8.1", "83"), fallback.orderBadges(true, all).map { it.value })
        assertEquals(listOf("8.1", "77%"), fallback.setSplitRt(false, true).orderBadges(false, all).map { it.value })
        assertEquals(2, fallback.copy(movieMinimum = 1).orderBadges(true, all).size)
        assertEquals(2, fallback.copy(backups = emptyList()).orderBadges(true, all).size)
        assertEquals(listOf("8.1", "83", "7.9"), fallback.orderBadges(true,
            all.filter { !it.icon.startsWith("rt") }).map { it.value })
        assertTrue(fallback.orderBadges(true, emptyList()).isEmpty())
    }

    @Test fun artworkPresetPreservesCustomSettingsAndLegacyZeroGradient() {
        val legacy = Look.parse("""{"gradient":0}""")
        assertTrue(legacy.drawsGradient && legacy.drawsInformation)
        assertTrue(listOf("artworkOnly", "showInformation", "gradientEnabled").none { legacy.toJson().has(it) })
        for (info in listOf(true, false)) for (gradient in listOf(true, false)) {
            val custom = legacy.copy(showInformation = info, gradientEnabled = gradient)
            val preset = Look.parse(custom.copy(artworkOnly = true).signature())
            assertTrue(!preset.drawsInformation && !preset.drawsGradient)
            assertEquals(custom, preset.copy(artworkOnly = false))
            assertEquals(custom, Look.parse(custom.signature()))
        }
    }

    @Test fun gradientDarkensOnlyTheFadedPartOfTheArtwork() {
        assertEquals(1f, Look(gradient = 0).artworkLight(.6f))
        assertEquals(.6f, Look.DEFAULT.artworkLight(.6f))
        assertEquals(.2f, Look(gradient = 200).artworkLight(.6f), .001f)
        assertEquals(1f, Look(gradient = 200).artworkLight(1f))
    }

    @Test fun movingAndHidingOneProviderPreservesTheRest() {
        val first = Look.DEFAULT.rank(true, "letterboxd", 1)
        assertEquals(listOf("letterboxd", "imdb", "rt"), first.movieRatings)
        assertEquals(Look.DEFAULT.tvRatings, first.tvRatings)
        assertEquals(listOf("letterboxd", "rt"), first.rank(true, "imdb", 0).movieRatings)
        assertEquals(first, Look.parse(first.signature()))
        assertEquals(0.9, first.toJson().getDouble("backdropScale"), 0.0)
    }

    @Test fun savingSettingsDoesNotRelabelExistingWallpapers() {
        val sig = Look(grain = 22).signature()
        val data = mapOf("address" to "host", "theme" to "COLOR", "file" to "a.jpg", "title" to "A", "look" to sig)
        assertEquals(null, companionSlot(data, "host", Theme.COLOR, "B", lookSignature = sig))
        assertEquals("", companionSlot(data + ("renderedLook" to sig), "host", Theme.COLOR, "B", lookSignature = sig))
    }

    @Test fun lookSectionResetKeepsOtherSectionsIntact() {
        val custom = Look(
            grain = 20, artworkOnly = true, boxStyle = BoxStyle(finish = BoxFinish.GLASS),
            movieRatings = listOf("imdb", "rt_critics"), splitMovieRt = true,
            tvRatings = listOf("tmdb")
        )
        val defaults = Look.DEFAULT
        assertEquals(custom.copy(boxStyle = defaults.boxStyle), LookPage.BOXES.reset(custom))
        assertEquals(custom.copy(artworkOnly = defaults.artworkOnly), LookPage.BACKDROP.reset(custom))
        assertEquals(custom.copy(movieRatings = defaults.movieRatings, splitMovieRt = defaults.splitMovieRt),
            LookPage.MOVIES.reset(custom))
    }

    @Test fun availabilityAndStreamingResetOnlyTheirOwnFields() {
        val custom = Look(availability = Availability(region = "GB", dates = false,
            streaming = false, purchases = true, limit = 5))
        assertEquals(custom.copy(availability = custom.availability.copy(region = "", dates = true)),
            LookPage.RELEASE.reset(custom))
        assertEquals(custom.copy(availability = custom.availability.copy(streaming = true, purchases = false, limit = 3)),
            LookPage.STREAMING.reset(custom))
    }

    @Test fun defaultsKeepCurrentAppearance() {
        assertEquals(Look.DEFAULT, Look.parse(null))
        assertEquals("", Look.DEFAULT.signature())
        assertEquals(listOf("imdb", "letterboxd", "rt"), Look.DEFAULT.movieRatings)
        assertEquals(listOf("imdb", "tmdb", "rt", "trakt"), Look.DEFAULT.tvRatings)
        assertEquals(0.90f, Look.DEFAULT.backdropScale)
        assertEquals(14, Look.DEFAULT.grain)
        assertEquals(100, Look.DEFAULT.gradient)
    }

    @Test fun jsonNormalizesClampsAndSurvivesBadInput() {
        val parsed = Look.parse("""{"backdropScale":0.2,"grain":99,"gradient":-5,
            "ratings":{"movie":["letterboxd","imdb","letterboxd","bogus"],"tv":[]}}""")
        assertEquals(0.66f, parsed.backdropScale)
        assertEquals(25, parsed.grain)
        assertEquals(0, parsed.gradient)
        assertEquals(listOf("letterboxd", "imdb"), parsed.movieRatings)
        assertEquals(emptyList<String>(), parsed.tvRatings)
        assertEquals(Look.DEFAULT, Look.parse("{broken"))
        assertEquals(Look.DEFAULT, Look.parse("""{"backdropScale":"bad"}"""))
    }

    @Test fun ratingSizeAndLegacyPreferences() {
        val migrated = Look.parse("""{"ratingSize":150,"ratings":{"movie":["metacriticuser","score_average","score","metacritic"]}}""")
        assertEquals(130, migrated.ratingSize)
        assertEquals(listOf("score", "metacritic"), migrated.movieRatings)
        assertEquals(100, Look.parse("""{"grain":16}""").ratingSize)
        assertEquals(70, Look.normalize(Look(ratingSize = 10)).ratingSize)
        assertEquals(migrated, Look.parse(migrated.signature()))
    }

    @Test fun providerNameSettingsSurviveTogglingAndServerRequests() {
        val old = Look.parse("""{"ratingSize":120}""")
        assertTrue(old.ratingLabels)
        assertEquals(100, old.ratingLabelSize)
        val hidden = old.copy(ratingLabels = false, ratingLabelSize = 125)
        assertEquals(hidden, Look.parse(hidden.signature()))
        val body = JSONObject(renderBody(listOf(TitleId(true, 1)), false, Theme.COLOR, hidden))
        assertEquals(hidden, Look.fromJson(body.getJSONObject("look")))
        assertEquals(70, Look.normalize(old.copy(ratingLabelSize = 40)).ratingLabelSize)
        assertEquals(130, Look.normalize(old.copy(ratingLabelSize = 180)).ratingLabelSize)
        val score = allRatingBadges(0.0, null, JSONObject("""{"score":85}""")).single()
        assertEquals("MDBList", score.label)
        assertEquals("8.5", score.value)
    }

    @Test fun rtLogosUseIndependentScoreBands() {
        assertEquals("rt-rotten", rtLogo(59, null))
        assertEquals("rt-hot", rtLogo(null, 60))
        assertEquals("rt-fresh", rtLogo(89, null))
        assertEquals("rt-hot", rtLogo(null, 98))
        assertEquals("rt-fresh", rtLogo(91, null))
        assertEquals("rt-certified-stale", rtLogo(77, 59, certified = true))
        assertEquals("rt-fresh-verified", rtLogo(60, 88, verified = true))
        assertEquals("rt-stale", rtLogo(null, 59))
    }

    @Test fun mdblistAwardsRequireExplicitEvidence() {
        val rows = JSONArray("""[{"source":"tomatoes","value":77,"votes":422,"fresh":1},
            {"source":"popcorn","value":94,"votes":25000}]""")
        val awards = allRatingBadges(0.0, rows, verifiedHot = true)
        assertEquals(listOf("rt-certified-verified", "rt-certified", "rt-verified"), awards.map { it.logo })
        val tv = filmDetails(false, JSONObject(), rows, verifiedHot = true)
        assertEquals(listOf("rt-certified-hot", "rt-certified", "rt-hot"), tv.badges.map { it.logo })
    }

    @Test fun badgeOrderAndVisibilityFollowEachMediaType() {
        val badges = listOf(
            Badge("img-not-rating", "Other", "x"),
            Badge("imdb", "IMDB", "8.1"),
            Badge("letterboxd", "Letterboxd", "4.1"),
            Badge("tmdb", "TMDB", "8.0"),
            Badge("rt2", "Rotten Tomatoes", "70% - 45%"),
            Badge("trakt", "Trakt", "80"),
        )
        assertEquals(listOf("imdb", "letterboxd", "rt2", "img-not-rating"),
            Look.DEFAULT.orderBadges(true, badges).map { it.icon })
        assertEquals(listOf("imdb", "tmdb", "rt2", "trakt", "img-not-rating"),
            Look.DEFAULT.orderBadges(false, badges).map { it.icon })
        val custom = Look.DEFAULT.copy(
            movieRatings = listOf("letterboxd", "rt", "imdb"),
            tvRatings = listOf("trakt", "letterboxd"),
        )
        assertEquals(listOf("letterboxd", "rt2", "imdb", "img-not-rating"),
            custom.orderBadges(true, badges).map { it.icon })
        assertEquals(listOf("trakt", "letterboxd", "img-not-rating"),
            custom.orderBadges(false, badges).map { it.icon })
    }

    @Test fun movieTmdbFallbackOnlyAppliesToDefaultLook() {
        val tmdb = listOf(Badge("tmdb", "TMDB", "8.1"))
        assertEquals(listOf("tmdb"), Look.DEFAULT.orderBadges(true, tmdb).map { it.icon })
        assertEquals(tmdb, Look(grain = 20).orderBadges(true, tmdb))
        val off = Look.DEFAULT.copy(movieRatings = emptyList())
        assertTrue(off.orderBadges(true, tmdb).isEmpty())
    }

    @Test fun allRatingsAreAvailableAndServerRequestCarriesCustomLook() {
        val ratings = JSONArray("""[{"source":"trakt","votes":22,"value":82},
            {"source":"letterboxd","votes":12,"value":4.2}]""")
        assertEquals(listOf("letterboxd", "tmdb", "trakt"), allRatingBadges(8.0, ratings).map { it.icon })

        val defaultBody = JSONObject(renderBody(listOf(TitleId(true, 1)), false, Theme.COLOR))
        assertEquals(3, defaultBody.length())
        assertFalse(defaultBody.has("look"))
        val custom = Look.DEFAULT.copy(backdropScale = 0.75f, movieRatings = listOf("letterboxd", "imdb"))
        val body = JSONObject(renderBody(listOf(TitleId(true, 1)), false, Theme.COLOR, custom))
        assertEquals(0.75, body.getJSONObject("look").getDouble("backdropScale"), 0.0001)
        assertEquals("letterboxd", body.getJSONObject("look").getJSONObject("ratings")
            .getJSONArray("movie").getString(0))
        assertTrue(custom.signature().isNotEmpty())
    }
}
