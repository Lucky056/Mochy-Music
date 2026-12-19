// MochyNativeResolver.kt

package com.mochyy.mochymusic.linkresolver

import android.content.Context
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.module.catalog.SearchFilter
import com.mochyy.mochymusic.module.catalog.SongItem
import com.mochyy.mochymusic.constants.NativeYouTubeApiKey
import com.mochyy.mochymusic.constants.ResolverDiagnosticsKey
import com.mochyy.mochymusic.constants.StrictRecordingVerificationKey
import com.mochyy.mochymusic.constants.MatchingAccuracyKey
import com.mochyy.mochymusic.constants.IsrcFirstMatchingKey
import com.mochyy.mochymusic.constants.VersionDetectionKey
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber

/**
 * Mochy's first-party resolver. It reads source metadata, searches destination catalogs, and accepts
 * a direct link only after ISRC or strict metadata validation. Search links remain last-resort results.
 */
data class NativeResolverCredentials(
    val spotifyAccessToken: String? = null,
    val appleMusicDeveloperToken: String? = null,
    val tidalAccessToken: String? = null,
    val soundCloudAccessToken: String? = null,
    val youtubeApiKey: String? = null,
)

class MochyNativeResolver(
    private val http: HttpTransport,
    private val context: Context? = null,
    private val credentials: NativeResolverCredentials = NativeResolverCredentials(),
) : LinkResolver {
    private val matchingAccuracy = context?.let { store ->
        store.dataStore.get(MatchingAccuracyKey) ?: if (store.dataStore.get(StrictRecordingVerificationKey, true)) "STRICT" else "BALANCED"
    }?.let { runCatching { MatchingAccuracy.valueOf(it) }.getOrDefault(MatchingAccuracy.STRICT) } ?: MatchingAccuracy.STRICT
    private val isrcFirstMatching = context?.dataStore?.get(IsrcFirstMatchingKey, true) ?: true
    private val versionDetection = context?.dataStore?.get(VersionDetectionKey, true) ?: true
    override val name: String = "Mochy Native"

    // one resolver serves one session, so what it learns about the source is kept for the other destinations
    private val enriched = HashMap<String, TrackMetadata?>()

    override suspend fun resolve(sourceUrl: String, target: StreamingPlatform): ResolvedLink =
        resolve(sourceUrl, target, null)

    override suspend fun resolve(sourceUrl: String, target: StreamingPlatform, hint: SourceHint?): ResolvedLink {
        if (!isSafeLink(sourceUrl)) {
            throw ResolveException(ResolveException.Kind.INVALID_RESPONSE, "Source must be an HTTPS link")
        }

        val source = enrichedSource(sourceUrl, hint)
            ?: throw ResolveException(ResolveException.Kind.NOT_FOUND, "Mochy Native could not read this track's metadata")

        val exact = when (target) {
            StreamingPlatform.SPOTIFY -> searchSpotify(source)
            StreamingPlatform.APPLE_MUSIC -> searchApple(source)
            StreamingPlatform.DEEZER -> searchDeezer(source)
            StreamingPlatform.TIDAL -> searchTidal(source)
            StreamingPlatform.SOUNDCLOUD -> searchSoundCloudMusicBrainz(source)
            StreamingPlatform.YOUTUBE_MUSIC -> searchYouTubeMusic(source)
            StreamingPlatform.YOUTUBE -> searchYouTube(source)
            StreamingPlatform.PANDORA -> searchPandora(source)
            // These destinations are intentionally search-only in Mochy Native.
            StreamingPlatform.BEATPORT, StreamingPlatform.BANDCAMP, StreamingPlatform.AMAZON_MUSIC -> null
        }
        if (exact != null) return exact

        val fallbackUrl = if (target == StreamingPlatform.SPOTIFY) {
            spotifySearchFallbackUrl(source)
        } else {
            searchUrl(target, source.title, source.artist)
        }
        return ResolvedLink(
            platform = target,
            url = fallbackUrl,
            title = source.title,
            artist = source.artist,
            exact = false,
            via = "search",
            resolver = name,
        )
    }

    /**
     * Title, artists and duration come from what Mochy already knows when it is given (the URL often has none of
     * them), the ISRC from the source's own catalog, or else from a Deezer recording that matches on metadata.
     */
    private suspend fun enrichedSource(sourceUrl: String, hint: SourceHint?): TrackMetadata? {
        val key = "$sourceUrl|${hint?.title}|${hint?.artists}|${hint?.durationMs}"
        synchronized(enriched) { if (enriched.containsKey(key)) return enriched[key] }
        val fromUrl = sourceMetadata(sourceUrl)
        val hintedArtists = hint?.artists.orEmpty().filter { it.isNotBlank() }.joinToString(", ")
        // Never attach an ISRC from the URL to unrelated player metadata. A URL can be stale or
        // point at a different recording; only reuse its ISRC after title and full artist credits agree.
        val urlMetadataMatchesHint = hint != null && hint.title.isNotBlank() &&
            hintedArtists.isNotBlank() && fromUrl != null &&
            sameTitle(hint.title, fromUrl.title) &&
            TrackMatching.artistsMatchStrict(hintedArtists, fromUrl.artist)
        val base = if (hint != null && hint.title.isNotBlank()) {
            TrackMetadata(
                title = hint.title,
                artist = hintedArtists.ifBlank { fromUrl?.artist.orEmpty() },
                durationMs = hint.durationMs?.takeIf { it > 0L } ?: fromUrl?.durationMs,
                isrc = fromUrl?.isrc?.takeIf { urlMetadataMatchesHint },
            )
        } else {
            fromUrl
        }
        val result = base?.let { if (it.isrc == null) it.copy(isrc = deezerIsrc(it)) else it }
        synchronized(enriched) { enriched[key] = result }
        return result
    }

    /** Deezer is keyless and lists the ISRC on a track page, so it can stand in for a source that doesn't expose one. */
    private suspend fun deezerIsrc(source: TrackMetadata): String? {
        if (source.artist.isBlank()) return null
        val verified = deezerSearch(source).orEmpty().filter { candidate ->
            val title = candidate.string("title") ?: return@filter false
            val artist = candidate.objectAt("artist")?.string("name") ?: return@filter false
            isVerifiedMetadataMatch(source, title, artist, candidate.long("duration")?.times(1_000L))
        }
        for (candidate in verified.take(3)) {
            val id = candidate.string("id") ?: continue
            val isrc = getJson("https://api.deezer.com/track/$id")?.string("isrc")?.normalizeIsrc()
            if (isrc != null) return isrc
        }
        return null
    }

    private suspend fun deezerSearch(source: TrackMetadata): List<JsonElement>? {
        val primary = source.queryArtist
        val advanced = buildString {
            append("track:\"").append(source.title.replace("\"", "")).append('"')
            if (primary.isNotBlank()) append(" artist:\"").append(primary.replace("\"", "")).append('"')
        }
        val strict = getJson("https://api.deezer.com/search/track?q=${encode(advanced)}&limit=20")?.array("data")
        if (!strict.isNullOrEmpty()) return strict
        return getJson("https://api.deezer.com/search/track?q=${encode("$primary ${source.title}".trim())}&limit=20")?.array("data")
    }

    /**
     * Independently verifies a Kurl result. Kurl's `via` field and response metadata are not trusted
     * as proof: Mochy reads both source and destination catalog metadata and requires matching ISRCs.
     */
    internal suspend fun verifyExternalMatch(
        sourceUrl: String,
        resolvedUrl: String,
        candidateTitle: String?,
        candidateArtist: String?,
        via: String?,
    ): Boolean {
        if (!via.equals("isrc", ignoreCase = true)) return false
        val source = sourceMetadata(sourceUrl) ?: return false
        val candidate = sourceMetadata(resolvedUrl) ?: return false
        val sourceIsrc = source.isrc ?: return false
        if (candidate.isrc != sourceIsrc) return false
        if (!sameTitle(source.title, candidate.title) || !TrackMatching.artistsMatchStrict(source.artist, candidate.artist)) return false
        if (candidateTitle != null && !sameTitle(candidateTitle, source.title)) return false
        if (candidateArtist != null && !TrackMatching.artistsMatchStrict(candidateArtist, source.artist)) return false
        return !hasVersionConflict(source.title, candidate.title)
    }

    private suspend fun sourceMetadata(sourceUrl: String): TrackMetadata? {
        val uri = runCatching { URI(sourceUrl) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val path = uri.path.orEmpty()

        if ((host == "deezer.com" || host.endsWith(".deezer.com")) && path.contains("/track/")) {
            val id = path.substringAfter("/track/").substringBefore('/')
                .takeIf { it.isNotBlank() && it.all(Char::isDigit) } ?: return null
            val track = getJson("https://api.deezer.com/track/$id") ?: return null
            return TrackMetadata(
                title = track.string("title") ?: return null,
                artist = track.objectAt("artist")?.string("name") ?: return null,
                durationMs = track.long("duration")?.times(1_000L),
                isrc = track.string("isrc")?.normalizeIsrc(),
            )
        }

        if (host == "music.apple.com" || host.endsWith(".music.apple.com")) {
            val id = queryValue(uri.rawQuery, "i")
                ?: Regex("/id(\\d+)").find(path)?.groupValues?.get(1)
                ?: path.substringAfterLast('/').takeIf { it.isNotBlank() && it.all(Char::isDigit) }
                ?: return null
            // iTunes Lookup is public and keyless. Do not require an Apple developer token
            // merely to read metadata from an Apple Music source URL.
            val track = getJson("https://itunes.apple.com/lookup?id=$id&entity=song&country=us")
                ?.array("results")?.firstOrNull { it.string("wrapperType") == "track" } ?: return null
            return TrackMetadata(
                title = track.string("trackName") ?: return null,
                artist = track.string("artistName") ?: return null,
                durationMs = track.long("trackTimeMillis"),
                isrc = track.string("isrc")?.normalizeIsrc(),
            )
        }

        if (host == "open.spotify.com" || host.endsWith(".spotify.com")) {
            val id = path.substringAfterLast('/').takeIf { it.isNotBlank() } ?: return null
            val token = spotifyToken()
            if (token != null) {
                val track = getJson("https://api.spotify.com/v1/tracks/$id", mapOf("Authorization" to "Bearer $token"))
                if (track != null) {
                    return TrackMetadata(
                        title = track.string("name") ?: return null,
                        artist = track.array("artists")?.joinToString(", ") { it.string("name").orEmpty() }.orEmpty(),
                        durationMs = track.long("duration_ms"),
                        isrc = track.objectAt("external_ids")?.string("isrc")?.normalizeIsrc(),
                    )
                }
            }
        }

        if ((host == "tidal.com" || host.endsWith(".tidal.com") || host == "listen.tidal.com") && path.contains("/track/")) {
            val id = path.substringAfter("/track/").substringBefore('/').takeIf { it.isNotBlank() } ?: return null
            val token = tidalToken()
            if (token != null) {
                val track = getJson("https://openapi.tidal.com/v2/tracks/$id?countryCode=US&include=artists", mapOf("Authorization" to "Bearer $token", "Accept" to "application/vnd.api+json"))
                val item = track?.array("data")?.firstOrNull() ?: track?.get("data")
                val attrs = item?.objectAt("attributes")
                if (attrs != null) return TrackMetadata(
                    title = attrs.string("title") ?: return null,
                    artist = track?.array("included")?.filter { it.string("type") == "artists" }?.joinToString(", ") { it.objectAt("attributes")?.string("name").orEmpty() }.orEmpty(),
                    durationMs = attrs.string("duration")?.let { runCatching { java.time.Duration.parse(it).toMillis() }.getOrNull() },
                    isrc = attrs.string("isrc")?.normalizeIsrc(),
                )
            }
        }

        if ((host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be")) {
            val videoId = queryValue(uri.rawQuery, "v") ?: path.trim('/').takeIf { host == "youtu.be" }
            val apiKey = credentials.youtubeApiKey?.takeIf { it.isNotBlank() }
                ?: context?.dataStore?.get(NativeYouTubeApiKey, "")?.takeIf { it.isNotBlank() }
            if (videoId != null && apiKey != null) {
                val video = getJson("https://www.googleapis.com/youtube/v3/videos?id=${encode(videoId)}&part=snippet,contentDetails", mapOf("X-Goog-Api-Key" to apiKey))
                    ?.array("items")?.firstOrNull()
                val snippet = video?.objectAt("snippet")
                val details = video?.objectAt("contentDetails")
                if (snippet != null) {
                    val duration = details?.string("duration")?.let { runCatching { java.time.Duration.parse(it).toMillis() }.getOrNull() }
                    return TrackMetadata(
                        title = snippet.string("title") ?: return null,
                        artist = snippet.string("channelTitle") ?: return null,
                        durationMs = duration,
                        isrc = Regex("(?i)\\b[A-Z]{2}[A-Z0-9]{3}[0-9]{7}\\b").find(snippet.string("description").orEmpty())?.value?.normalizeIsrc(),
                    )
                }
            }
        }

        if ((host == "pandora.com" || host.endsWith(".pandora.com")) && path.contains("/song/")) {
            val artistSlug = path.substringAfter("/artist/", "").substringBefore('/').takeIf { it.isNotBlank() }
            val titleSlug = path.substringAfter("/song/", "").substringBefore('/').takeIf { it.isNotBlank() }
            if (artistSlug != null && titleSlug != null) {
                return TrackMetadata(titleSlug.replace('-', ' '), artistSlug.replace('-', ' '), null)
            }
        }

        val oEmbedUrl = when {
            host == "open.spotify.com" || host.endsWith(".spotify.com") ->
                "https://open.spotify.com/oembed?url=${encode(sourceUrl)}"
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" ->
                "https://www.youtube.com/oembed?format=json&url=${encode(sourceUrl)}"
            host == "soundcloud.com" || host.endsWith(".soundcloud.com") ->
                "https://soundcloud.com/oembed?format=json&url=${encode(sourceUrl)}"
            else -> null
        } ?: return null

        val metadata = getJson(oEmbedUrl) ?: return null
        val title = metadata.string("title") ?: return null
        var artist = metadata.string("author_name").orEmpty().removeSuffix(" - Topic").trim()
        if (artist.equals("Spotify", ignoreCase = true) || artist.equals("YouTube", ignoreCase = true)) {
            // The embed may identify the platform, not the performer. Keep a usable title-only
            // result rather than failing or treating the platform name as the artist.
            val split = title.split(" - ", limit = 2)
            return if (split.size == 2 && split[1].isNotBlank()) {
                TrackMetadata(split[0].trim(), split[1].trim(), null)
            } else {
                TrackMetadata(title, "", null)
            }
        }
        return TrackMetadata(title, artist, null)
    }

    private suspend fun searchApple(source: TrackMetadata): ResolvedLink? {
        fun bestVerified(items: List<JsonElement>): Candidate? = items.mapNotNull { item ->
            if (item.string("wrapperType") != "track") return@mapNotNull null
            val url = item.string("trackViewUrl")?.takeIf(::isSafeLink) ?: return@mapNotNull null
            val title = item.string("trackName") ?: return@mapNotNull null
            val artist = item.string("artistName") ?: return@mapNotNull null
            val duration = item.long("trackTimeMillis")
            val candidateIsrc = item.string("isrc")?.normalizeIsrc()
            if (!isVerifiedRecordingMatch(source, title, artist, duration, candidateIsrc)) return@mapNotNull null
            Candidate(url, title, artist, score(source, title, artist, duration), source.isrc != null && candidateIsrc == source.isrc)
        }.maxByOrNull { it.score }

        val isrcBest = source.isrc?.let { isrc ->
            val results = getJson("https://itunes.apple.com/lookup?isrc=${encode(isrc)}&entity=song&country=us")
                ?.array("results").orEmpty()
            bestVerified(results)
        }
        val best = isrcBest ?: run {
            val results = getJson(
                "https://itunes.apple.com/search?term=${encode("${source.title} ${source.queryArtist}")}&entity=song&limit=25&country=us"
            )?.array("results").orEmpty()
            bestVerified(results)
        } ?: return null

        return ResolvedLink(
            StreamingPlatform.APPLE_MUSIC, best.url, best.title, best.artist, true,
            if (best.isrcMatched) "isrc" else "mochy_native_catalog", name,
        )
    }

    private suspend fun searchDeezer(source: TrackMetadata): ResolvedLink? {
        val isrc = source.isrc
        val byIsrc = isrc?.let { code ->
            getJson("https://api.deezer.com/track/isrc:$code")?.takeIf { it.string("isrc")?.normalizeIsrc() == code }
        }
        val item = byIsrc ?: deezerSearch(source).orEmpty().mapNotNull { candidate ->
                val title = candidate.string("title") ?: return@mapNotNull null
                val artist = candidate.objectAt("artist")?.string("name") ?: return@mapNotNull null
                val candidateIsrc = candidate.string("isrc")?.normalizeIsrc()
                val duration = candidate.long("duration")?.times(1_000L)
                if (!isVerifiedRecordingMatch(source, title, artist, duration, candidateIsrc)) return@mapNotNull null
                candidate to score(source, title, artist, duration)
            }.maxByOrNull { it.second }?.first
            ?: return null
        val url = item.string("link")?.takeIf(::isSafeLink) ?: return null
        val title = item.string("title") ?: return null
        val artist = item.objectAt("artist")?.string("name") ?: return null
        val itemIsrc = item.string("isrc")?.normalizeIsrc()
        val durationMs = item.long("duration")?.times(1_000L)
        if (!isVerifiedRecordingMatch(source, title, artist, durationMs, itemIsrc)) return null
        val exact = true
        return ResolvedLink(StreamingPlatform.DEEZER, url, title, artist, exact, if (itemIsrc != null) "isrc" else "mochy_native_catalog", name)
    }

    private suspend fun searchSpotify(source: TrackMetadata): ResolvedLink? {
        // OAuth is optional. A missing, expired, or rejected token must never disable
        // the keyless MusicBrainz relationship lookup.
        val spotifyMatch = try {
            val token = spotifyToken() ?: return searchSpotifyMusicBrainzSafely(source)
            searchSpotifyCatalog(source, token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logSpotifyLookupFailure("Spotify catalog lookup failed", e)
            null
        }

        return spotifyMatch ?: searchSpotifyMusicBrainzSafely(source)
    }

    private suspend fun searchSpotifyCatalog(source: TrackMetadata, token: String): ResolvedLink? {
        val cleanedTitle = spotifySearchTitle(source.title)
        val queries = listOfNotNull(
            source.isrc?.let { "isrc:$it" },
            listOf(cleanedTitle, source.artist).filter { it.isNotBlank() }.joinToString(" ").takeIf { it.isNotBlank() },
            listOf(cleanedTitle, source.queryArtist).filter { it.isNotBlank() }.joinToString(" ").takeIf { it.isNotBlank() },
        ).distinct()
        val items = queries.flatMap { query ->
            getJson("https://api.spotify.com/v1/search?q=${encode(query)}&type=track&limit=50&market=US", mapOf("Authorization" to "Bearer $token"))
                ?.objectAt("tracks")?.array("items").orEmpty()
        }.distinctBy { it.string("id") }
        val best = items.mapNotNull { item ->
            val id = item.string("id")?.takeIf { it.matches(Regex("[A-Za-z0-9]{22}")) }
                ?: return@mapNotNull null
            val url = "https://open.spotify.com/track/$id"
            val title = item.string("name") ?: return@mapNotNull null
            val artist = runCatching { item.jsonObject["artists"]?.jsonArray }
                .getOrNull()?.joinToString(", ") { it.jsonObject["name"]?.jsonPrimitive?.content.orEmpty() }.orEmpty()
            val isrc = item.objectAt("external_ids")?.string("isrc")?.normalizeIsrc()
            val duration = item.long("duration_ms")
            if (!isVerifiedRecordingMatch(source, title, artist, duration, isrc)) return@mapNotNull null
            Candidate(url, title, artist, score(source, title, artist, duration), source.isrc != null && isrc == source.isrc)
        }.maxByOrNull { it.score } ?: return null

        return ResolvedLink(
            StreamingPlatform.SPOTIFY, best.url, best.title, best.artist, true,
            if (best.isrcMatched) "isrc" else "mochy_native_catalog", name,
        )
    }

    private suspend fun searchSpotifyMusicBrainzSafely(source: TrackMetadata): ResolvedLink? = try {
        searchSpotifyMusicBrainz(source)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logSpotifyLookupFailure("Spotify MusicBrainz fallback failed", e)
        null
    }

    private fun logSpotifyLookupFailure(message: String, error: Exception) {
        if (context?.dataStore?.get(ResolverDiagnosticsKey, false) == true) {
            Timber.tag("LinkResolver").w(error, message)
        }
    }

    private fun spotifySearchTitle(title: String): String {
        val withoutBracketedFeature = title.replace(
            Regex("""\s*[\(\[]\s*(?:feat(?:uring)?\.?|ft\.?)\s+[^)\]]*[\)\]]""", RegexOption.IGNORE_CASE),
            "",
        )
        return withoutBracketedFeature.replace(
            Regex("""\s+[-–—]\s+(?:feat(?:uring)?\.?|ft\.?)\s+.*$""", RegexOption.IGNORE_CASE),
            "",
        ).trim()
    }

    /**
     * MusicBrainz is a fallback only: Spotify's authenticated catalog remains the primary
     * resolver. A MusicBrainz relationship is accepted only after its recording metadata
     * agrees with the source track.
     */
    private suspend fun searchSpotifyMusicBrainz(source: TrackMetadata): ResolvedLink? {
        val isrc = source.isrc
        if (isrc != null) {
            val match = findSpotifyRelationship(musicBrainzRecordings("isrc:$isrc"), source)
            if (match != null) return match
        }

        val title = source.title.replace("\"", "\\\"")
        val artist = source.queryArtist.replace("\"", "\\\"")
        val query = "recording:\"$title\" AND artist:\"$artist\""
        return findSpotifyRelationship(musicBrainzRecordings(query), source)
    }

    /**
     * MusicBrainz can expose a SoundCloud track URL as a recording relationship. This
     * keyless route is intentionally conservative: it only accepts a relationship after
     * the recording title, full artist credit, version and duration match the source.
     */
    private suspend fun searchSoundCloudMusicBrainz(source: TrackMetadata): ResolvedLink? {
        val isrc = source.isrc
        if (isrc != null) {
            val match = findSoundCloudRelationship(musicBrainzRecordings("isrc:$isrc"), source)
            if (match != null) return match
        }

        val title = source.title.replace("\"", "\\\"")
        val artist = source.queryArtist.replace("\"", "\\\"")
        val query = "recording:\"$title\" AND artist:\"$artist\""
        return findSoundCloudRelationship(musicBrainzRecordings(query), source)
    }

    private suspend fun findSoundCloudRelationship(
        recordings: List<JsonElement>,
        source: TrackMetadata,
    ): ResolvedLink? {
        for (recording in recordings.take(10)) {
            val id = recording.string("id") ?: continue
            val details = musicBrainzGetJson(
                "https://musicbrainz.org/ws/2/recording/" + encodePath(id) + "?inc=url-rels&fmt=json"
            ) ?: continue

            val title = details.string("title") ?: continue
            val artist = recordingArtistCredit(details) ?: continue
            val duration = details.long("length")
            if (!isMusicBrainzMetadataMatch(source, title, artist, duration)) continue

            val soundCloudUrl = details.array("relations").orEmpty().firstNotNullOfOrNull { relation ->
                val resource = relation.objectAt("url")?.string("resource")
                    ?: return@firstNotNullOfOrNull null
                resource.takeIf(::isSoundCloudTrackUrl)
            } ?: continue

            return ResolvedLink(
                platform = StreamingPlatform.SOUNDCLOUD,
                url = soundCloudUrl,
                title = title,
                artist = artist,
                exact = true,
                via = "musicbrainz_relationship",
                resolver = name,
            )
        }
        return null
    }

    private suspend fun musicBrainzRecordings(query: String): List<JsonElement> {
        val json = musicBrainzGetJson(
            "https://musicbrainz.org/ws/2/recording?query=${encode(query)}&fmt=json&limit=10"
        ) ?: return emptyList()
        return json.array("recordings").orEmpty()
    }

    private suspend fun findSpotifyRelationship(
        recordings: List<JsonElement>,
        source: TrackMetadata,
    ): ResolvedLink? {
        for (recording in recordings.take(10)) {
            val id = recording.string("id") ?: continue
            val details = musicBrainzGetJson(
                "https://musicbrainz.org/ws/2/recording/${encodePath(id)}?inc=url-rels&fmt=json"
            ) ?: continue

            val title = details.string("title") ?: continue
            val artist = recordingArtistCredit(details) ?: continue
            val duration = details.long("length")
            if (!isMusicBrainzMetadataMatch(source, title, artist, duration)) continue

            val spotifyUrl = details.array("relations").orEmpty().firstNotNullOfOrNull { relation ->
                val resource = relation.objectAt("url")?.string("resource")
                    ?: return@firstNotNullOfOrNull null
                resource.takeIf(::isSpotifyTrackUrl)
            } ?: continue

            return ResolvedLink(
                platform = StreamingPlatform.SPOTIFY,
                url = spotifyUrl,
                title = title,
                artist = artist,
                exact = true,
                via = "musicbrainz_relationship",
                resolver = name,
            )
        }
        return null
    }

    private fun recordingArtistCredit(recording: JsonElement): String? {
        val credits = recording.jsonObject.array("artist-credit").orEmpty()
        val artists = credits.mapNotNull { credit ->
            credit.objectAt("artist")?.string("name") ?: credit.string("name")
        }
        return artists.joinToString(", ").takeIf { it.isNotBlank() }
    }

    private fun isMusicBrainzMetadataMatch(
        source: TrackMetadata,
        title: String,
        artist: String,
        durationMs: Long?,
    ): Boolean {
        if (hasVersionConflict(source.title, title)) return false
        if (!sameTitle(source.title, title)) return false
        if (!TrackMatching.artistsMatchStrict(source.artist, artist)) return false
        val sourceDuration = source.durationMs ?: return false
        val recordingDuration = durationMs ?: return false
        return kotlin.math.abs(sourceDuration - recordingDuration) <= 8_000L
    }

    private fun isSpotifyTrackUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals("open.spotify.com", ignoreCase = true) &&
            uri.path.orEmpty().matches(Regex("/track/[A-Za-z0-9]+/?"))
    }.getOrDefault(false)

    private fun isSoundCloudTrackUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        val host = uri.host.orEmpty().lowercase(Locale.ROOT)
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        uri.scheme.equals("https", ignoreCase = true) &&
            (host == "soundcloud.com" || host == "www.soundcloud.com") &&
            segments.size == 2 &&
            segments.all { it.matches(Regex("[A-Za-z0-9_.-]+")) }
    }.getOrDefault(false)

    private fun spotifySearchFallbackUrl(source: TrackMetadata): String {
        val title = spotifySearchTitle(source.title)
        val query = listOf(title, source.artist).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { source.isrc?.let { "isrc:$it" }.orEmpty() }
        return "https://open.spotify.com/search/results/${encodePath(query)}"
    }

    private suspend fun searchTidal(source: TrackMetadata): ResolvedLink? {
        val token = tidalToken() ?: return null
        val isrc = source.isrc ?: return null // Only accept TIDAL's ISRC endpoint as a verified native match.
        val json = getJson(
            "https://openapi.tidal.com/v2/tracks?filter%5Bisrc%5D=$isrc&countryCode=US&include=artists",
            mapOf("Authorization" to "Bearer $token", "Accept" to "application/vnd.api+json"),
        ) ?: return null
        val item = json.array("data").orEmpty().firstOrNull { it.objectAt("attributes")?.string("isrc")?.normalizeIsrc() == isrc } ?: return null
        val attrs = item.objectAt("attributes") ?: return null
        val id = item.string("id") ?: return null
        val title = attrs.string("title") ?: return null
        if (hasVersionConflict(source.title, title)) return null
        val artist = json.array("included").orEmpty().filter { it.string("type") == "artists" }
            .joinToString(", ") { it.objectAt("attributes")?.string("name").orEmpty() }
        if (artist.isBlank()) return null
        return ResolvedLink(StreamingPlatform.TIDAL, "https://tidal.com/browse/track/$id", title, artist, true, "isrc", name)
    }


    /**
     * Pandora's web catalog endpoint is undocumented and may change. It is used only as a native
     * best-effort catalog lookup; a result is accepted only with matching ISRC or strict metadata.
     */
    private suspend fun searchPandora(source: TrackMetadata): ResolvedLink? {
        if (source.artist.isBlank()) return null
        val query = "${source.title} ${source.queryArtist}"
        val body = org.json.JSONObject()
            .put("query", query)
            .put("types", org.json.JSONArray().put("TR"))
            .put("listener", org.json.JSONObject.NULL)
            .put("start", 0)
            .put("count", 20)
            .put("annotate", true)
            .put("searchTime", 0)
            .put("annotationRecipe", "CLASS_OF_2019")
            .toString()
        val response = http.call(
            HttpRequest(
                method = "POST",
                url = "https://www.pandora.com/api/v3/sod/search",
                body = body,
                headers = mapOf(
                    "Accept" to "application/json",
                    "Content-Type" to "application/json",
                    "Origin" to "https://www.pandora.com",
                    "Referer" to "https://www.pandora.com/",
                    "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36",
                ),
            ),
        )
        if (response.code !in 200..299) return null
        val json = parseObject(response.body) ?: return null
        val annotations = runCatching { json["annotations"]?.jsonObject }.getOrNull() ?: return null
        val ids = json.array("results").orEmpty().mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
        val candidates = ids.mapNotNull { id ->
            val item = annotations[id] ?: return@mapNotNull null
            val title = item.string("name") ?: return@mapNotNull null
            val artist = item.string("artistName") ?: return@mapNotNull null
            val path = item.string("shareableUrlPath") ?: return@mapNotNull null
            val url = (if (path.startsWith("https://", true)) path else "https://www.pandora.com${if (path.startsWith('/')) path else "/$path"}")
                .takeIf(::isPandoraLink) ?: return@mapNotNull null
            val isrc = (item.string("isrc") ?: item.objectAt("publisherMetadata")?.string("isrc"))?.normalizeIsrc()
            val duration = item.long("durationMs") ?: item.long("duration")?.let { if (it < 10_000L) it * 1_000L else it }
            if (!isVerifiedPandoraMatch(source, title, artist, duration, isrc)) return@mapNotNull null
            Candidate(url, title, artist, score(source, title, artist, duration), source.isrc != null && isrc == source.isrc)
        }
        val best = candidates.maxByOrNull { it.score } ?: return null
        return ResolvedLink(StreamingPlatform.PANDORA, best.url, best.title, best.artist, true, if (best.isrcMatched) "isrc" else "title_artist_verified", name)
    }

    private suspend fun searchYouTubeMusic(source: TrackMetadata): ResolvedLink? =
        searchCatalogYouTube(source, StreamingPlatform.YOUTUBE_MUSIC)
            ?: searchYouTubeDataApi(source, StreamingPlatform.YOUTUBE_MUSIC)

    /** Regular YouTube and YouTube Music share catalog verification; only their destination URL differs. */
    private suspend fun searchYouTube(source: TrackMetadata): ResolvedLink? =
        searchCatalogYouTube(source, StreamingPlatform.YOUTUBE)
            ?: searchYouTubeDataApi(source, StreamingPlatform.YOUTUBE)

    private suspend fun searchCatalogYouTube(source: TrackMetadata, target: StreamingPlatform): ResolvedLink? {
        if (source.artist.isBlank() || !CatalogBackend.isAvailable.value) return null
        val candidates = CatalogBackend.search("${source.title} ${source.queryArtist}", SearchFilter.FILTER_SONG)
            .getOrNull()?.items.orEmpty().filterIsInstance<SongItem>()
        val best = candidates.distinctBy { it.id }.mapNotNull { song ->
            if (!song.id.matches(Regex("[A-Za-z0-9_-]{11}"))) return@mapNotNull null
            val artist = song.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val durationMs = song.duration?.times(1_000L)
            if (!isVerifiedMetadataMatch(source, song.title, artist, durationMs)) return@mapNotNull null
            Triple(song.id, song.title, artist)
        }.firstOrNull() ?: return null
        val url = if (target == StreamingPlatform.YOUTUBE_MUSIC) {
            "https://music.youtube.com/watch?v=${best.first}"
        } else {
            "https://www.youtube.com/watch?v=${best.first}"
        }
        return ResolvedLink(target, url, best.second, best.third, true, "metadata_verified", name)
    }

    private suspend fun searchYouTubeDataApi(source: TrackMetadata, target: StreamingPlatform): ResolvedLink? {
        if (source.artist.isBlank()) return null
        val apiKey = credentials.youtubeApiKey?.takeIf { it.isNotBlank() }
            ?: context?.dataStore?.get(NativeYouTubeApiKey, "")?.takeIf { it.isNotBlank() }
            ?: return null
        val search = getJson(
            "https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&videoCategoryId=10&maxResults=25&q=${encode("${source.title} ${source.queryArtist}")}",
            mapOf("X-Goog-Api-Key" to apiKey),
        ) ?: return null
        val ids = search.array("items").orEmpty().mapNotNull { it.objectAt("id")?.string("videoId") }
        if (ids.isEmpty()) return null
        val details = getJson(
            "https://www.googleapis.com/youtube/v3/videos?part=snippet,contentDetails&id=${encode(ids.joinToString(","))}",
            mapOf("X-Goog-Api-Key" to apiKey),
        ) ?: return null
        val best = details.array("items").orEmpty().mapNotNull { item ->
            val id = item.string("id") ?: return@mapNotNull null
            val snippet = item.objectAt("snippet") ?: return@mapNotNull null
            val title = snippet.string("title") ?: return@mapNotNull null
            val artist = snippet.string("channelTitle") ?: return@mapNotNull null
            val durationMs = item.objectAt("contentDetails")?.string("duration")
                ?.let { runCatching { java.time.Duration.parse(it).toMillis() }.getOrNull() }
            if (!isVerifiedMetadataMatch(source, title, artist, durationMs)) return@mapNotNull null
            val host = if (target == StreamingPlatform.YOUTUBE_MUSIC) "music.youtube.com" else "www.youtube.com"
            Candidate("https://$host/watch?v=$id", title, artist, score(source, title, artist, durationMs), false)
        }.maxByOrNull { it.score } ?: return null
        return ResolvedLink(target, best.url, best.title, best.artist, true, "metadata_verified", name)
    }

    private suspend fun musicBrainzGetJson(url: String): JsonObject? {
        companionMusicBrainzMutex.withLock {
            val now = System.nanoTime()
            val waitNanos = companionMusicBrainzNextRequestNanos - now
            if (waitNanos > 0L) {
                val waitMillis = (waitNanos + 999_999L) / 1_000_000L
                delay(waitMillis)
            }
            companionMusicBrainzNextRequestNanos =
                System.nanoTime() + MUSICBRAINZ_REQUEST_INTERVAL_NANOS
        }
        return getJson(url)
    }

    private suspend fun getJson(
        url: String,
        headers: Map<String, String> = emptyMap()
    ): JsonObject? {
        val response = http.call(
            HttpRequest(
                method = "GET",
                url = url,
                headers = mapOf(
                    "Accept" to "application/json",
                    "User-Agent" to "MochyMusic/1.0 (native link resolver)"
                ) + headers,
            ),
        )

        if (response.code !in 200..299) {
            if (context?.dataStore?.get(ResolverDiagnosticsKey, false) == true) {
                val where = runCatching {
                    URI(url).let { it.host + it.path }
                }.getOrDefault("?")

                Timber.tag("LinkResolver").w(
                    "Native lookup got HTTP %d from %s",
                    response.code,
                    where
                )
            }
            return null
        }

        return parseObject(response.body)
    }

    private suspend fun spotifyToken(): String? = credentials.spotifyAccessToken?.takeIf { it.isNotBlank() }
        ?: try { context?.let { NativeProviderOAuth.accessToken(it, NativeProviderOAuth.Provider.SPOTIFY) } }
        catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    private suspend fun tidalToken(): String? = credentials.tidalAccessToken?.takeIf { it.isNotBlank() }
        ?: try { context?.let { NativeProviderOAuth.accessToken(it, NativeProviderOAuth.Provider.TIDAL) } }
        catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    private fun String.normalizeIsrc(): String? = uppercase(Locale.ROOT)
        .filter(Char::isLetterOrDigit)
        .takeIf { it.matches(Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")) }

    private fun isVerifiedRecordingMatch(
        source: TrackMetadata,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationMs: Long?,
        candidateIsrc: String?,
    ): Boolean {
        if (hasVersionConflict(source.title, candidateTitle)) return false
        if (source.isrc != null && candidateIsrc != null) {
            if (candidateIsrc != source.isrc) return false
            // ISRC is strong recording evidence, but never overrides an explicit version conflict.
            return true
        }
        return isVerifiedMetadataMatch(source, candidateTitle, candidateArtist, candidateDurationMs)
    }

    private fun isVerifiedPandoraMatch(
        source: TrackMetadata,
        title: String,
        artist: String,
        durationMs: Long?,
        candidateIsrc: String?,
    ): Boolean = isVerifiedRecordingMatch(source, title, artist, durationMs, candidateIsrc)

    /** Shared exact-match policy for providers without a usable matching ISRC. */
    private fun isVerifiedMetadataMatch(
        source: TrackMetadata,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationMs: Long?,
    ): Boolean {
        if (hasVersionConflict(source.title, candidateTitle)) return false
        val sourceDuration = source.durationMs ?: return false
        val targetDuration = candidateDurationMs ?: return false
        val tolerance = if (matchingAccuracy == MatchingAccuracy.STRICT) 3_000L else 8_000L
        if (kotlin.math.abs(sourceDuration - targetDuration) > tolerance) return false
        return if (matchingAccuracy == MatchingAccuracy.STRICT) {
            sameTitle(source.title, candidateTitle) && TrackMatching.artistsMatchStrict(source.artist, candidateArtist)
        } else {
            TrackMatching.titlesSimilar(source.title, candidateTitle) && TrackMatching.artistsMatch(source.artist, candidateArtist)
        }
    }

    private fun score(source: TrackMetadata, title: String, artist: String, durationMs: Long?): Double {
        if (hasVersionConflict(source.title, title)) return 0.0
        val titleScore = similarity(TrackMatching.canonicalTitle(source.title), TrackMatching.canonicalTitle(title))
        val artistScore = if (TrackMatching.artistsMatch(source.artist, artist)) 1.0 else similarity(normalize(source.artist), normalize(artist))
        val durationScore = if (source.durationMs != null && durationMs != null) {
            val difference = kotlin.math.abs(source.durationMs - durationMs)
            when {
                difference <= 3_000L -> 1.0
                difference <= 8_000L -> 0.9
                difference <= 15_000L -> 0.65
                else -> 0.0
            }
        } else {
            // Duration is optional in oEmbed; do not invent a duration match.
            0.75
        }
        return titleScore * 0.55 + artistScore * 0.35 + durationScore * 0.10
    }

    private fun hasVersionConflict(source: String, candidate: String): Boolean {
        val markers = listOf(
            "live", "remix", "acoustic", "instrumental", "karaoke",
            "sped up", "slowed", "demo", "radio edit",
        )
        val left = normalize(source)
        val right = normalize(candidate)
        return markers.any { marker ->
            (" $marker " in " $left ") != (" $marker " in " $right ")
        }
    }

    private fun normalize(value: String): String = TrackMatching.normalize(value)

    private fun sameTitle(left: String, right: String): Boolean =
        TrackMatching.canonicalTitle(left) == TrackMatching.canonicalTitle(right)

    private fun similarity(left: String, right: String): Double {
        if (left.isBlank() || right.isBlank()) return 0.0
        if (left == right) return 1.0
        val a = left.split(' ').toSet()
        val b = right.split(' ').toSet()
        return (a intersect b).size.toDouble() / (a union b).size.toDouble()
    }

    private fun searchUrl(target: StreamingPlatform, title: String, artist: String): String {
        val query = encode(listOf(title, artist).filter { it.isNotBlank() }.joinToString(" "))
        return when (target) {
            // Spotify treats this path as a search query. URLEncoder's '+' is a form-body
            // encoding and can be interpreted literally in a URL path, so use %20 for spaces.
            StreamingPlatform.SPOTIFY -> "https://open.spotify.com/search/results/${encodePath("$title $artist")}"
            StreamingPlatform.APPLE_MUSIC -> "https://music.apple.com/us/search?term=$query"
            StreamingPlatform.YOUTUBE_MUSIC -> "https://music.youtube.com/search?q=$query"
            StreamingPlatform.YOUTUBE -> "https://www.youtube.com/results?search_query=$query"
            StreamingPlatform.SOUNDCLOUD -> "https://soundcloud.com/search/sounds?q=$query"
            StreamingPlatform.BEATPORT -> "https://www.beatport.com/search/tracks?q=$query"
            StreamingPlatform.BANDCAMP -> "https://bandcamp.com/search?q=$query"
            StreamingPlatform.AMAZON_MUSIC -> "https://music.amazon.com/search/$query"
            StreamingPlatform.TIDAL -> "https://listen.tidal.com/search?q=$query"
            StreamingPlatform.DEEZER -> "https://www.deezer.com/search/$query"
            StreamingPlatform.PANDORA -> "https://www.pandora.com/search?searchTerm=$query"
        }
    }

    private fun parseObject(body: String): JsonObject? =
        runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()

    private fun isSafeLink(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.userInfo == null
    }.getOrDefault(false)

    private fun isPandoraLink(value: String): Boolean = isSafeLink(value) && runCatching {
        val host = URI(value).host.lowercase(Locale.ROOT)
        host == "pandora.com" || host.endsWith(".pandora.com")
    }.getOrDefault(false)

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
    private fun encodePath(value: String): String = encode(value).replace("+", "%20")

    private fun queryValue(query: String?, key: String): String? =
        query?.split('&')?.firstNotNullOfOrNull { part ->
            val pair = part.split('=', limit = 2)
            if (pair.size == 2 && URLDecoder.decode(pair[0], Charsets.UTF_8.name()) == key) {
                URLDecoder.decode(pair[1], Charsets.UTF_8.name())
            } else {
                null
            }
        }

    private data class TrackMetadata(val title: String, val artist: String, val durationMs: Long?, val isrc: String? = null) {
        /** The lead artist, which is what a catalog search wants; a credit like "A, B" finds fewer songs. */
        val queryArtist: String get() = TrackMatching.primaryArtistRaw(artist)
    }
    private data class Candidate(val url: String, val title: String, val artist: String, val score: Double, val isrcMatched: Boolean = false)

    private fun JsonElement.string(key: String): String? =
        runCatching { this.jsonObject[key]?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonElement.long(key: String): Long? = string(key)?.toLongOrNull()
    private fun JsonElement.objectAt(key: String): JsonObject? = runCatching { this.jsonObject[key]?.jsonObject }.getOrNull()
    private fun JsonObject.array(key: String): JsonArray? = runCatching { this[key]?.jsonArray }.getOrNull()

    companion object {
        // MusicBrainz asks clients to keep requests at or below one per second.
        private const val MUSICBRAINZ_REQUEST_INTERVAL_NANOS = 1_100_000_000L
        private val companionMusicBrainzMutex = Mutex()
        private var companionMusicBrainzNextRequestNanos = 0L

        // catalogs round durations to whole seconds, so two honest listings can differ by a couple of seconds
        private const val DURATION_TOLERANCE_MS = 3_000L
    }
}
