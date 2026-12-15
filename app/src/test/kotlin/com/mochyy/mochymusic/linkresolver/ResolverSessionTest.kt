package com.mochyy.mochymusic.linkresolver

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

private const val SOURCE = "https://music.youtube.com/watch?v=abc"

private fun link(platform: StreamingPlatform, resolver: String, exact: Boolean = true) =
    ResolvedLink(platform, "https://example.com/${platform.id}", "Title", "Artist", exact, null, resolver)

private class FakeResolver(
    override val name: String,
    private val onResolve: suspend (StreamingPlatform) -> ResolvedLink = { link(it, name) },
) : LinkResolver {
    var calls = 0
    override suspend fun resolve(sourceUrl: String, target: StreamingPlatform): ResolvedLink {
        calls++
        return onResolve(target)
    }
}

private fun failing(kind: ResolveException.Kind): suspend (StreamingPlatform) -> ResolvedLink =
    { throw ResolveException(kind, kind.name) }

class ResolverSessionTest {
    @Test
    fun firstResolverWinsAndSecondIsNeverCalled() = runBlocking {
        val first = FakeResolver("first")
        val second = FakeResolver("second")
        val result = ResolverSession(listOf(first, second), SOURCE).resolve(StreamingPlatform.SPOTIFY)
        assertEquals("first", result.resolver)
        assertEquals(1, first.calls)
        assertEquals(0, second.calls)
    }

    @Test
    fun fallsBackWhenFirstFails() = runBlocking {
        for (kind in ResolveException.Kind.values()) {
            val session = ResolverSession(listOf(FakeResolver("first", failing(kind)), FakeResolver("second")), SOURCE)
            assertEquals("second", session.resolve(StreamingPlatform.TIDAL).resolver)
        }
    }

    @Test
    fun fallsBackWhenFirstThrowsUnexpectedly() = runBlocking {
        val first = FakeResolver("first", { throw IllegalStateException("boom") })
        val result = ResolverSession(listOf(first, FakeResolver("second")), SOURCE).resolve(StreamingPlatform.DEEZER)
        assertEquals("second", result.resolver)
    }

    @Test
    fun timeoutFallsBackAndResolverIsSkippedAfterwards() = runBlocking {
        val slow = FakeResolver("slow", { delay(5_000); link(it, "slow") })
        val session = ResolverSession(listOf(slow, FakeResolver("second")), SOURCE, timeoutMs = 50)
        assertEquals("second", session.resolve(StreamingPlatform.SPOTIFY).resolver)
        assertEquals("second", session.resolve(StreamingPlatform.TIDAL).resolver)
        assertEquals(2, slow.calls)
    }

    @Test
    fun nativeTimeoutSettingAlsoBoundsNativeWhenNoFallbackIsConfigured() = runBlocking {
        val native = FakeResolver("native", { delay(500); link(it, "native") })
        val session = ResolverSession(listOf(native), SOURCE, timeoutMs = 2_000, fallbackDelayMs = 40)
        try {
            session.resolve(StreamingPlatform.SPOTIFY)
            fail("expected Native timeout")
        } catch (e: ResolveFailure) {
            assertEquals(ResolveException.Kind.TIMEOUT, e.attempts.single().kind)
        }
        assertEquals(1, native.calls)
    }

    @Test
    fun nativeTimeoutIsAppliedBeforeFallbackStarts() = runBlocking {
        var fallbackCalled = false
        val native = FakeResolver("native", { delay(500); link(it, "native") })
        val fallback = FakeResolver("kurl", { fallbackCalled = true; link(it, "kurl") })
        val result = ResolverSession(listOf(native, fallback), SOURCE, timeoutMs = 2_000, fallbackDelayMs = 40)
            .resolve(StreamingPlatform.TIDAL)
        assertEquals("kurl", result.resolver)
        assertTrue(fallbackCalled)
        assertEquals(1, native.calls)
        assertEquals(1, fallback.calls)
    }

    @Test
    fun nativeExactResultPreventsKurlFromBeingCalled() = runBlocking {
        val native = FakeResolver("native")
        val fallback = FakeResolver("kurl")
        val result = ResolverSession(listOf(native, fallback), SOURCE, fallbackDelayMs = 500)
            .resolve(StreamingPlatform.SPOTIFY)
        assertEquals("native", result.resolver)
        assertEquals(0, fallback.calls)
    }

    @Test
    fun notFoundOnlySkipsThatPlatform() = runBlocking {
        val first = FakeResolver("first", {
            if (it == StreamingPlatform.BEATPORT) throw ResolveException(ResolveException.Kind.NOT_FOUND, "no") else link(it, "first")
        })
        val session = ResolverSession(listOf(first, FakeResolver("second")), SOURCE)
        assertEquals("second", session.resolve(StreamingPlatform.BEATPORT).resolver)
        assertEquals("first", session.resolve(StreamingPlatform.SPOTIFY).resolver)
    }

    @Test
    fun failedResolverIsNotRetriedAndKnownAnswersAreReused() = runBlocking {
        val first = FakeResolver("first", failing(ResolveException.Kind.NETWORK))
        val second = FakeResolver("second")
        val session = ResolverSession(listOf(first, second), SOURCE)
        session.resolve(StreamingPlatform.SPOTIFY)
        session.resolve(StreamingPlatform.SPOTIFY)
        session.resolve(StreamingPlatform.TIDAL)
        assertEquals(2, first.calls)
        assertEquals(2, second.calls)
    }

    @Test
    fun allFailingGivesAFailureListingEveryResolver() = runBlocking {
        val session = ResolverSession(
            listOf(FakeResolver("a", failing(ResolveException.Kind.HTTP)), FakeResolver("b", failing(ResolveException.Kind.TIMEOUT))),
            SOURCE,
        )
        try {
            session.resolve(StreamingPlatform.SPOTIFY)
            fail("expected ResolveFailure")
        } catch (e: ResolveFailure) {
            assertEquals(listOf("a", "b"), e.attempts.map { it.resolver })
        }
    }

    @Test
    fun noResolversGivesEmptyFailure() = runBlocking {
        try {
            ResolverSession(emptyList(), SOURCE).resolve(StreamingPlatform.SPOTIFY)
            fail("expected ResolveFailure")
        } catch (e: ResolveFailure) {
            assertTrue(e.attempts.isEmpty())
        }
    }

    @Test
    fun approximateResultIsNotReturnedByDefault() = runBlocking {
        val approx = FakeResolver("first", { link(it, "first", exact = false) })
        val notFound = FakeResolver("second", failing(ResolveException.Kind.NOT_FOUND))
        try {
            ResolverSession(listOf(approx, notFound), SOURCE).resolve(StreamingPlatform.AMAZON_MUSIC)
            fail("approximate results are disabled by default")
        } catch (e: ResolveFailure) {
            assertTrue(e.attempts.any { it.resolver == "Matching" })
        }
    }

    @Test
    fun approximateResultCanBeEnabled() = runBlocking {
        val approx = FakeResolver("first", { link(it, "first", exact = false) })
        val notFound = FakeResolver("second", failing(ResolveException.Kind.NOT_FOUND))
        val result = ResolverSession(listOf(approx, notFound), SOURCE, allowApproximateResults = true)
            .resolve(StreamingPlatform.AMAZON_MUSIC)
        assertEquals("first", result.resolver)
        assertFalse(result.exact)
    }

}

class ResolverConfigsTest {
    @Test
    fun blankAndCorruptStorageGiveDefaults() {
        for (stored in listOf("", "not json", "[]")) {
            assertEquals(listOf(ResolverConfigs.NATIVE_ID), ResolverConfigs.decode(stored).map { it.id })
            assertTrue(ResolverConfigs.decode(stored).first().enabled)
        }
    }

    @Test
    fun freshDefaultsContainOnlyEnabledNativeResolver() {
        assertEquals(listOf(ResolverConfigs.NATIVE_ID), ResolverConfigs.defaults().map { it.id })
        assertTrue(ResolverConfigs.defaults().single().enabled)
    }

    @Test
    fun nativeAlwaysRemainsEnabledAfterDecode() {
        val disabled = ResolverConfigs.defaults().single().copy(enabled = false)
        assertTrue(ResolverConfigs.decode(ResolverConfigs.encode(listOf(disabled))).single().enabled)
    }

    @Test
    fun orderAndEnabledFlagSurviveARoundTrip() {
        val custom = ResolverConfigs.custom("https://my.workers.dev")!!
        val reordered = listOf(custom, ResolverConfigs.defaults().first().copy(enabled = false))
        val decoded = ResolverConfigs.decode(ResolverConfigs.encode(reordered))
        assertEquals(listOf(ResolverConfigs.NATIVE_ID, custom.id), decoded.map { it.id })
        assertTrue(decoded[0].enabled)
    }

    @Test
    fun personalWorkerCanBeEnabledAndRemainsEnabledAfterSaving() {
        val worker = ResolverConfigs.custom("https://my.workers.dev")!!.copy(enabled = true)
        val decoded = ResolverConfigs.decode(ResolverConfigs.encode(ResolverConfigs.defaults() + worker))
        assertTrue(decoded.first().id == ResolverConfigs.NATIVE_ID)
        assertTrue(decoded.first().enabled)
        assertTrue(decoded.first { it.id == worker.id }.enabled)
    }

    @Test
    fun entriesWithBadEndpointsAreDropped() {
        val stored = """[{"id":"x","name":"x","endpoint":"http://insecure.example"},{"id":"kurl","name":"Kurl","endpoint":"https://worker.example","builtIn":true}]"""
        assertEquals(listOf(ResolverConfigs.NATIVE_ID, "custom-kurl"), ResolverConfigs.decode(stored).map { it.id })
    }

    @Test
    fun legacySharedPublicKurlEndpointIsNotRestored() {
        val stored = """[{"id":"kurl","name":"Kurl","endpoint":"https://kurl-api.fromlost.com","builtIn":true}]"""
        assertEquals(listOf(ResolverConfigs.NATIVE_ID), ResolverConfigs.decode(stored).map { it.id })
    }

    @Test
    fun customEndpointIsValidatedAndNormalized() {
        assertEquals("https://my.workers.dev", ResolverConfigs.custom("https://my.workers.dev/api/kurl/")?.endpoint)
        assertEquals("my.workers.dev", ResolverConfigs.custom("https://my.workers.dev")?.name)
        assertNull(ResolverConfigs.custom("http://insecure.example"))
        assertNull(ResolverConfigs.custom("javascript:alert(1)"))
        assertNull(ResolverConfigs.custom("https://"))
        assertNotNull(ResolverConfigs.custom("https://my.workers.dev"))
    }
}

class KurlResolverTest {
    private fun transport(code: Int, body: String, capture: (HttpRequest) -> Unit = {}) =
        HttpTransport { capture(it); HttpResponse(code, body) }

    private fun kurl(t: HttpTransport, verify: suspend (String, String, String?, String?, String?) -> Boolean = { _, _, _, _, _ -> false }) =
        KurlResolver("Kurl", "https://my.workers.dev", t, verify)

    @Test
    fun sendsExpectedRequestAndParsesSuccess() = runBlocking {
        var seen: HttpRequest? = null
        val body = """{"status":"success","data":{"title":"T","artist":"A","resolved_url":"https://open.spotify.com/track/1","via":"isrc"}}"""
        val result = kurl(transport(200, body) { seen = it }).resolve(SOURCE, StreamingPlatform.SPOTIFY)
        assertEquals("https://my.workers.dev/api/kurl", seen?.url)
        assertTrue(seen!!.body!!.contains("\"target_platform\":\"spotify\""))
        assertEquals("https://open.spotify.com/track/1", result.url)
        assertFalse(result.exact)
    }

    @Test
    fun kurlReportedLinkRequiresCompleteMatchingHint() = runBlocking {
        val body = """{"status":"success","data":{"title":"Song","artist":"Artist","resolved_url":"https://open.spotify.com/track/1","via":"isrc"}}"""
        val resolver = kurl(transport(200, body))
        val matching = resolver.resolve(SOURCE, StreamingPlatform.SPOTIFY, SourceHint("Song", listOf("Artist"), 210_000))
        assertTrue(matching.reported)
        assertFalse(matching.exact)

        val missingHint = resolver.resolve(SOURCE, StreamingPlatform.SPOTIFY, null)
        assertFalse(missingHint.reported)
        val missingArtist = resolver.resolve(SOURCE, StreamingPlatform.SPOTIFY, SourceHint("Song", emptyList(), 210_000))
        assertFalse(missingArtist.reported)
        val differentTrack = resolver.resolve(SOURCE, StreamingPlatform.SPOTIFY, SourceHint("Another Song", listOf("Artist"), 210_000))
        assertFalse(differentTrack.reported)
        val partialArtist = resolver.resolve(SOURCE, StreamingPlatform.SPOTIFY, SourceHint("Song", listOf("Artist", "Guest"), 210_000))
        assertFalse(partialArtist.reported)
    }

    @Test
    fun optionalAccessTokenIsSentAsBearerHeader() = runBlocking {
        var seen: HttpRequest? = null
        val body = """{"status":"success","data":{"resolved_url":"https://open.spotify.com/track/1","via":"search"}}"""
        KurlResolver("Kurl", "https://my.workers.dev", transport(200, body) { seen = it }, accessToken = "secret-token")
            .resolve(SOURCE, StreamingPlatform.SPOTIFY)
        assertEquals("Bearer secret-token", seen?.headers?.get("Authorization"))
    }

    @Test
    fun isrcClaimNeedsIndependentVerifierAndBearerTokenIsSent() = runBlocking {
        var seen: HttpRequest? = null
        val body = """{"status":"success","data":{"title":"T","artist":"A","resolved_url":"https://open.spotify.com/track/1","via":"isrc"}}"""
        val resolver = KurlResolver(
            "Kurl", "https://my.workers.dev", transport(200, body) { seen = it },
            verifyExternalMatch = { source, target, title, artist, via ->
                source == SOURCE && target == "https://open.spotify.com/track/1" && title == "T" && artist == "A" && via == "isrc"
            },
            accessToken = "secret-token",
        )
        val result = resolver.resolve(SOURCE, StreamingPlatform.SPOTIFY)
        assertTrue(result.exact)
        assertEquals("Bearer secret-token", seen?.headers?.get("Authorization"))
    }

    @Test
    fun searchViaIsNotExact() = runBlocking {
        val body = """{"status":"success","data":{"resolved_url":"https://music.amazon.com/search/x","via":"search"}}"""
        assertFalse(kurl(transport(200, body)).resolve(SOURCE, StreamingPlatform.AMAZON_MUSIC).exact)
    }

    @Test
    fun isrcClaimWithoutIndependentVerificationIsNotExact() = runBlocking {
        val body = """{"status":"success","data":{"title":"T","artist":"A","resolved_url":"https://open.spotify.com/track/1","via":"isrc"}}"""
        assertFalse(kurl(transport(200, body)).resolve(SOURCE, StreamingPlatform.SPOTIFY).exact)
    }

    @Test
    fun rejectsLinksForAnotherDestinationService() = runBlocking {
        val body = """{"status":"success","data":{"resolved_url":"https://music.apple.com/us/song/example/123","via":"isrc"}}"""
        try {
            kurl(transport(200, body)).resolve(SOURCE, StreamingPlatform.SPOTIFY)
            fail("a link for another platform must be rejected")
        } catch (e: ResolveException) {
            assertEquals(ResolveException.Kind.INVALID_RESPONSE, e.kind)
        }
    }

    @Test
    fun rejectsBadResponses() = runBlocking {
        val cases = mapOf(
            "garbage" to (200 to "<html>"),
            "no data" to (200 to """{"status":"success"}"""),
            "http scheme" to (200 to """{"status":"success","data":{"resolved_url":"http://x.com/a"}}"""),
            "intent scheme" to (200 to """{"status":"success","data":{"resolved_url":"intent://x"}}"""),
            "server error" to (500 to """{"status":"error"}"""),
            "not found" to (404 to """{"status":"error","message":"nope"}"""),
        )
        for ((label, c) in cases) {
            try {
                kurl(transport(c.first, c.second)).resolve(SOURCE, StreamingPlatform.SPOTIFY)
                fail("$label should have failed")
            } catch (_: ResolveException) {
            }
        }
    }

    @Test
    fun transportErrorsBecomeResolveExceptions() = runBlocking {
        try {
            kurl(HttpTransport { throw IOException("offline") }).resolve(SOURCE, StreamingPlatform.SPOTIFY)
            fail("expected failure")
        } catch (e: ResolveException) {
            assertEquals(ResolveException.Kind.NETWORK, e.kind)
        }
    }
}


class MochyNativeResolverTest {
    private fun transport(vararg responses: Pair<String, String>) = HttpTransport { request ->
        val match = responses.firstOrNull { (fragment, _) -> request.url.contains(fragment) }
            ?: throw IOException("Unexpected request: ${request.url}")
        HttpResponse(200, match.second)
    }

    @Test
    fun kurlVerificationRequiresMatchingSourceAndDestinationIsrc() = runBlocking {
        val http = transport(
            "/track/123" to """{"title":"Song","duration":210,"isrc":"USAAA2300001","artist":{"name":"Artist"}}""",
            "/track/456" to """{"title":"Song","duration":210,"isrc":"USAAA2300001","artist":{"name":"Artist"}}""",
        )
        val resolver = MochyNativeResolver(http)
        assertTrue(
            resolver.verifyExternalMatch(
                "https://www.deezer.com/track/123", "https://www.deezer.com/track/456",
                "Song", "Artist", "isrc",
            ),
        )
    }

    @Test
    fun kurlVerificationRejectsDifferentDestinationIsrc() = runBlocking {
        val http = transport(
            "/track/123" to """{"title":"Song","duration":210,"isrc":"USAAA2300001","artist":{"name":"Artist"}}""",
            "/track/456" to """{"title":"Song","duration":210,"isrc":"USAAA2300002","artist":{"name":"Artist"}}""",
        )
        val resolver = MochyNativeResolver(http)
        assertFalse(
            resolver.verifyExternalMatch(
                "https://www.deezer.com/track/123", "https://www.deezer.com/track/456",
                "Song", "Artist", "isrc",
            ),
        )
    }

    @Test
    fun resolvesDeezerSourceToAppleMusicOnlyWhenMetadataMatches() = runBlocking {
        val http = transport(
            "/track/123" to """{"title":"Harder Better Faster Stronger","duration":224,"isrc":"USFIU0500001","artist":{"name":"Daft Punk"}}""",
            "api.music.apple.com/v1/catalog/us/songs?filter" to """{"data":[{"id":"123","attributes":{"name":"Harder Better Faster Stronger","artistName":"Daft Punk","durationInMillis":224000,"isrc":"USFIU0500001","url":"https://music.apple.com/us/song/harder-better-faster-stronger/123"}}]}""",
        )
        val result = MochyNativeResolver(http, credentials = NativeResolverCredentials(appleMusicDeveloperToken = "test-token"))
            .resolve("https://www.deezer.com/track/123", StreamingPlatform.APPLE_MUSIC)
        assertTrue(result.exact)
        assertEquals("Mochy Native", result.resolver)
        assertEquals("https://music.apple.com/us/album/x/123", result.url)
    }

    @Test
    fun resolvesDeezerSourceToSpotifyByIsrcWithNativeCredentials() = runBlocking {
        val http = HttpTransport { request ->
            when {
                request.url.contains("api.deezer.com/track/123") -> HttpResponse(200, """{"title":"Harder Better Faster Stronger","duration":224,"isrc":"USFIU0500001","artist":{"name":"Daft Punk"}}""")
                request.url.contains("api.spotify.com/v1/search") -> HttpResponse(200, """{"tracks":{"items":[{"name":"Harder Better Faster Stronger","artists":[{"name":"Daft Punk"}],"duration_ms":224000,"external_ids":{"isrc":"USFIU0500001"},"external_urls":{"spotify":"https://open.spotify.com/track/spotify123"}}]}}""")
                else -> throw IOException("Unexpected request: ${request.url}")
            }
        }
        val resolver = MochyNativeResolver(http, credentials = NativeResolverCredentials(spotifyAccessToken = "test-token"))
        val result = resolver.resolve("https://www.deezer.com/track/123", StreamingPlatform.SPOTIFY)
        assertTrue(result.exact)
        assertEquals("isrc", result.via)
        assertEquals("https://open.spotify.com/track/spotify123", result.url)
    }

    @Test
    fun resolvesDeezerSourceToTidalByIsrcWithNativeCredentials() = runBlocking {
        val http = HttpTransport { request ->
            when {
                request.url.contains("api.deezer.com/track/123") -> HttpResponse(200, """{"title":"Harder Better Faster Stronger","duration":224,"isrc":"USFIU0500001","artist":{"name":"Daft Punk"}}""")
                request.url.contains("openapi.tidal.com/v2/tracks") -> HttpResponse(200, """{"data":[{"id":"55","attributes":{"name":"Harder Better Faster Stronger","duration":224,"isrc":"USFIU0500001"}}],"included":[{"type":"artists","attributes":{"name":"Daft Punk"}}]}""")
                else -> throw IOException("Unexpected request: ${request.url}")
            }
        }
        val resolver = MochyNativeResolver(http, credentials = NativeResolverCredentials(tidalAccessToken = "test-token"))
        val result = resolver.resolve("https://www.deezer.com/track/123", StreamingPlatform.TIDAL)
        assertTrue(result.exact)
        assertEquals("isrc", result.via)
        assertEquals("https://tidal.com/browse/track/55", result.url)
    }

    @Test
    fun resolvesDeezerSourceToSoundCloudByIsrcWithNativeCredentials() = runBlocking {
        val http = HttpTransport { request ->
            when {
                request.url.contains("api.deezer.com/track/123") -> HttpResponse(200, """{"title":"Harder Better Faster Stronger","duration":224,"isrc":"USFIU0500001","artist":{"name":"Daft Punk"}}""")
                request.url.contains("api.soundcloud.com/tracks") -> HttpResponse(200, """{"collection":[{"title":"Harder Better Faster Stronger","duration":224000,"user":{"username":"Daft Punk"},"publisher_metadata":{"isrc":"USFIU0500001"},"permalink_url":"https://soundcloud.com/daftpunk/hbfs"}]}""")
                else -> throw IOException("Unexpected request: ${request.url}")
            }
        }
        val resolver = MochyNativeResolver(http, credentials = NativeResolverCredentials(soundCloudAccessToken = "test-token"))
        val result = resolver.resolve("https://www.deezer.com/track/123", StreamingPlatform.SOUNDCLOUD)
        assertTrue(result.exact)
        assertEquals("isrc", result.via)
        assertEquals("https://soundcloud.com/daftpunk/hbfs", result.url)
    }

    @Test
    fun resolvesDeezerSourceToYouTubeMusicWithStrictMetadata() = runBlocking {
        val http = HttpTransport { request ->
            when {
                request.url.contains("api.deezer.com/track/123") -> HttpResponse(200, """{"title":"Harder Better Faster Stronger","duration":224,"artist":{"name":"Daft Punk"}}""")
                request.url.contains("googleapis.com/youtube/v3/search") -> HttpResponse(200, """{"items":[{"id":{"videoId":"abcdefghijk"}}]}""")
                request.url.contains("googleapis.com/youtube/v3/videos") -> HttpResponse(200, """{"items":[{"id":"abcdefghijk","snippet":{"title":"Harder Better Faster Stronger","channelTitle":"Daft Punk"},"contentDetails":{"duration":"PT3M44S"}}]}""")
                else -> throw IOException("Unexpected request: ${request.url}")
            }
        }
        val resolver = MochyNativeResolver(http, credentials = NativeResolverCredentials(youtubeApiKey = "test-key"))
        val result = resolver.resolve("https://www.deezer.com/track/123", StreamingPlatform.YOUTUBE_MUSIC)
        assertTrue(result.exact)
        assertEquals("metadata_verified", result.via)
        assertEquals("https://music.youtube.com/watch?v=abcdefghijk", result.url)
    }

    @Test
    fun resolvesYouTubeSeparatelyFromYouTubeMusic() = runBlocking {
        val http = HttpTransport { request ->
            when {
                request.url.contains("api.deezer.com/track/123") -> HttpResponse(200, """{"title":"Harder Better Faster Stronger","duration":224,"artist":{"name":"Daft Punk"}}""")
                request.url.contains("googleapis.com/youtube/v3/search") -> HttpResponse(200, """{"items":[{"id":{"videoId":"abcdefghijk"}}]}""")
                request.url.contains("googleapis.com/youtube/v3/videos") -> HttpResponse(200, """{"items":[{"id":"abcdefghijk","snippet":{"title":"Harder Better Faster Stronger","channelTitle":"Daft Punk"},"contentDetails":{"duration":"PT3M44S"}}]}""")
                else -> throw IOException("Unexpected request: ${request.url}")
            }
        }
        val resolver = MochyNativeResolver(http, credentials = NativeResolverCredentials(youtubeApiKey = "test-key"))
        val result = resolver.resolve("https://www.deezer.com/track/123", StreamingPlatform.YOUTUBE)
        assertTrue(result.exact)
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", result.url)
        assertEquals(StreamingPlatform.YOUTUBE, result.platform)
    }

    @Test
    fun unicodeMetadataDoesNotCollapseDifferentTrackTitlesToTheSameValue() = runBlocking {
        val http = transport(
            "/track/123" to """{"title":"夜に駆ける","duration":240,"artist":{"name":"YOASOBI"}}""",
            "api.music.apple.com/v1/catalog/us/search" to """{"results":{"songs":{"data":[{"id":"123","attributes":{"name":"群青","artistName":"YOASOBI","durationInMillis":240000,"url":"https://music.apple.com/us/song/gunjou/123"}}]}}}""",
        )
        val result = MochyNativeResolver(http, credentials = NativeResolverCredentials(appleMusicDeveloperToken = "test-token"))
            .resolve("https://www.deezer.com/track/123", StreamingPlatform.APPLE_MUSIC)
        assertFalse(result.exact)
        assertEquals("search", result.via)
    }

    @Test
    fun resolvesPandoraDirectLinkFromNativeCatalogSearch() = runBlocking {
        val http = HttpTransport { request ->
            when {
                request.url.contains("api.deezer.com/track/123") -> HttpResponse(200, """{"title":"Harder Better Faster Stronger","duration":224,"artist":{"name":"Daft Punk"}}""")
                request.url.contains("pandora.com/api/v3/sod/search") -> HttpResponse(200, """{"results":["TR:1"],"annotations":{"TR:1":{"name":"Harder Better Faster Stronger","artistName":"Daft Punk","shareableUrlPath":"/artist/daft-punk/song/hard-er-better-faster-stronger/TR:1"}}}""")
                else -> throw IOException("Unexpected request: ${request.url}")
            }
        }
        val result = MochyNativeResolver(http).resolve("https://www.deezer.com/track/123", StreamingPlatform.PANDORA)
        assertTrue(result.exact)
        assertEquals("title_artist_verified", result.via)
        assertTrue(result.url.startsWith("https://www.pandora.com/artist/"))
    }

    @Test
    fun doesNotMarkDifferentTrackVersionAsExact() = runBlocking {
        val http = transport(
            "/track/123" to """{"title":"Song (Live)","duration":224,"artist":{"name":"The Band"}}""",
            "api.music.apple.com/v1/catalog/us/search" to """{"results":{"songs":{"data":[{"id":"123","attributes":{"name":"Song","artistName":"The Band","durationInMillis":224000,"url":"https://music.apple.com/us/song/song/123"}}]}}}""",
        )
        val result = MochyNativeResolver(http, credentials = NativeResolverCredentials(appleMusicDeveloperToken = "test-token"))
            .resolve("https://www.deezer.com/track/123", StreamingPlatform.APPLE_MUSIC)
        assertFalse(result.exact)
        assertEquals("search", result.via)
        assertTrue(result.url.contains("music.apple.com/us/search"))
    }

    @Test
    fun spotifySourceWithoutArtistMetadataStillProducesSearchResult() = runBlocking {
        val http = transport(
            "open.spotify.com/oembed" to """{"title":"Track Name","author_name":"Spotify"}""",
        )
        val result = MochyNativeResolver(http).resolve("https://open.spotify.com/track/abc123", StreamingPlatform.SPOTIFY)
        assertFalse(result.exact)
        assertEquals("https://open.spotify.com/search/Track+Name", result.url)
        assertEquals("Track Name", result.title)
        assertEquals("", result.artist)
    }

    @Test
    fun unsupportedNativeDestinationReturnsSearchLink() = runBlocking {
        val http = transport(
            "/track/123" to """{"title":"Track Name","duration":200,"artist":{"name":"Artist Name"}}""",
        )
        val result = MochyNativeResolver(http).resolve("https://www.deezer.com/track/123", StreamingPlatform.SPOTIFY)
        assertFalse(result.exact)
        assertEquals("https://open.spotify.com/search/Track+Name+Artist+Name", result.url)
    }

    @Test
    fun rejectsUnsafeSourceUrlsBeforeNetworkAccess() = runBlocking {
        val resolver = MochyNativeResolver(HttpTransport { throw IOException("should not be called") })
        try {
            resolver.resolve("intent://bad", StreamingPlatform.APPLE_MUSIC)
            fail("Expected unsafe URL to be rejected")
        } catch (e: ResolveException) {
            assertEquals(ResolveException.Kind.INVALID_RESPONSE, e.kind)
        }
    }
}

private fun direct(platform: StreamingPlatform, resolver: String, exact: Boolean = false, reported: Boolean = false) =
    ResolvedLink(platform, "https://example.com/${platform.id}/$resolver", "Title", "Artist", exact, null, resolver, reported)

private class HintResolver(override val name: String) : LinkResolver {
    var seen: SourceHint? = null
    override suspend fun resolve(sourceUrl: String, target: StreamingPlatform): ResolvedLink = error("hint overload expected")
    override suspend fun resolve(sourceUrl: String, target: StreamingPlatform, hint: SourceHint?): ResolvedLink {
        seen = hint
        return direct(target, name, exact = true)
    }
}

class ReportedTierTest {
    @Test
    fun reportedDirectLinkBeatsSearchPageEvenWhenApproximateResultsAreOff() = runBlocking {
        val native = FakeResolver("native", { link(it, "native", exact = false) })
        val kurl = FakeResolver("kurl", { direct(it, "kurl", reported = true) })
        val result = ResolverSession(listOf(native, kurl), SOURCE).resolve(StreamingPlatform.SPOTIFY)
        assertEquals("kurl", result.resolver)
        assertTrue(result.reported)
        assertFalse(result.exact)
    }

    @Test
    fun exactResultStillBeatsReported() = runBlocking {
        val reported = FakeResolver("first", { direct(it, "first", reported = true) })
        val exact = FakeResolver("second", { direct(it, "second", exact = true) })
        assertEquals("second", ResolverSession(listOf(reported, exact), SOURCE).resolve(StreamingPlatform.TIDAL).resolver)
    }

    @Test
    fun searchPageIsStillRefusedWhenNothingDirectWasFound() = runBlocking {
        val native = FakeResolver("native", { link(it, "native", exact = false) })
        val kurl = FakeResolver("kurl", { direct(it, "kurl") })
        try {
            ResolverSession(listOf(native, kurl), SOURCE).resolve(StreamingPlatform.DEEZER)
            fail("a search page must not be returned while approximate results are off")
        } catch (e: ResolveFailure) {
            assertTrue(e.attempts.isNotEmpty())
        }
    }

    @Test
    fun sessionHandsTheHintToEveryResolver() = runBlocking {
        val hint = SourceHint("Song", listOf("A", "B"), 201_000L)
        val resolver = HintResolver("native")
        ResolverSession(listOf(resolver), SOURCE, hint = hint).resolve(StreamingPlatform.APPLE_MUSIC)
        assertEquals(hint, resolver.seen)
    }
}

class KurlReportedTest {
    private fun transport(body: String) = HttpTransport { HttpResponse(200, body) }
    private val hint = SourceHint("Blinding Lights", listOf("The Weeknd"), 200_000L)

    private fun body(title: String, artist: String, via: String) =
        """{"status":"success","data":{"title":"$title","artist":"$artist","resolved_url":"https://open.spotify.com/track/1","via":"$via"}}"""

    private suspend fun resolve(body: String, hint: SourceHint?) =
        KurlResolver("Kurl", "https://my.workers.dev", transport(body)).resolve(SOURCE, StreamingPlatform.SPOTIFY, hint)

    @Test
    fun isrcAnswerThatMatchesTheSongIsReportedNotExact() = runBlocking {
        val result = resolve(body("Blinding Lights", "The Weeknd", "isrc"), hint)
        assertTrue(result.reported)
        assertFalse(result.exact)
    }

    @Test
    fun answerForAnotherSongIsNotReported() = runBlocking {
        assertFalse(resolve(body("Starboy", "The Weeknd", "isrc"), hint).reported)
        assertFalse(resolve(body("Blinding Lights", "Someone Else", "isrc"), hint).reported)
    }

    @Test
    fun searchPageIsNeverReported() = runBlocking {
        assertFalse(resolve(body("Blinding Lights", "The Weeknd", "search"), hint).reported)
    }
}
