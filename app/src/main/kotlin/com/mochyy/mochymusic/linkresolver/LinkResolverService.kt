// LinkResolverService.kt

package com.mochyy.mochymusic.linkresolver

import android.content.Context
import com.mochyy.mochymusic.constants.AllowApproximateResultsKey
import com.mochyy.mochymusic.constants.IsrcFirstMatchingKey
import com.mochyy.mochymusic.constants.LinkResolverFallbackDelaySecondsKey
import com.mochyy.mochymusic.constants.LinkResolversKey
import com.mochyy.mochymusic.constants.NativeKurlAccessTokenKey
import com.mochyy.mochymusic.constants.ResolverDiagnosticsKey
import com.mochyy.mochymusic.constants.StrictRecordingVerificationKey
import com.mochyy.mochymusic.constants.MatchingAccuracyKey
import com.mochyy.mochymusic.constants.UseResolutionCacheKey
import com.mochyy.mochymusic.constants.VersionDetectionKey
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get
import kotlinx.coroutines.CancellationException
import timber.log.Timber

/** Builds resolver sessions from saved settings and keeps a small per-track cache. */
object LinkResolverService {
    private const val MAX_SESSIONS = 6
    private const val SAMPLE_TRACK = "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC"
    private const val NATIVE_SAMPLE_TRACK = "https://www.deezer.com/track/3135556"
    private val transport by lazy { OkHttpTransport() }
    private val sessions = object : LinkedHashMap<String, ResolverSession>(MAX_SESSIONS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ResolverSession>?) = size > MAX_SESSIONS
    }

    fun configs(context: Context): List<ResolverConfig> =
        ResolverConfigs.decode(context.dataStore.get(LinkResolversKey, ""))

    /** Native always runs first; each configured Kurl endpoint runs only after Native finishes or times out. */
    @Synchronized
    fun session(context: Context, sourceUrl: String, hint: SourceHint? = null): ResolverSession {
        val enabled = configs(context).filter { it.enabled }
        val nativeTimeout = context.dataStore.get(LinkResolverFallbackDelaySecondsKey, 8).coerceIn(1, 10)
        val allowApproximate = context.dataStore.get(AllowApproximateResultsKey, false)
        val cacheEnabled = context.dataStore.get(UseResolutionCacheKey, true)
        val accuracy = context.dataStore.get(MatchingAccuracyKey)
            ?: if (context.dataStore.get(StrictRecordingVerificationKey, true)) "STRICT" else "BALANCED"
        val isrcFirst = context.dataStore.get(IsrcFirstMatchingKey, true)
        val versionDetection = context.dataStore.get(VersionDetectionKey, true)
        val kurlTokenHash = context.dataStore.get(NativeKurlAccessTokenKey, "").hashCode()
        val key = listOf(
            ResolverConfigs.encode(enabled), nativeTimeout, allowApproximate, accuracy,
            isrcFirst, versionDetection, kurlTokenHash, sourceUrl, hint,
        ).joinToString("|")
        val create = {
            ResolverSession(
                enabled.map { ResolverConfigs.build(it, transport, context) },
                sourceUrl,
                fallbackDelayMs = nativeTimeout * 1_000L,
                allowApproximateResults = allowApproximate,
                hint = hint,
            )
        }
        return if (cacheEnabled) sessions.getOrPut(key, create) else {
            sessions.clear()
            create()
        }
    }

    /** Checks that a resolver endpoint responds with a safe HTTPS result. */
    suspend fun test(context: Context, config: ResolverConfig): Boolean = try {
        val sample = if (config.id == ResolverConfigs.NATIVE_ID) NATIVE_SAMPLE_TRACK else SAMPLE_TRACK
        // Deezer is public and needs no optional credentials, making it a reliable Native smoke test.
        val target = if (config.id == ResolverConfigs.NATIVE_ID) StreamingPlatform.DEEZER else StreamingPlatform.TIDAL
        val result = ResolverConfigs.build(config, transport, context).resolve(sample, target)
        if (config.id == ResolverConfigs.NATIVE_ID) result.exact else isSafeLink(result.url)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (context.dataStore.get(ResolverDiagnosticsKey, false)) {
            Timber.tag("LinkResolver").w(e, "Test failed for %s", config.name)
        }
        false
    }

    fun logFailure(context: Context, failure: ResolveFailure) {
        if (context.dataStore.get(ResolverDiagnosticsKey, false)) {
            Timber.tag("LinkResolver").w(failure, "Every resolver failed")
        }
    }
}
