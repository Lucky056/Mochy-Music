package com.mochyy.mochymusic.linkresolver

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.datastore.preferences.core.edit
import com.mochyy.mochymusic.constants.NativeSoundCloudClientIdKey
import com.mochyy.mochymusic.constants.NativeSoundCloudClientSecretKey
import com.mochyy.mochymusic.constants.NativeSoundCloudAccessTokenKey
import com.mochyy.mochymusic.constants.NativeSoundCloudRefreshTokenKey
import com.mochyy.mochymusic.constants.NativeSoundCloudOAuthStateKey
import com.mochyy.mochymusic.constants.NativeSoundCloudOAuthVerifierKey
import com.mochyy.mochymusic.constants.NativeSoundCloudTokenExpiryKey
import com.mochyy.mochymusic.constants.NativeSpotifyClientIdKey
import com.mochyy.mochymusic.constants.NativeSpotifyAccessTokenKey
import com.mochyy.mochymusic.constants.NativeSpotifyRefreshTokenKey
import com.mochyy.mochymusic.constants.NativeSpotifyOAuthStateKey
import com.mochyy.mochymusic.constants.NativeSpotifyOAuthVerifierKey
import com.mochyy.mochymusic.constants.NativeSpotifyTokenExpiryKey
import com.mochyy.mochymusic.constants.NativeSpotifyAccountNameKey
import com.mochyy.mochymusic.constants.NativeTidalClientIdKey
import com.mochyy.mochymusic.constants.NativeTidalAccessTokenKey
import com.mochyy.mochymusic.constants.NativeTidalRefreshTokenKey
import com.mochyy.mochymusic.constants.NativeTidalOAuthStateKey
import com.mochyy.mochymusic.constants.NativeTidalOAuthVerifierKey
import com.mochyy.mochymusic.constants.NativeTidalTokenExpiryKey
import com.mochyy.mochymusic.utils.dataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/** First-party OAuth Authorization Code + PKCE for Native catalog providers. */
object NativeProviderOAuth {
    enum class Provider(val id: String, val authUrl: String, val tokenUrl: String, val redirect: String) {
        SPOTIFY("spotify", "https://accounts.spotify.com/authorize", "https://accounts.spotify.com/api/token", "mochy-native://oauth/spotify"),
        TIDAL("tidal", "https://login.tidal.com/authorize", "https://auth.tidal.com/v1/oauth2/token", "mochy-native://oauth/tidal"),
        // SoundCloud's current token endpoint requires the user's own app client_secret even with PKCE.
        SOUNDCLOUD("soundcloud", "https://secure.soundcloud.com/authorize", "https://secure.soundcloud.com/oauth/token", "mochy-native://oauth/soundcloud"),
    }

    data class Account(val connected: Boolean, val expiresAt: Long)
    private val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build() }
    private fun accessKey(provider: Provider) = when (provider) {
        Provider.SPOTIFY -> NativeSpotifyAccessTokenKey
        Provider.TIDAL -> NativeTidalAccessTokenKey
        Provider.SOUNDCLOUD -> NativeSoundCloudAccessTokenKey
    }
    private fun refreshKey(provider: Provider) = when (provider) {
        Provider.SPOTIFY -> NativeSpotifyRefreshTokenKey
        Provider.TIDAL -> NativeTidalRefreshTokenKey
        Provider.SOUNDCLOUD -> NativeSoundCloudRefreshTokenKey
    }
    private fun stateKey(provider: Provider) = when (provider) {
        Provider.SPOTIFY -> NativeSpotifyOAuthStateKey
        Provider.TIDAL -> NativeTidalOAuthStateKey
        Provider.SOUNDCLOUD -> NativeSoundCloudOAuthStateKey
    }
    private fun verifierKey(provider: Provider) = when (provider) {
        Provider.SPOTIFY -> NativeSpotifyOAuthVerifierKey
        Provider.TIDAL -> NativeTidalOAuthVerifierKey
        Provider.SOUNDCLOUD -> NativeSoundCloudOAuthVerifierKey
    }
    private fun expiryKey(provider: Provider) = when (provider) {
        Provider.SPOTIFY -> NativeSpotifyTokenExpiryKey
        Provider.TIDAL -> NativeTidalTokenExpiryKey
        Provider.SOUNDCLOUD -> NativeSoundCloudTokenExpiryKey
    }

    suspend fun start(context: Context, provider: Provider) {
        val prefs = context.applicationContext.dataStore.data
        val values = prefs.first()
        val clientId = when (provider) {
            Provider.SPOTIFY -> values[NativeSpotifyClientIdKey]
            Provider.TIDAL -> values[NativeTidalClientIdKey]
            Provider.SOUNDCLOUD -> values[NativeSoundCloudClientIdKey]
        }?.trim().orEmpty()
        require(clientId.isNotEmpty()) { "Enter your provider Client ID first." }
        if (provider == Provider.SOUNDCLOUD) {
            require(!values[NativeSoundCloudClientSecretKey].isNullOrBlank()) {
                "SoundCloud requires your own app Client Secret. Mochy does not provide a shared secret."
            }
        }
        val state = randomUrlSafe(32)
        val verifier = randomUrlSafe(64)
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
        )
        context.applicationContext.dataStore.edit {
            it[stateKey(provider)] = state
            it[verifierKey(provider)] = verifier
        }
        val auth = Uri.parse(provider.authUrl).buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", provider.redirect)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .apply {
                if (provider == Provider.SPOTIFY) appendQueryParameter("scope", "user-read-private")
                if (provider == Provider.TIDAL) appendQueryParameter("scope", "r_usr")
                if (provider == Provider.SOUNDCLOUD) appendQueryParameter("display", "popup")
            }
            .build()
        context.startActivity(Intent(Intent.ACTION_VIEW, auth).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Returns true only for this app's OAuth callback URI. */
    suspend fun handleCallback(context: Context, uri: Uri): Boolean {
        if (uri.scheme != "mochy-native" || uri.host != "oauth") return false
        val provider = Provider.entries.firstOrNull { it.id == uri.pathSegments.firstOrNull() } ?: return false
        val store = context.applicationContext.dataStore
        val saved = store.data.first()
        val expectedState = saved[stateKey(provider)]
        val verifier = saved[verifierKey(provider)]
        val returnedState = uri.getQueryParameter("state")
        val code = uri.getQueryParameter("code")
        // Consume state before network I/O so a callback cannot be replayed.
        store.edit { it.remove(stateKey(provider)); it.remove(verifierKey(provider)) }
        require(!expectedState.isNullOrBlank() && expectedState == returnedState) { "OAuth state did not match; authorization was cancelled." }
        if (uri.getQueryParameter("error") != null) throw IllegalStateException("Provider authorization was declined: ${uri.getQueryParameter("error")}")
        require(!code.isNullOrBlank() && !verifier.isNullOrBlank()) { "Provider did not return an authorization code." }
        val clientId = when (provider) {
            Provider.SPOTIFY -> saved[NativeSpotifyClientIdKey]
            Provider.TIDAL -> saved[NativeTidalClientIdKey]
            Provider.SOUNDCLOUD -> saved[NativeSoundCloudClientIdKey]
        }.orEmpty()
        val formBuilder = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", clientId)
            .add("code", code)
            .add("redirect_uri", provider.redirect)
            .add("code_verifier", verifier)
        if (provider == Provider.SOUNDCLOUD) {
            val secret = saved[NativeSoundCloudClientSecretKey].orEmpty()
            require(secret.isNotBlank()) { "SoundCloud requires your own application Client Secret for token exchange. Mochy never supplies a shared secret." }
            formBuilder.add("client_secret", secret)
        }
        val form = formBuilder.build()
        val json = postToken(provider, form)
        saveTokens(store, provider, json)
        if (provider == Provider.SPOTIFY) {
            // Profile lookup is display-only; a profile endpoint failure must not undo OAuth success.
            runCatching { saveSpotifyAccountName(store, json.optString("access_token")) }
        }
        return true
    }

    suspend fun accessToken(context: Context, provider: Provider): String? = withContext(Dispatchers.IO) {
        val store = context.applicationContext.dataStore
        val prefs = store.data.first()
        val access = prefs[accessKey(provider)].orEmpty()
        val expiresAt = prefs[expiryKey(provider)].orEmpty().toLongOrNull() ?: 0L
        if (access.isBlank()) return@withContext null
        if (expiresAt == 0L || System.currentTimeMillis() < expiresAt - 60_000L) return@withContext access
        val refresh = prefs[refreshKey(provider)].orEmpty()
        if (refresh.isBlank()) return@withContext null
        val clientId = when (provider) {
            Provider.SPOTIFY -> prefs[NativeSpotifyClientIdKey]
            Provider.TIDAL -> prefs[NativeTidalClientIdKey]
            Provider.SOUNDCLOUD -> prefs[NativeSoundCloudClientIdKey]
        }.orEmpty()
        val refreshForm = FormBody.Builder().add("grant_type", "refresh_token").add("client_id", clientId).add("refresh_token", refresh)
        if (provider == Provider.SOUNDCLOUD) refreshForm.add("client_secret", prefs[NativeSoundCloudClientSecretKey].orEmpty())
        val form = refreshForm.build()
        val json = postToken(provider, form)
        saveTokens(store, provider, json)
        json.optString("access_token").takeIf { it.isNotBlank() }
    }

    suspend fun disconnect(context: Context, provider: Provider) {
        context.applicationContext.dataStore.edit {
            it.remove(accessKey(provider)); it.remove(refreshKey(provider)); it.remove(expiryKey(provider))
            it.remove(stateKey(provider)); it.remove(verifierKey(provider))
            if (provider == Provider.SPOTIFY) it.remove(NativeSpotifyAccountNameKey)
        }
    }

    private suspend fun postToken(provider: Provider, body: FormBody): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(provider.tokenUrl).post(body)
            .header("Accept", "application/json")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .build()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException("${provider.id} token request failed (${response.code}). Check app registration and redirect URI.")
            JSONObject(raw)
        }
    }

    private suspend fun saveTokens(store: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>, provider: Provider, json: JSONObject) {
        val access = json.optString("access_token")
        require(access.isNotBlank()) { "Provider returned no access token." }
        val expires = json.optLong("expires_in", 0L).let { if (it > 0) System.currentTimeMillis() + it * 1000 else 0L }
        store.edit {
            if (provider == Provider.SPOTIFY) it.remove(NativeSpotifyAccountNameKey)
            it[accessKey(provider)] = access
            json.optString("refresh_token").takeIf(String::isNotBlank)?.let { token -> it[refreshKey(provider)] = token }
            it[expiryKey(provider)] = expires.toString()
        }
    }

    private suspend fun saveSpotifyAccountName(
        store: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>,
        accessToken: String,
    ) = withContext(Dispatchers.IO) {
        if (accessToken.isBlank()) return@withContext
        val request = Request.Builder()
            .url("https://api.spotify.com/v1/me")
            .get()
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .build()
        val accountName = runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val profile = JSONObject(response.body?.string().orEmpty())
                profile.optString("display_name").takeIf { it.isNotBlank() }
                    ?: profile.optString("id").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
        if (!accountName.isNullOrBlank()) {
            store.edit { it[NativeSpotifyAccountNameKey] = accountName }
        }
    }

    private fun randomUrlSafe(bytes: Int): String {
        val data = ByteArray(bytes).also(SecureRandom()::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data)
    }
}
