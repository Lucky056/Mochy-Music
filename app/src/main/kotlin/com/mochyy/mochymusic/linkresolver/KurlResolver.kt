// KurlResolver.kt

package com.mochyy.mochymusic.linkresolver

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Talks to a Kurl API (https://github.com/johnshields/kurl, MIT): `POST {base}/api/kurl` with
 * `{url, target_platform}`. It is used only with an endpoint explicitly configured by the user.
 */
class KurlResolver(
    override val name: String,
    endpoint: String,
    private val http: HttpTransport,
    private val verifyExternalMatch: suspend (String, String, String?, String?, String?) -> Boolean = { _, _, _, _, _ -> false },
    private val accessToken: String? = null,
) : LinkResolver {
    private val kurlUrl = kurlUrl(endpoint)

    override suspend fun resolve(sourceUrl: String, target: StreamingPlatform): ResolvedLink =
        resolve(sourceUrl, target, null)

    override suspend fun resolve(sourceUrl: String, target: StreamingPlatform, hint: SourceHint?): ResolvedLink {
        val body = buildJsonObject {
            put("url", sourceUrl)
            put("target_platform", target.id)
        }.toString()
        val response = http.call(
            HttpRequest(
                method = "POST",
                url = kurlUrl,
                body = body,
                headers = buildMap {
                    put("Accept", "application/json")
                    accessToken?.takeIf { it.isNotBlank() }?.let { put("Authorization", "Bearer $it") }
                },
            ),
        )
        val json = parseObject(response.body)
        if (response.code == 404) {
            throw ResolveException(ResolveException.Kind.NOT_FOUND, json?.str("message") ?: "Track not found")
        }
        if (response.code !in 200..299) {
            throw ResolveException(ResolveException.Kind.HTTP, "Kurl answered with HTTP ${response.code}")
        }
        if (json == null) throw ResolveException(ResolveException.Kind.INVALID_RESPONSE, "Kurl returned invalid JSON")
        if (json.str("status") != "success") {
            throw ResolveException(ResolveException.Kind.NOT_FOUND, json.str("message") ?: "No match found")
        }
        val data = runCatching { json["data"]?.jsonObject }.getOrNull()
            ?: throw ResolveException(ResolveException.Kind.INVALID_RESPONSE, "Kurl returned no track data")
        val url = data.str("resolved_url")
        if (url == null || !isSafeLink(url) || !isTargetPlatformLink(url, target)) {
            throw ResolveException(ResolveException.Kind.INVALID_RESPONSE, "Kurl returned a link that does not belong to the selected destination service")
        }
        val via = data.str("via")
        val title = data.str("title")
        val artist = data.str("artist")
        val verified = try {
            verifyExternalMatch(sourceUrl, url, title, artist, via)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        // Kurl labels some rescue-search hits "isrc", so its word alone never makes a link "exact". A direct link
        // from a via that points at one recording, and that plainly matches this song, is shown as reported.
        val viaCanReport = via?.lowercase()?.let { it in REPORTED_VIAS } == true
        val reported = !verified && viaCanReport && matchesHint(hint, title, artist)
        return ResolvedLink(
            platform = target,
            url = url,
            title = title,
            artist = artist,
            exact = verified,
            via = via,
            resolver = name,
            reported = reported,
        )
    }

    private fun matchesHint(hint: SourceHint?, title: String?, artist: String?): Boolean {
        // A reported direct link is still unverified, but we only label it when both sides contain
        // enough metadata for a strict comparison. Missing metadata must never count as a match.
        if (hint == null || hint.title.isBlank() || title.isNullOrBlank() || artist.isNullOrBlank()) return false
        val knownArtists = hint.artists.filter { it.isNotBlank() }.joinToString(", ")
        if (knownArtists.isBlank()) return false
        return TrackMatching.canonicalTitle(hint.title) == TrackMatching.canonicalTitle(title) &&
            TrackMatching.artistsMatchStrict(knownArtists, artist)
    }

    companion object {
        private const val PATH = "/api/kurl"

        // "search" is only a search page, so it never counts as a direct link
        private val REPORTED_VIAS = setOf("isrc", "upc", "direct", "name", "search_api")

        /** Turns what a user pastes (a base URL or the full /api/kurl URL) into the request URL, or null if unusable. */
        fun normalizeEndpoint(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (!trimmed.startsWith("https://", ignoreCase = true)) return null
            val host = runCatching { java.net.URI(trimmed).host }.getOrNull()
            if (host.isNullOrBlank()) return null
            return if (trimmed.endsWith(PATH)) trimmed.removeSuffix(PATH) else trimmed
        }

        private fun kurlUrl(endpoint: String): String =
            (normalizeEndpoint(endpoint) ?: throw IllegalArgumentException("Invalid Kurl endpoint")) + PATH

        private fun isTargetPlatformLink(url: String, target: StreamingPlatform): Boolean {
            val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: return false
            return when (target) {
                StreamingPlatform.SPOTIFY -> host == "open.spotify.com" || host.endsWith(".spotify.com")
                StreamingPlatform.APPLE_MUSIC -> host == "music.apple.com" || host.endsWith(".music.apple.com")
                StreamingPlatform.YOUTUBE_MUSIC -> host == "music.youtube.com"
                StreamingPlatform.YOUTUBE -> (host == "youtube.com" || host == "www.youtube.com" || host == "youtu.be" || host.endsWith(".youtube.com")) && host != "music.youtube.com"
                StreamingPlatform.SOUNDCLOUD -> host == "soundcloud.com" || host.endsWith(".soundcloud.com")
                StreamingPlatform.BEATPORT -> host == "beatport.com" || host.endsWith(".beatport.com")
                StreamingPlatform.BANDCAMP -> host == "bandcamp.com" || host.endsWith(".bandcamp.com")
                StreamingPlatform.AMAZON_MUSIC -> host == "music.amazon.com" || host.endsWith(".music.amazon.com")
                StreamingPlatform.TIDAL -> host == "tidal.com" || host.endsWith(".tidal.com")
                StreamingPlatform.DEEZER -> host == "deezer.com" || host.endsWith(".deezer.com")
                StreamingPlatform.PANDORA -> host == "pandora.com" || host.endsWith(".pandora.com")
            }
        }
    }
}

internal val lenientJson = Json { ignoreUnknownKeys = true }

internal fun parseObject(text: String): JsonObject? =
    runCatching { lenientJson.parseToJsonElement(text).jsonObject }.getOrNull()

internal fun JsonObject.str(key: String): String? =
    runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
        ?.takeIf { it.isNotBlank() && it != "null" }
