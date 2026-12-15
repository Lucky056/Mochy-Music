// TrackMatching.kt

package com.mochyy.mochymusic.linkresolver

import java.text.Normalizer
import java.util.Locale

/** What Mochy already knows about the song being shared, so the resolver doesn't have to re-read it from a URL. */
data class SourceHint(val title: String, val artists: List<String>, val durationMs: Long?)

/** Text helpers for comparing the same recording as two catalogs spell it. No Android dependencies. */
internal object TrackMatching {
    private val bracketNoise = Regex(
        """\s*[\(\[]\s*(?:feat(?:uring)?\.?|ft\.?|with)(?=\s)[^\)\]]*[\)\]]|\s*[\(\[]\s*(?:\d{4}\s+)?remaster(?:ed)?[^\)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val dashNoise = Regex(
        """\s+[-–—]\s+(?:(?:\d{4}\s+)?remaster(?:ed)?.*|(?:feat(?:uring)?\.?|ft\.?)\s.*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val artistSplit = Regex(
        """\s*(?:,|&|;|/|\s+x\s+|\s+and\s+|\s+(?:feat\.?|ft\.?|featuring|with)\s+)\s*""",
        RegexOption.IGNORE_CASE,
    )

    /** Lowercases and folds Latin accents without deleting combining marks used by scripts such as Devanagari. */
    fun normalize(value: String): String {
        val decomposed = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        val normalized = StringBuilder()
        var previousBaseWasLatin = false
        decomposed.codePoints().forEach { codePoint ->
            val type = Character.getType(codePoint)
            val isMark = type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
            when {
                isMark -> if (!previousBaseWasLatin) normalized.appendCodePoint(codePoint)
                Character.isLetterOrDigit(codePoint) -> {
                    normalized.appendCodePoint(codePoint)
                    previousBaseWasLatin = Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN
                }
                else -> {
                    normalized.append(' ')
                    previousBaseWasLatin = false
                }
            }
        }
        return normalized.toString().trim().replace(Regex("\\s+"), " ")
    }

    /** The title with "(feat. X)" and remaster suffixes removed, normalized. Live, remix and similar stay. */
    fun canonicalTitle(title: String): String {
        var cleaned = title
        while (true) {
            val next = bracketNoise.replace(cleaned, "")
            if (next == cleaned) break
            cleaned = next
        }
        cleaned = dashNoise.replace(cleaned, "")
        return normalize(cleaned.ifBlank { title })
    }

    /** Credited artists as written, in order: "A, B & C" gives A, B, C. */
    fun splitArtists(artist: String): List<String> =
        artist.split(artistSplit).map { it.trim() }.filter { it.isNotEmpty() }

    /** The first credited artist as written, for search queries. */
    fun primaryArtistRaw(artist: String): String = splitArtists(artist).firstOrNull() ?: artist.trim()

    private fun artistNames(artist: String): List<String> =
        splitArtists(artist).map(::normalize).filter { it.isNotEmpty() }

    /** Strict credit comparison for verification; unlike [artistsMatch], no lead-artist-only overlap is accepted. */
    fun artistsMatchStrict(left: String, right: String): Boolean {
        val a = artistNames(left).toSet()
        val b = artistNames(right).toSet()
        return a.isNotEmpty() && b.isNotEmpty() && a == b
    }

    /** True when the two credits share their lead artist, however each catalog lists the guests. */
    fun artistsMatch(left: String, right: String): Boolean {
        if (normalize(left).let { it.isNotEmpty() && it == normalize(right) }) return true
        val a = artistNames(left)
        val b = artistNames(right)
        if (a.isEmpty() || b.isEmpty()) return false
        return a.first() in b || b.first() in a
    }

    /** A loose sanity check, used only to reject an external answer that is plainly another song. */
    fun titlesCompatible(left: String, right: String): Boolean {
        val a = canonicalTitle(left)
        val b = canonicalTitle(right)
        if (a.isEmpty() || b.isEmpty()) return false
        return a == b || (minOf(a.length, b.length) >= 5 && (a in b || b in a))
    }
}
