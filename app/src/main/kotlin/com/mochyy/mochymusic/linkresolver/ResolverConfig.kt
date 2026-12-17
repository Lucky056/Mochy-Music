// ResolverConfig.kt

package com.mochyy.mochymusic.linkresolver

import android.content.Context
import com.mochyy.mochymusic.constants.NativeKurlAccessTokenKey
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/** One entry in the user's resolver list; list order is priority. */
@Serializable
data class ResolverConfig(
    val id: String,
    val name: String,
    val endpoint: String,
    val enabled: Boolean = true,
    val builtIn: Boolean = false,
)

object ResolverConfigs {
    const val NATIVE_ID = "mochy-native"
    const val KURL_ID = "kurl"
    private const val LEGACY_PUBLIC_KURL_ENDPOINT = "https://kurl-api.fromlost.com"
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /** Fresh installs use the on-device resolver only; external Workers are added by the user. */
    fun defaults(): List<ResolverConfig> = listOf(
        ResolverConfig(NATIVE_ID, "Mochy Native", "", enabled = true, builtIn = true),
    )

    // Keep Native first while preserving its saved enabled state and personal endpoints.
    fun decode(stored: String): List<ResolverConfig> {
        val nativeDefault = defaults().first()
        if (stored.isBlank()) return defaults()

        val saved = runCatching { json.decodeFromString<List<ResolverConfig>>(stored) }.getOrNull()
            ?: return defaults()
        val savedNative = saved.firstOrNull { it.id == NATIVE_ID }
        val native = savedNative?.copy(
            name = nativeDefault.name,
            endpoint = "",
            enabled = savedNative.enabled,
            builtIn = true,
        ) ?: nativeDefault
        val custom = saved.filterNot { it.id == NATIVE_ID }
            .filter { config ->
                config.id.isNotBlank() && KurlResolver.normalizeEndpoint(config.endpoint) != null
            }
            .filterNot { it.endpoint.trimEnd('/').equals(LEGACY_PUBLIC_KURL_ENDPOINT, ignoreCase = true) }
            .map { config ->
                config.copy(
                    id = if (config.id == KURL_ID) "custom-kurl" else config.id,
                    endpoint = KurlResolver.normalizeEndpoint(config.endpoint)!!,
                    builtIn = false,
                )
            }
        return listOf(native) + custom
    }

    fun encode(list: List<ResolverConfig>): String = json.encodeToString(list)

    /** A new optional Kurl-compatible endpoint, or null when [endpoint] isn't a usable HTTPS address. */
    fun custom(endpoint: String): ResolverConfig? {
        val normalized = KurlResolver.normalizeEndpoint(endpoint) ?: return null
        val name = runCatching { java.net.URI(normalized).host }.getOrNull() ?: "Custom"
        return ResolverConfig("custom-${UUID.randomUUID()}", name, normalized)
    }

    fun build(config: ResolverConfig, http: HttpTransport, context: Context? = null): LinkResolver = when (config.id) {
        NATIVE_ID -> MochyNativeResolver(http, context)
        else -> {
            val verifier = MochyNativeResolver(http, context)
            val token = context?.dataStore?.get(NativeKurlAccessTokenKey, "")
            KurlResolver(config.name, config.endpoint, http, verifier::verifyExternalMatch, token)
        }
    }
}
