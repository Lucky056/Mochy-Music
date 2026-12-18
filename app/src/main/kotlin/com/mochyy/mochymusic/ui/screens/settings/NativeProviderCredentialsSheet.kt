package com.mochyy.mochymusic.ui.screens.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.constants.NativeSpotifyAccessTokenKey
import com.mochyy.mochymusic.constants.NativeSpotifyClientIdKey
import com.mochyy.mochymusic.constants.NativeSpotifyRefreshTokenKey
import com.mochyy.mochymusic.constants.NativeSpotifyTokenExpiryKey
import com.mochyy.mochymusic.constants.NativeSpotifyAccountNameKey
import com.mochyy.mochymusic.constants.InnerTubeCookieKey
import com.mochyy.mochymusic.constants.NativeTidalAccessTokenKey
import com.mochyy.mochymusic.constants.NativeTidalClientIdKey
import com.mochyy.mochymusic.constants.NativeYouTubeApiKey
import com.mochyy.mochymusic.linkresolver.NativeProviderOAuth
import com.mochyy.mochymusic.linkresolver.StreamingPlatform
import com.mochyy.mochymusic.module.catalog.hasYouTubeAuthCookie
import com.mochyy.mochymusic.ui.component.LocalZoomOutOverlayState
import com.mochyy.mochymusic.ui.component.PopupSheetHandle
import com.mochyy.mochymusic.ui.component.PopupSheetState
import com.mochyy.mochymusic.ui.component.SheetPillButton
import com.mochyy.mochymusic.ui.player.menu.MenuRowSurface
import com.mochyy.mochymusic.ui.screens.devices.SheetTitle
import com.mochyy.mochymusic.utils.rememberPreference
import kotlinx.coroutines.launch

private val nativeCredentialProviders = listOf(
    StreamingPlatform.SPOTIFY,
    StreamingPlatform.TIDAL,
    StreamingPlatform.YOUTUBE_MUSIC,
    StreamingPlatform.YOUTUBE,
)

/** Provider directory. Each provider opens its own graphical configuration page. */
fun PopupSheetState.showNativeProviderCredentialsSheet() {
    var handle: PopupSheetHandle? = null
    handle = showWithHandle(
        buttonBar = { SheetPillButton(text = "Done", onClick = { handle?.dismiss() }) },
        tag = "mochy-native-provider-connections",
    ) {
        val overlay = LocalZoomOutOverlayState.current
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            SheetTitle("Provider connections")
            Text(
                "Credentials are optional. Every provider stays available in the share menu even when you skip setup.",
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 13.sp,
            )
            nativeCredentialProviders.forEach { provider ->
                ProviderConnectionRow(provider) { overlay.showNativeProviderCredentialSheet(provider) }
            }
        }
    }
}

private fun PopupSheetState.showNativeProviderCredentialSheet(provider: StreamingPlatform) {
    var handle: PopupSheetHandle? = null
    handle = showWithHandle(
        buttonBar = { SheetPillButton(text = "Done", onClick = { handle?.dismiss() }) },
        tag = "mochy-native-provider-${provider.id}",
    ) {
        NativeProviderCredentialsContent(provider)
    }
}

@Composable
private fun ProviderConnectionRow(provider: StreamingPlatform, onClick: () -> Unit) {
    val description = when (provider) {
        StreamingPlatform.SPOTIFY -> "Optional Spotify developer app and account connection"
        StreamingPlatform.APPLE_MUSIC -> "Public catalog lookup; no setup required"
        StreamingPlatform.DEEZER -> "Available without a user API key"
        StreamingPlatform.TIDAL -> "Optional TIDAL developer app and account connection"
        StreamingPlatform.SOUNDCLOUD -> "Search link or configured Kurl fallback"
        StreamingPlatform.YOUTUBE_MUSIC -> "Optional YouTube Data API key; Mochy's catalog is tried first"
        StreamingPlatform.YOUTUBE -> "Optional YouTube Data API key for verified video matches"
        StreamingPlatform.PANDORA -> "No key; uses an undocumented public catalog adapter"
        else -> "Search-link destination"
    }
    val actionLabel = when (provider) {
        StreamingPlatform.DEEZER -> "Available"
        StreamingPlatform.APPLE_MUSIC, StreamingPlatform.SOUNDCLOUD -> "No setup"
        StreamingPlatform.PANDORA -> "Details"
        StreamingPlatform.AMAZON_MUSIC, StreamingPlatform.BEATPORT, StreamingPlatform.BANDCAMP -> "Search only"
        else -> "Configure"
    }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MenuRowSurface)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(provider.label, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(actionLabel, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
        }
        Text(description, color = Color.White.copy(alpha = 0.58f), fontSize = 12.sp)
    }
}

@Composable
private fun NativeProviderCredentialsContent(provider: StreamingPlatform) {
    val context = LocalContext.current
    var spotifyClientId by rememberPreference(NativeSpotifyClientIdKey, "")
    var spotifyToken by rememberPreference(NativeSpotifyAccessTokenKey, "")
    val spotifyRefreshToken by rememberPreference(NativeSpotifyRefreshTokenKey, "")
    val spotifyTokenExpiry by rememberPreference(NativeSpotifyTokenExpiryKey, "")
    val spotifyAccountName by rememberPreference(NativeSpotifyAccountNameKey, "")
    val youtubeCookie by rememberPreference(InnerTubeCookieKey, "")
    var showYouTubeAdvanced by remember { mutableStateOf(false) }
    var tidalClientId by rememberPreference(NativeTidalClientIdKey, "")
    var tidalToken by rememberPreference(NativeTidalAccessTokenKey, "")
    var youtubeApiKey by rememberPreference(NativeYouTubeApiKey, "")
    val scope = rememberCoroutineScope()
    var authMessage by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetTitle("${provider.label} connection")
        Text(
            "This setup is optional. If you skip it, ${provider.label} remains available and Mochy can still use a search link or your configured Kurl fallback.",
            color = Color.White.copy(alpha = 0.68f),
            fontSize = 13.sp,
        )
        when (provider) {
            StreamingPlatform.YOUTUBE_MUSIC, StreamingPlatform.YOUTUBE -> Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Mochy YouTube account", color = Color.White, fontSize = 16.sp)
                val youtubeSessionSaved = hasYouTubeAuthCookie(youtubeCookie)
                Text(
                    if (youtubeSessionSaved) "Saved YouTube session detected."
                    else "No saved YouTube session detected. Catalog matching remains available; sign-in is optional.",
                    color = if (youtubeSessionSaved) Color(0xFF9BE2B0) else Color.White.copy(alpha = 0.68f),
                    fontSize = 13.sp,
                )
                Text(
                    "This reflects Mochy's existing YouTube login session. No separate Google OAuth is needed, and this status does not enable or disable either YouTube destination.",
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.sp,
                )
                Text(
                    if (showYouTubeAdvanced) "Hide advanced options" else "Advanced options",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    modifier = Modifier.clickable { showYouTubeAdvanced = !showYouTubeAdvanced }.padding(vertical = 6.dp),
                )
                if (showYouTubeAdvanced) {
                    CredentialTextField(
                        "YouTube Data API key (optional fallback)", youtubeApiKey, { youtubeApiKey = it },
                        "Google Cloud API key", "https://developers.google.com/youtube/v3/getting-started",
                    )
                    Text(
                        "Mochy's native catalog lookup is tried first. This key is only an optional fallback for YouTube Data API lookups.",
                        color = Color.White.copy(alpha = 0.58f),
                        fontSize = 12.sp,
                    )
                }
            }
            StreamingPlatform.SPOTIFY -> Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val expiry = spotifyTokenExpiry.toLongOrNull() ?: 0L
                val spotifyStatus = when {
                    spotifyToken.isBlank() -> "Not connected"
                    expiry <= 0L && spotifyAccountName.isNotBlank() -> "Connected as $spotifyAccountName"
                    expiry <= 0L -> "Token saved — expiry not available"
                    expiry > System.currentTimeMillis() && spotifyAccountName.isNotBlank() -> "Connected as $spotifyAccountName"
                    expiry > System.currentTimeMillis() -> "Token saved — not remotely revalidated"
                    spotifyRefreshToken.isNotBlank() -> "Access token expired — refresh token is saved"
                    else -> "Access token expired — reconnect required"
                }
                Text(
                    "Status: $spotifyStatus",
                    color = if (spotifyToken.isNotBlank() && (expiry <= 0L || expiry > System.currentTimeMillis() || spotifyRefreshToken.isNotBlank())) Color(0xFF9BE2B0) else Color.White.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                )
                ProviderCredentialGroup(
                name = "Spotify",
                description = "Enter your app Client ID. Register redirect URI mochy-native://oauth/spotify. Mochy uses OAuth Authorization Code with PKCE; do not enter a Client Secret.",
                clientId = spotifyClientId, onClientId = { spotifyClientId = it },
                token = spotifyToken, onToken = { spotifyToken = it }, tokenLabel = "OAuth access token (optional)",
                openDocs = { openProviderDocs(context, "https://developer.spotify.com/documentation/web-api") },
                onConnect = { scope.launch { runCatching { NativeProviderOAuth.start(context, NativeProviderOAuth.Provider.SPOTIFY) }.onFailure { authMessage = it.message.orEmpty() } } },
                onDisconnect = { scope.launch { NativeProviderOAuth.disconnect(context, NativeProviderOAuth.Provider.SPOTIFY); spotifyToken = "" } },
                )
            }
            StreamingPlatform.TIDAL -> ProviderCredentialGroup(
                name = "TIDAL",
                description = "Register redirect URI mochy-native://oauth/tidal. Catalog permissions depend on your developer access.",
                clientId = tidalClientId, onClientId = { tidalClientId = it },
                token = tidalToken, onToken = { tidalToken = it }, tokenLabel = "OAuth access token",
                openDocs = { openProviderDocs(context, "https://developer.tidal.com/") },
                onConnect = { scope.launch { runCatching { NativeProviderOAuth.start(context, NativeProviderOAuth.Provider.TIDAL) }.onFailure { authMessage = it.message.orEmpty() } } },
                onDisconnect = { scope.launch { NativeProviderOAuth.disconnect(context, NativeProviderOAuth.Provider.TIDAL); tidalToken = "" } },
            )
            StreamingPlatform.DEEZER -> Text(
                "Deezer's current Native catalog adapter uses public catalog endpoints and does not need a user API key. Nothing needs to be entered here.",
                color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp,
            )
            StreamingPlatform.PANDORA -> Text(
                "Pandora currently needs no credentials. Mochy uses a public-facing web catalog endpoint that is not a documented public API; Pandora may change or block it without notice.",
                color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp,
            )
            else -> Text("This destination does not have a Native credential form.", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
        }
        if (authMessage.isNotBlank()) Text(authMessage, color = Color(0xFFFFB4AB), fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CredentialTextField(label: String, value: String, onValue: (String) -> Unit, hint: String, docs: String) {
    val context = LocalContext.current
    var reveal by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = value, onValueChange = onValue, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(label) }, placeholder = { Text(hint) },
            visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (reveal) "Hide" else "Show", modifier = Modifier.clickable { reveal = !reveal }.padding(horizontal = 4.dp))
                    Text("Clear", modifier = Modifier.clickable { onValue("") }.padding(horizontal = 4.dp))
                }
            },
        )
        Text("Open official setup guide", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp, modifier = Modifier.clickable { openProviderDocs(context, docs) })
    }
}

@Composable
private fun ProviderCredentialGroup(
    name: String,
    description: String,
    clientId: String,
    onClientId: (String) -> Unit,
    token: String,
    onToken: (String) -> Unit,
    tokenLabel: String,
    openDocs: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    var revealToken by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(name, color = Color.White, fontSize = 17.sp)
        Text(description, color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp)
        OutlinedTextField(
            value = clientId, onValueChange = onClientId, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Client ID / Application ID") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        )
        OutlinedTextField(
            value = token, onValueChange = onToken, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(tokenLabel) },
            visualTransformation = if (revealToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Clear", color = Color.White.copy(alpha = 0.7f), modifier = Modifier.clickable { onToken("") }.padding(horizontal = 4.dp))
                    Text(if (revealToken) "Hide" else "Show", color = Color.White.copy(alpha = 0.75f), modifier = Modifier.clickable { revealToken = !revealToken }.padding(horizontal = 4.dp))
                }
            },
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onConnect) { Text("Connect with $name") }
            OutlinedButton(onClick = onDisconnect, enabled = token.isNotBlank()) { Text("Disconnect") }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text("Open official developer docs", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, modifier = Modifier.clickable(onClick = openDocs).padding(vertical = 6.dp))
        }
    }
}

private fun openProviderDocs(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
