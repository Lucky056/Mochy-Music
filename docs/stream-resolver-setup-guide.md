# Stream Resolver: Beginner Setup Guide

This guide is for people who just want to share a song to another music app. You do **not** need to know how APIs or servers work to use the basic resolver.

## 1. What the Stream Resolver does

- Takes a song link you already have.
- Looks for the same recording on another music service.
- Tries Mochy's built-in **Mochy Native** resolver first.
- Uses a personal Kurl server only if you have added one and Native does not return a verified match within its timeout.
- Shows whether a result is a verified direct track link or only a search link.

**You can use Mochy Native without setting up Kurl.** Kurl is optional.

## 2. Turn on sharing to streaming apps

1. Open **Settings** in Mochy Music.
2. Open **Settings → App behaviour**.
3. Turn on **Enable cross-platform resolver**.
4. Tap the **Link resolvers** sub-setting underneath it to open the resolver settings.
5. Open a song's share menu.
6. Choose **Share to streaming apps**.
7. Choose the music service where you want to find the song.

If the source is a local file and it does not have a shareable service link, the resolver cannot look it up.

## 3. Understand the two resolver choices

### Mochy Native

- Included in Mochy; no separate download or server is needed.
- Runs on your device.
- Uses provider catalog access where available.
- Does not send your source link to a Kurl server.
- Is kept first in the resolver order.

### Personal Kurl server (optional)

- Kurl is an additional resolver you can host or obtain yourself.
- Mochy does not provide a shared public Kurl server.
- You only need this if you want an additional fallback or Native cannot find a direct match.
- The server operator receives the source track URL and the destination service when Mochy asks it to resolve a link.

If you do not already have a Kurl server, you can skip this entire section.

## 4. Provider credentials: what is actually required?

All seven Native catalog destinations remain available in the share menu. Beatport, Bandcamp, and Amazon Music are also offered as search destinations. A missing key or account connection does not remove a destination. It can limit Native's ability to find a direct catalog result; in that case Mochy can continue to Kurl (if configured) and may finally show a clearly labelled search link.

| Music service | What you need for Native direct catalog lookup | Can you skip setup? |
|---|---|---|
| Spotify | Spotify developer app Client ID and an OAuth connection | Yes; the destination remains available as a search link |
| Apple Music | Apple Music developer token | Yes; the destination remains available as a search link |
| Deezer | No user API key for the public catalog lookup | Yes; it works without credentials |
| TIDAL | TIDAL developer app access and OAuth connection | Yes; the destination remains available as a search link |
| SoundCloud | SoundCloud developer app access and OAuth connection; app secret is used for the token exchange | Yes; the destination remains available as a search link |
| YouTube Music | Mochy's available music catalog, or a YouTube Data API key when that catalog is unavailable | Yes; the destination remains available as a search link |
| YouTube | YouTube Data API key for verified video matching | Yes; the destination remains available as a search link |
| Pandora | No user key for the current public-facing catalog adapter | Yes; its catalog endpoint is undocumented and may change |

### Before you create developer credentials

- Only configure a provider if you want Native to search that provider's catalog directly.
- Use your own developer account and credentials.
- Follow the provider's current developer terms and access requirements.
- Never share your tokens, client secrets, or API keys with another person.
- Do not paste a provider password into Mochy's credential fields.

### Spotify

1. Open the Spotify developer dashboard: <https://developer.spotify.com/dashboard>.
2. Create or select an app, if your account is eligible to create one.
3. Copy its **Client ID**.
4. In Mochy, open **Provider connections**, then choose the relevant service.
5. Open the Spotify section and enter the Client ID.
6. Use **Connect with Spotify** and complete the sign-in/authorization flow in the browser.
7. Return to Mochy.

- Mochy uses OAuth Authorization Code with PKCE.
- Do not enter a Spotify Client Secret; the flow is designed not to require one.
- Spotify API access and rate limits are controlled by Spotify and your app's eligibility.

Official guide: <https://developer.spotify.com/documentation/web-api>

### Apple Music

1. Open Apple Developer: <https://developer.apple.com/account/>.
2. Create or select a MusicKit key with Apple Music API access.
3. Generate a signed Apple Music developer token using Apple's instructions.
4. Copy the token.
5. In Mochy, open **Provider connections**, then choose **Apple Music**.
6. Paste it into **Apple Music developer token**.

- This is a developer token, not your Apple ID password.
- Keep the token private.
- Apple controls token validity, API access, and storefront availability. The current Native catalog adapter queries the US storefront.

Official guide: <https://developer.apple.com/documentation/applemusicapi/generating-developer-tokens>

### Deezer

- No credential setup is required for the current public catalog adapter.
- You can leave the provider connection page untouched.

### TIDAL

1. Open the TIDAL developer portal: <https://developer.tidal.com/>.
2. Apply for or create developer access if available to your account.
3. Create an app and register the redirect URI shown in Mochy's TIDAL credential instructions: `mochy-native://oauth/tidal`.
4. Copy the app's Client ID.
5. In Mochy, enter the Client ID and choose **Connect with TIDAL**.
6. Complete the authorization flow if TIDAL grants the requested access.

- TIDAL's API access and catalog permissions depend on its developer approval and current API policy.
- The current Native adapter requires a source ISRC for a verified TIDAL result.

Official portal: <https://developer.tidal.com/>

### SoundCloud

1. Open SoundCloud for Developers: <https://developers.soundcloud.com/>.
2. Create or select an app and confirm that it has the required API access.
3. Register the redirect URI shown in Mochy's SoundCloud credential instructions: `mochy-native://oauth/soundcloud`.
4. Copy the Client ID and Client Secret.
5. In Mochy, enter the Client ID and Client Secret.
6. Choose **Connect with SoundCloud** and complete authorization.

- SoundCloud may restrict new app registrations or API access.
- Do not use credentials from an app you do not own or control.

Official guide: <https://developers.soundcloud.com/>

### YouTube and YouTube Music

- Mochy first tries its available built-in music catalog backend.
- If that catalog is unavailable, Native can use the YouTube Data API when you provide an API key.
- To create a key, open <https://console.cloud.google.com/>, create or select a Google Cloud project, enable **YouTube Data API v3**, and create an API key.
- Paste the key into **YouTube Data API key** in Mochy's YouTube or YouTube Music provider connection page.
- Restrict the key according to Google's recommendations. API quota and availability are controlled by Google.

Official guide: <https://developers.google.com/youtube/v3/getting-started>

### Pandora

- No credential is currently requested by Mochy.
- The adapter uses a public-facing Pandora web catalog endpoint that is not a documented public API.
- Pandora may change or block this endpoint without notice. If it stops working, use the search result or another destination.

## 5. Add a personal Kurl server (optional)

Only follow these steps if you already have a Kurl-compatible HTTPS endpoint or want to host one.

1. Deploy or obtain a Kurl-compatible service.
2. Copy its public HTTPS address. It may look like `https://my-resolver.example.workers.dev`.
3. In Mochy, open **Settings → App behaviour → Enable cross-platform resolver → Link resolvers**.
4. Choose **Add personal Kurl**.
5. Paste the HTTPS address and save it.
6. Keep Mochy Native first. The app enforces Native-first ordering.
7. If your Worker requires authentication, enter its access token in **Optional Kurl access token**. Leave this blank for a public endpoint.
8. Use the Kurl entry's **Test connection** action to check that it responds with a valid destination link.

- The optional token is stored in Mochy's encrypted settings storage.
- Mochy sends it only to the personal Kurl endpoint you configured, using an HTTP Bearer authorization header.

Mochy accepts either the base HTTPS address or the full `/api/kurl` address. It constructs the API path automatically.

### Hosting Kurl yourself

This is an advanced, optional task. It requires a GitHub account and a Cloudflare account.

1. Read the Kurl project's current instructions: <https://github.com/johnshields/kurl>.
2. Follow its current Cloudflare Workers/Python setup and deployment steps.
3. Create your own Cloudflare resources and configure your own bindings and secrets.
4. Deploy the service using the repository's current workflow.
5. Copy the deployed HTTPS Worker URL into Mochy.

Do not copy resource IDs, secrets, or account details from another person's deployment. Kurl's deployment requirements can change, so use the instructions in the Kurl repository rather than relying on an old screenshot or copied configuration.

## 6. What the result labels mean

- **Verified / exact match:** Native checked the catalog candidate before accepting a direct track URL. For Kurl, Mochy independently reads both source and destination metadata and requires the same ISRC plus matching title and artist. Kurl's own success flag or `via` field alone is not enough.
- **Approximate / search:** Mochy could not verify a direct recording match. By default, approximate results are disabled. If you enable them in Matching preferences, the link opens a search page on the destination service; you may need to choose the correct result yourself.
- **No result:** The resolver could not read the source track, reach a catalog, or find a usable destination link.

A search page is never presented as a verified direct track match.

## 7. Matching and versions

Mochy uses recording identifiers and track information to reduce incorrect matches:

- ISRC-first matching is enabled by default when an ISRC is available.
- Strict recording verification is enabled by default. Otherwise, title, artist, duration, and version information are checked where the provider supplies those fields.
- If you turn strict verification off, a relaxed catalog candidate is labelled approximate, not verified. To see search/approximate results at all, enable **Allow approximate results** separately.
- Different versions—such as live, remix, acoustic, instrumental, karaoke, sped-up, slowed, demo, radio edit, or remastered—are treated as potential mismatches.
- Some providers do not expose every field. That can prevent Mochy from confirming an exact result even when a similar track exists.

## 8. Privacy and credentials

- Provider credentials and the optional Kurl access token are stored in Mochy's encrypted settings storage on the device.
- Mochy Native sends requests to the relevant provider APIs to read metadata or search catalogs.
- Kurl receives the source URL and destination platform only when the configured fallback is attempted.
- Only add a Kurl endpoint you trust. Its operator can see the URLs sent to it.
- Do not paste passwords, account recovery codes, or unrelated secrets into credential fields.

## 9. Other settings explained

### Share menu providers

- Turn a service on to show it in the destination list.
- Turn it off to hide it from the list.
- This only changes what you see. It does not remove the Native adapter or stop the resolver from supporting that service.

### Matching preferences

- **Strict recording verification (on by default):** requires strong metadata evidence before a direct link is labelled verified. If you turn it off, looser metadata candidates may be shown as approximate, never as verified.
- **ISRC-first matching (on by default):** tries the recording's ISRC before a title-and-artist search when the provider supports it.
- **Version detection (on by default):** helps avoid mixing up original, live, remix, acoustic, sped-up, slowed, and remastered versions.
- **Allow approximate results (off by default):** allows Mochy to show a search page or a relaxed candidate when no verified direct match is available. Keep it off if you only want verified links.

### Cache and diagnostics

- **Local resolution cache (on by default):** reuses a small number of recent resolver sessions in memory across share-sheet openings. It is not a persistent database and does not keep a permanent history of resolved tracks. Turn it off to start a fresh resolver session when you open the share flow again.
- **Resolution diagnostics (off by default):** enables resolver failure details in the app's diagnostic log. You can leave this off for normal use.

### Native timeout

- This controls how long Mochy Native gets before a configured Kurl fallback is tried.
- A shorter timeout starts Kurl sooner but may not give Native enough time on a slow network.
- A longer timeout gives Native more time before the fallback begins.

## 10. Troubleshooting

### A provider is visible, but no direct link is found

- Check whether that provider requires credentials in the table above.
- Confirm the provider connection or token is still valid.
- Try a different source link that points directly to the track rather than an album, playlist, or artist page.
- The provider may not expose enough metadata to verify the recording. Mochy may show a search link instead.

### Spotify, TIDAL, or SoundCloud says it cannot connect

- Confirm the Client ID is correct.
- Check that the redirect URI exactly matches the value shown in Mochy's instructions.
- Confirm the developer app is allowed to use the relevant API.
- Disconnect and connect again if the token has expired or been revoked.

### Apple Music lookup fails

- Confirm the developer token is complete and has not expired.
- Confirm the token was generated for MusicKit / Apple Music API access.
- Check whether the track is available in the catalog storefront currently queried by the adapter.

### Kurl does not run

- Confirm the endpoint begins with `https://`.
- Confirm it implements `POST /api/kurl` and the Kurl-compatible request/response format.
- Confirm the deployment is online and its own API dependencies are working.
- The endpoint must be one you control or trust.

### The result is a search page

- This is expected when no direct match passed verification.
- Search links are a safe fallback; they are not proof that the recording was matched.
- Add or repair optional provider credentials if you want Native to query that catalog directly.

---

If you are still stuck, share the provider name and the exact non-secret error message. Never include access tokens, API keys, or client secrets in a support request.
