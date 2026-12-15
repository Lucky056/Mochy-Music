# Mochy Music link resolvers

Mochy's **Share to streaming apps** action turns a supported source-track URL into a destination URL. It can return a verified direct track URL or, when no resolver can verify a recording, an explicitly approximate platform search URL. A search page is never presented as a verified direct match.

The destination picker contains Spotify, Apple Music, YouTube Music, YouTube, SoundCloud, Beatport, Bandcamp, Amazon Music, TIDAL, Deezer, and Pandora. Mochy Native has catalog adapters for Spotify, Apple Music, YouTube Music, YouTube, SoundCloud, TIDAL, Deezer, and Pandora. Beatport, Bandcamp, and Amazon Music remain search-link destinations. Every destination has an independent visibility toggle.

## Resolution flow

1. Open the song-sharing sheet and choose **Share to streaming apps**.
2. If provider selection is enabled, select a destination service. If it is disabled, Mochy opens the last provider you selected.
3. **Mochy Native** runs first on the device. Its maximum attempt time is controlled by the Native timeout setting (1–10 seconds; default 8 seconds).
4. If Native returns a verified direct match, that result is used and Kurl is not contacted.
5. If Native times out, fails, or has no verified match, each enabled personal Kurl-compatible endpoint is tried in list order. Kurl is sequential, not parallel with Native.
6. If no resolver finds a verified direct match, Mochy reports that no verified match was found. An approximate search or relaxed metadata result is shown only when **Allow approximate results** is enabled; this setting is off by default.
7. Choose **Open**, **Copy**, or **Share**. Copy places the destination URL on the Android clipboard.

Native is a built-in resolver and is always enabled and kept first. It cannot be removed, disabled, or moved behind an external resolver. A custom Kurl endpoint can be enabled, disabled, edited, removed, and reordered relative to other custom endpoints.

## Mochy Native destinations

Native reads metadata from the source URL, queries the destination catalog, and validates candidates before returning a direct URL. The exact validation depends on which metadata and catalog fields the providers expose.

| Destination | Native lookup | When Native can accept a direct match | Requirements and limitations |
|---|---|---|---|
| Deezer | Deezer track API and track search | ISRC equality when available; otherwise normalized title/artist, duration checks when available, and version-conflict rejection | No user credential is required for the public endpoints used here. |
| Apple Music | Apple Music Catalog API | ISRC equality when available; otherwise strict normalized title/artist and duration validation | Requires a signed Apple Music developer token. This implementation uses the Apple Music Catalog API, not the iTunes Search or Lookup API. Catalog storefront is currently `us`. |
| Spotify | Spotify Web API track search | ISRC equality when available; otherwise strict normalized title/artist and duration validation | Requires a user-owned Spotify app Client ID and OAuth authorization. Uses Authorization Code with PKCE; no Spotify Client Secret is requested. Availability is subject to Spotify app access and API policy. |
| TIDAL | TIDAL catalog track lookup filtered by ISRC | Only accepts a candidate whose returned ISRC equals the source ISRC | Requires user-owned TIDAL OAuth credentials and API access that permits the catalog request. Without an ISRC or eligible API access, Native cannot verify a TIDAL direct match. |
| SoundCloud | SoundCloud API track search | ISRC equality when available; otherwise strict normalized title/artist and duration validation | Requires an approved user-owned SoundCloud app, Client ID, Client Secret, and OAuth access. SoundCloud API eligibility and approval are controlled by SoundCloud. Artist/user names returned by SoundCloud may not always correspond cleanly to canonical recording-artist metadata, so valid matches can be missed. |
| YouTube Music | Mochy's active catalog backend when available; otherwise YouTube Data API search | Strict normalized title/artist and duration validation; source and candidate durations must be within two seconds | The fallback YouTube Data API route requires a user-owned API key with YouTube Data API access. The API does not provide a dependable recording ISRC for this matching path. |
| YouTube | YouTube Data API video search | Strict normalized title/artist and duration validation; source and candidate durations must be within two seconds | Requires a user-owned YouTube Data API key; direct links use youtube.com, separately from YouTube Music. |
| Pandora | Pandora's current web catalog search endpoint | ISRC equality when available; otherwise exact normalized title and artist plus version-conflict checks | No key is used. The endpoint is undocumented and may change or stop working. The current annotation shape does not reliably expose duration, so title/artist-only matches are a weaker recording-identity check than ISRC or duration-validated matches. |

### Match labels

- **ISRC match:** the source and destination expose the same normalized ISRC. This is the strongest matching signal used by Native.
- **Metadata-verified match:** the provider does not supply a usable ISRC, so Native compares normalized title and artist and, where required, duration. Version conflicts such as live, remix, acoustic, instrumental, karaoke, sped-up, slowed, demo, radio edit, or remastered variants are rejected.
- **Approximate search:** a provider search URL is returned because no direct candidate passed validation. This is not an exact track link.

A provider adapter being present does not guarantee that every track will resolve. Missing source metadata, missing catalog fields, regional availability, provider rate limits, unavailable credentials, app approval, and catalog differences can all prevent a verified result. The app deliberately prefers a clear failure over claiming an unverified direct match. Approximate results are disabled by default and must be explicitly enabled in Matching preferences.

## Source metadata coverage

Native source metadata extraction is separate from destination lookup. Current extraction paths include public Deezer track metadata; Apple Music Catalog API metadata with a manually configured developer token; Spotify track metadata when OAuth is connected, with oEmbed as a limited fallback; TIDAL metadata when OAuth is connected; SoundCloud resolve metadata when OAuth is connected, with oEmbed as a limited fallback; YouTube video metadata when a YouTube API key is configured, with oEmbed as a limited fallback; and basic title/artist slug parsing for Pandora song URLs.

These source paths do not provide identical fields. ISRC and duration may be absent, and some oEmbed responses do not identify the recording artist separately. If Native cannot obtain enough reliable source metadata, it does not invent it; it reports no Native match and proceeds to the configured fallback.

## Configure provider credentials

Open **Settings → App behaviour → Enable cross-platform resolver → Link resolvers → Provider connections**, then select the provider you want to configure. Each provider has its own graphical settings page. Credentials are optional. The provider adapters remain in the destination picker if credentials are absent; Native simply cannot use credential-gated endpoints until they are configured.

- **Apple Music:** create a signed Apple Music developer token and paste it into **Apple Music developer token** on the Apple Music connection page. Token generation requires Apple Developer Program membership and a signing key. See the [Apple Music API documentation](https://developer.apple.com/documentation/applemusicapi/generating-developer-tokens).
- **Spotify:** enter your app Client ID, register `mochy-native://oauth/spotify` as the redirect URI in your Spotify app, and choose **Connect with Spotify**. Mochy uses OAuth Authorization Code with PKCE. Do not enter a Client Secret.
- **TIDAL:** enter your app Client ID, register `mochy-native://oauth/tidal` as the redirect URI, and choose **Connect with TIDAL**. Successful authorization does not guarantee the developer app has permission to call the required catalog endpoint. See the [TIDAL developer portal](https://developer.tidal.com/).
- **SoundCloud:** enter your app Client ID and Client Secret, register `mochy-native://oauth/soundcloud` as the redirect URI, and choose **Connect with SoundCloud**. SoundCloud's current token exchange requires the app secret. See the [SoundCloud developer portal](https://developers.soundcloud.com/).
- **YouTube and YouTube Music:** create a Google Cloud project, enable the YouTube Data API v3, create an API key, and paste it into **YouTube Data API key** on either YouTube connection page. See [YouTube Data API setup](https://developers.google.com/youtube/v3/getting-started).
- **Deezer:** no credential is required for the public API calls used by Native. Its connection page is informational.
- **Pandora:** no credential is configured. Native uses an undocumented public web endpoint, which may change without notice. Its connection page is informational.

OAuth uses a random state value and PKCE verifier for the authorization callback. Access tokens, refresh tokens, client IDs, the SoundCloud client secret, Apple developer token, and YouTube API key are stored through Mochy's existing encrypted settings vault. They are not bundled into the app. Use only credentials you own or are authorized to use. Provider terms, developer eligibility, regional rules, and rate limits still apply.

## Native timeout and personal Kurl fallback

Open **Settings → App behaviour → Enable cross-platform resolver → Link resolvers**.

- The **Mochy Native timeout** control is adjustable from 1 to 10 seconds. The default is 8 seconds.
- **Enable cross-platform resolver** controls the song-share feature entry.
- **Show provider selection** displays the provider picker. When disabled, Mochy opens the last selected provider directly.
- **Share menu providers** controls visibility only; hiding a provider never disables its adapter.
- **Strict recording verification**, **ISRC-first matching**, and **Version detection** default to on. **Allow approximate results** defaults to off.
- **Local resolution cache** defaults to on and keeps a small in-memory cache of recent resolver sessions across share-sheet openings; it is not a persistent cross-restart track database. **Resolution diagnostics** defaults to off and gates resolver failure logging.
- An optional **Kurl access token** is sent only to the user's configured endpoint as an HTTP Bearer token.
- Native always runs first. Kurl is not started while Native is still running.
- If Native times out or cannot return a verified direct match, enabled custom Kurl endpoints are attempted sequentially in their displayed order.
- Fresh installs have no Kurl endpoint configured. Use **Add personal Kurl** to add your own HTTPS Worker endpoint.
- Use the endpoint's test action to check whether it responds to Mochy's Kurl-compatible API.
- Custom endpoints can be reordered, edited, enabled, disabled, or removed. Native remains first and enabled.

Mochy does not ship a shared public Kurl endpoint. You must deploy or obtain an endpoint you trust. Kurl is an external service: when used, Mochy sends the original source URL and destination platform to that endpoint. Its operator may therefore learn which track is being resolved. Do not configure an endpoint you do not trust.

### Kurl API contract

Mochy sends a POST request to `{endpoint}/api/kurl` with JSON similar to:

```json
{
  "url": "https://open.spotify.com/track/...",
  "target_platform": "appleMusic"
}
```

A successful response is expected to contain:

```json
{
  "status": "success",
  "data": {
    "resolved_url": "https://music.apple.com/...",
    "title": "Track title",
    "artist": "Artist name",
    "via": "isrc"
  }
}
```

Mochy validates the returned destination URL and does not treat `via: "search"` as exact. The Kurl service's `via` value is not proof by itself. For a Kurl result to be labelled verified, Mochy independently reads source and destination metadata, requires the source and destination ISRCs to match, checks their normalized title and artist, and rejects detected version conflicts. If either side cannot be independently inspected or does not expose an ISRC, the Kurl result remains approximate.

## Troubleshooting

- **No direct match:** check that the source URL is a supported track URL and that source metadata includes title/artist. Add provider credentials if that adapter requires them. Enable **Allow approximate results** only if you also want search links or relaxed metadata candidates.
- **Provider authorization fails:** verify the Client ID, redirect URI spelling, app approval, account eligibility, and provider API permissions. Disconnect and reconnect after changing OAuth app settings.
- **Native times out:** increase the Native timeout if the network/provider is slow. Kurl will run only after the Native attempt ends or times out.
- **Kurl is not reached:** make sure the endpoint is enabled and appears after Native. Test its HTTPS endpoint and confirm it implements the `/api/kurl` request/response contract.
- **A wrong version is returned:** report the source URL and destination result. Native rejects several common version conflicts, but provider metadata is incomplete and no automated matcher is perfect.

## Scope and privacy

Native requests go directly from the app to the relevant provider/catalog endpoints. Optional provider credentials and the optional Kurl access token are stored in the existing encrypted settings vault on the device. No shared resolver server is required for Native. A configured Kurl endpoint receives the source URL and destination platform only when Native does not produce a verified result within its configured time. Provider endpoints may receive normal request metadata such as IP address and user-agent as part of network communication; each provider's privacy policy and API terms apply.

## Credits and upstream references

Kurl is an optional external resolver and is not bundled into Mochy. See the [Kurl repository](https://github.com/johnshields/kurl) and its [API documentation](https://github.com/johnshields/kurl/blob/main/.assets/API.md). Provider APIs and their access policies are owned by their respective providers. Mentioning a provider or upstream project does not imply endorsement or guarantee continued API availability.
