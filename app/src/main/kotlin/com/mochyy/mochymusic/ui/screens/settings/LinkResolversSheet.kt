// LinkResolversSheet.kt

package com.mochyy.mochymusic.ui.screens.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.constants.AllowApproximateResultsKey
import com.mochyy.mochymusic.constants.IsrcFirstMatchingKey
import com.mochyy.mochymusic.constants.MatchingAccuracyKey
import com.mochyy.mochymusic.constants.LinkResolverFallbackDelaySecondsKey
import com.mochyy.mochymusic.constants.NativeKurlAccessTokenKey
import com.mochyy.mochymusic.constants.ResolverDiagnosticsKey
import com.mochyy.mochymusic.constants.ShareToStreamingAppsKey
import com.mochyy.mochymusic.constants.ShowStreamingProviderSelectionKey
import com.mochyy.mochymusic.constants.StrictRecordingVerificationKey
import com.mochyy.mochymusic.constants.StreamingProviderVisibilityKey
import com.mochyy.mochymusic.constants.UseResolutionCacheKey
import com.mochyy.mochymusic.constants.VersionDetectionKey
import com.mochyy.mochymusic.linkresolver.KurlResolver
import com.mochyy.mochymusic.linkresolver.MatchingAccuracy
import com.mochyy.mochymusic.linkresolver.LinkResolverService
import com.mochyy.mochymusic.linkresolver.ResolverConfig
import com.mochyy.mochymusic.linkresolver.ResolverConfigs
import com.mochyy.mochymusic.linkresolver.StreamingPlatform
import com.mochyy.mochymusic.ui.component.AppSwitch
import com.mochyy.mochymusic.ui.component.LocalZoomOutOverlayState
import com.mochyy.mochymusic.ui.component.PopupSheetHandle
import com.mochyy.mochymusic.ui.component.PopupSheetState
import com.mochyy.mochymusic.ui.component.SheetPillButton
import com.mochyy.mochymusic.ui.component.TextFieldDialog
import com.mochyy.mochymusic.ui.player.menu.MenuRowSurface
import com.mochyy.mochymusic.ui.screens.devices.SheetTitle
import com.mochyy.mochymusic.utils.rememberPreference
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get
import kotlinx.coroutines.launch

private const val KURL_REPO = "https://github.com/johnshields/kurl"
private enum class TestState { Running, Works, Failed }

private val resolverProviders = listOf(
    StreamingPlatform.SPOTIFY,
    StreamingPlatform.APPLE_MUSIC,
    StreamingPlatform.DEEZER,
    StreamingPlatform.TIDAL,
    StreamingPlatform.SOUNDCLOUD,
    StreamingPlatform.YOUTUBE_MUSIC,
    StreamingPlatform.YOUTUBE,
    StreamingPlatform.PANDORA,
    StreamingPlatform.AMAZON_MUSIC,
    StreamingPlatform.BEATPORT,
    StreamingPlatform.BANDCAMP,
)

/** Native is fixed first; custom personal Kurl-compatible endpoints can be enabled and reordered. */
fun PopupSheetState.showLinkResolversSheet(initial: List<ResolverConfig>, onChange: (List<ResolverConfig>) -> Unit) {
    val resolvers = mutableStateOf(initial)
    val update: (List<ResolverConfig>) -> Unit = { next ->
        val native = next.firstOrNull { it.id == ResolverConfigs.NATIVE_ID } ?: ResolverConfigs.defaults().first()
        val custom = next.filterNot { it.id == ResolverConfigs.NATIVE_ID }
        val normalized = listOf(native.copy(enabled = true, builtIn = true, endpoint = "")) + custom
        resolvers.value = normalized
        onChange(normalized)
    }
    var handle: PopupSheetHandle? = null
    handle = showWithHandle(
        buttonBar = { SheetPillButton(text = "Done", onClick = { handle?.dismiss() }) },
        tag = "streaming-link-resolver-settings",
    ) {
        val context = LocalContext.current
        val overlay = LocalZoomOutOverlayState.current
        val scope = rememberCoroutineScope()
        var adding by remember { mutableStateOf(false) }
        var editing by remember { mutableStateOf<ResolverConfig?>(null) }
        val tests = remember { mutableStateMapOf<String, TestState>() }
        val (nativeTimeout, setNativeTimeout) = rememberPreference(LinkResolverFallbackDelaySecondsKey, 8)
        val (kurlAccessToken, setKurlAccessToken) = rememberPreference(NativeKurlAccessTokenKey, "")
        val legacyStrict = context.dataStore.get(StrictRecordingVerificationKey, true)
        val (matchingAccuracy, setMatchingAccuracy) = rememberEnumPreference(
            MatchingAccuracyKey,
            defaultValue = if (legacyStrict) MatchingAccuracy.STRICT else MatchingAccuracy.BALANCED,
        )

        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            SheetTitle("Link resolvers")
            Text(
                "Mochy Native runs on your device first. Your personal Kurl endpoints are optional fallbacks and are contacted only after Native finishes or times out.",
                color = Color.White.copy(alpha = 0.62f), fontSize = 13.sp,
            )

            SettingsSectionTitle("General")
            ResolverPreferenceRow("Enable cross-platform resolver", ShareToStreamingAppsKey, true)
            ResolverPreferenceRow("Show provider selection", ShowStreamingProviderSelectionKey, true)

            SettingsSectionTitle("Share menu providers")
            Text(
                "Choose which services appear in the share menu. Hiding a provider does not disable its Native adapter or affect matching.",
                color = Color.White.copy(alpha = 0.58f), fontSize = 12.sp,
            )
            resolverProviders.forEach { ProviderVisibilityRow(it) }

            SettingsSectionTitle("Matching preferences")
            Text("Matching accuracy", color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp)
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.06f)).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(MatchingAccuracy.STRICT, MatchingAccuracy.BALANCED).forEach { option ->
                    Box(
                        modifier = Modifier.weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (matchingAccuracy == option) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable { setMatchingAccuracy(option) }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (option == MatchingAccuracy.STRICT) "Strict Accuracy" else "Balanced Matching",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = if (matchingAccuracy == option) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            ResolverPreferenceRow("ISRC-first matching", IsrcFirstMatchingKey, true)
            ResolverPreferenceRow("Version detection", VersionDetectionKey, true)
            ResolverPreferenceRow("Allow approximate results", AllowApproximateResultsKey, false)

            SettingsSectionTitle("Provider connections")
            Text(
                "Credentials are optional. Each provider opens its own setup page; missing credentials never remove a provider from the share menu.",
                color = Color.White.copy(alpha = 0.58f), fontSize = 12.sp,
            )
            SettingsActionRow("Configure provider connections", "Spotify, Apple Music, Deezer, TIDAL, SoundCloud, YouTube Music, YouTube and Pandora") {
                overlay.showNativeProviderCredentialsSheet()
            }

            SettingsSectionTitle("Kurl fallback")
            OutlinedTextField(
                value = kurlAccessToken,
                onValueChange = setKurlAccessToken,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Optional Kurl access token") },
                placeholder = { Text("Only if your personal Worker requires authentication") },
                visualTransformation = PasswordVisualTransformation(),
            )
            Text(
                "Mochy sends this as a Bearer token only to your configured Kurl endpoint. Leave it empty if your endpoint does not require authentication.",
                color = Color.White.copy(alpha = 0.58f), fontSize = 12.sp,
            )
            resolvers.value.forEachIndexed { index, config ->
                ResolverConfigRow(
                    config = config,
                    test = tests[config.id],
                    canMoveUp = index > 1,
                    canMoveDown = index < resolvers.value.lastIndex && index > 0,
                    onToggle = { enabled -> update(resolvers.value.map { if (it.id == config.id) it.copy(enabled = enabled) else it }) },
                    onTest = {
                        tests[config.id] = TestState.Running
                        scope.launch { tests[config.id] = if (LinkResolverService.test(context, config)) TestState.Works else TestState.Failed }
                    },
                    onEdit = { editing = config },
                    onRemove = { update(resolvers.value.filterNot { it.id == config.id }) },
                    onMoveUp = { moveResolver(resolvers.value, config.id, -1, update) },
                    onMoveDown = { moveResolver(resolvers.value, config.id, 1, update) },
                )
            }
            SettingsActionRow("Add personal Kurl endpoint", "Add your own HTTPS Worker as an optional fallback") { adding = true }

            SettingsSectionTitle("Cache and diagnostics")
            ResolverPreferenceRow("Local resolution cache", UseResolutionCacheKey, true)
            ResolverPreferenceRow("Resolution diagnostics", ResolverDiagnosticsKey, false)

            SettingsSectionTitle("Native timeout")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Time before Kurl fallback", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("${nativeTimeout.coerceIn(1, 10)} sec", color = Color.White, fontSize = 14.sp)
            }
            Slider(
                value = nativeTimeout.coerceIn(1, 10).toFloat(),
                onValueChange = { setNativeTimeout(it.toInt().coerceIn(1, 10)) },
                valueRange = 1f..10f,
                steps = 8,
            )
            Text(
                "Native always runs first. Kurl starts only after Native has completed without a verified match or reached this timeout.",
                color = Color.White.copy(alpha = 0.58f), fontSize = 12.sp,
            )
            SettingsActionRow("Restore default resolver list", "Keep Mochy Native enabled and remove personal endpoints") {
                update(ResolverConfigs.defaults())
            }
            SettingsActionRow("Kurl project and hosting instructions", KURL_REPO) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(KURL_REPO)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }

        editing?.let { config ->
            TextFieldDialog(
                title = { Text("Edit your Kurl endpoint") },
                initialTextFieldValue = TextFieldValue(config.endpoint),
                placeholder = { Text("Your Worker HTTPS URL") },
                isInputValid = { KurlResolver.normalizeEndpoint(it) != null },
                onDone = { endpoint ->
                    val normalized = KurlResolver.normalizeEndpoint(endpoint)
                    if (normalized != null) {
                        val name = runCatching { java.net.URI(normalized).host }.getOrNull() ?: config.name
                        update(resolvers.value.map { if (it.id == config.id) it.copy(name = name, endpoint = normalized) else it })
                    }
                    editing = null
                },
                onDismiss = { editing = null },
            )
        }
        if (adding) {
            TextFieldDialog(
                title = { Text("Add personal Kurl endpoint") },
                placeholder = { Text("Your Worker HTTPS URL") },
                isInputValid = { ResolverConfigs.custom(it) != null },
                onDone = { endpoint -> ResolverConfigs.custom(endpoint)?.let { update(resolvers.value + it) }; adding = false },
                onDismiss = { adding = false },
            )
        }
    }
}

private fun moveResolver(current: List<ResolverConfig>, id: String, direction: Int, update: (List<ResolverConfig>) -> Unit) {
    val index = current.indexOfFirst { it.id == id }
    val nextIndex = index + direction
    if (index <= 0 || nextIndex <= 0 || nextIndex !in current.indices) return
    val next = current.toMutableList().apply { add(nextIndex, removeAt(index)) }
    update(next)
}

@Composable
private fun SettingsSectionTitle(title: String) {
    Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 7.dp))
}

@Composable
private fun ProviderVisibilityRow(platform: StreamingPlatform) {
    val (visible, setVisible) = rememberPreference(StreamingProviderVisibilityKey(platform.id), true)
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(platform.label, color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp, modifier = Modifier.weight(1f))
        AppSwitch(checked = visible, onCheckedChange = setVisible)
    }
}

@Composable
private fun ResolverPreferenceRow(
    title: String,
    key: androidx.datastore.preferences.core.Preferences.Key<Boolean>,
    defaultValue: Boolean,
) {
    val (enabled, setEnabled) = rememberPreference(key, defaultValue)
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp, modifier = Modifier.weight(1f))
        AppSwitch(checked = enabled, onCheckedChange = setEnabled)
    }
}

@Composable
private fun ResolverConfigRow(
    config: ResolverConfig,
    test: TestState?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MenuRowSurface).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(config.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            AppSwitch(
                checked = config.enabled,
                onCheckedChange = if (config.id == ResolverConfigs.NATIVE_ID) null else onToggle,
                enabled = config.id != ResolverConfigs.NATIVE_ID,
            )
        }
        Text(
            if (config.id == ResolverConfigs.NATIVE_ID) "Built in · always first" else config.endpoint,
            color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val testLabel = when (test) {
                TestState.Running -> "Testing…"
                TestState.Works -> "Connection works"
                TestState.Failed -> "Test failed"
                null -> "Test connection"
            }
            SmallAction(testLabel, test != TestState.Running, onTest)
            if (config.id != ResolverConfigs.NATIVE_ID) {
                SmallAction("Edit", true, onEdit)
                SmallAction("Remove", true, onRemove)
                SmallAction("↑", canMoveUp, onMoveUp)
                SmallAction("↓", canMoveDown, onMoveDown)
            }
        }
    }
}

@Composable
private fun SmallAction(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier = Modifier.clickable(enabled = enabled, onClick = onClick).padding(vertical = 5.dp)) {
        Text(text, color = Color.White.copy(alpha = if (enabled) 0.88f else 0.35f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingsActionRow(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MenuRowSurface)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = Color.White.copy(alpha = 0.56f), fontSize = 11.sp)
    }
}
