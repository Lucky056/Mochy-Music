// LinkResolver.kt

package com.mochyy.mochymusic.linkresolver

/** Streaming services a track can be resolved to. [id] is the API identifier used by compatible external resolvers. */
enum class StreamingPlatform(val id: String, val label: String) {
    SPOTIFY("spotify", "Spotify"),
    APPLE_MUSIC("appleMusic", "Apple Music"),
    YOUTUBE_MUSIC("youtubeMusic", "YouTube Music"),
    YOUTUBE("youtube", "YouTube"),
    SOUNDCLOUD("soundcloud", "SoundCloud"),
    BEATPORT("beatport", "Beatport"),
    BANDCAMP("bandcamp", "Bandcamp"),
    AMAZON_MUSIC("amazonMusic", "Amazon Music"),
    TIDAL("tidal", "Tidal"),
    DEEZER("deezer", "Deezer"),
    PANDORA("pandora", "Pandora"),
}

/**
 * One destination link. [exact] is false when the resolver could only hand back a search page on the
 * platform search page (native or external), so the session keeps looking and only returns it as a last resort.
 */
data class ResolvedLink(
    val platform: StreamingPlatform,
    val url: String,
    val title: String?,
    val artist: String?,
    val exact: Boolean,
    val via: String?,
    val resolver: String,
)

class ResolveException(val kind: Kind, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Kind { NETWORK, TIMEOUT, HTTP, INVALID_RESPONSE, NOT_FOUND }
}

/** A service that turns a track link into a link on another platform. Implementations throw [ResolveException]. */
interface LinkResolver {
    val name: String

    suspend fun resolve(sourceUrl: String, target: StreamingPlatform): ResolvedLink
}

// only https links are accepted from a resolver, so a custom endpoint can't hand back intent: or javascript: URLs
internal fun isSafeLink(url: String): Boolean {
    if (!url.startsWith("https://", ignoreCase = true)) return false
    val host = runCatching { java.net.URI(url).host }.getOrNull()
    return !host.isNullOrBlank()
}
