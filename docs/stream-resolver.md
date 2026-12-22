# Streaming link resolver

This guide covers the user setup and technical behavior of Mochy's built-in **Mochy Native** resolver.

## Overview

Mochy Native runs on the device. It reads metadata for a source track and queries destination providers through the native catalog or search paths implemented by Mochy. Resolution is performed by Mochy Native on the device; users do not need to configure an external resolver service.

A **verified direct link** is returned only when a candidate passes the resolver's recording checks. A **provider search URL** opens a provider search page; it is not proof that an exact recording was found. Approximate results are disabled by default.

During the beta phase, Kurl served as a design reference for the resolver's early layout and workflow. The implementation has since moved to **Mochy Native**, a first-party resolver that works on-device. The current implementation does not use Kurl or require a Kurl endpoint or separately hosted resolver.

## Use Share to streaming apps

1. Open a song in Mochy.
2. Open that song's share menu.
3. Choose **Share to streaming apps**.
4. Select a destination, then open, copy, or share the resulting link.

The picker may also offer **Copy all available links**. It copies successful visible destinations with provider labels; empty or failed results are omitted. Search URLs remain identified as approximate results.

## Supported destinations

The picker supports nine destinations:

- Spotify
- Apple Music
- Deezer
- TIDAL
- Pandora
- Amazon Music
- SoundCloud
- YouTube Music
- YouTube

Amazon Music is search-only. SoundCloud can return a verified track link through a MusicBrainz recording relationship; if no verified relationship is found, it can fall back to a search link when **Allow approximate results** is enabled. TIDAL can perform catalog matching when a Client ID and Client Secret are configured. Without those credentials, TIDAL is limited to a search link. Search links are returned only when **Allow approximate results** is enabled.

Each provider has an independent visibility preference. Hiding a provider removes it from the picker but does not remove its resolver implementation.

## Settings and credentials

Open **Settings → Link resolvers** to configure the feature. The settings include:

- Cross-platform resolver enablement and provider-picker visibility.
- Per-provider visibility.
- **Strict** or **Balanced** matching accuracy. Strict is the default.
- **ISRC-first matching**, enabled by default.
- Version detection.
- **Allow approximate results**, disabled by default.
- Local resolution cache.
- Resolution diagnostics and diagnostic export.
- Optional TIDAL application credentials.

### Spotify

Spotify matching is built in and does not require a Spotify sign-in or credentials. Mochy's native path uses MusicBrainz recording relationships and checks recording metadata before accepting a direct Spotify track link. If no verified direct result is available, a Spotify search destination may be returned when approximate results are enabled.

### TIDAL

TIDAL catalog matching requires an application Client ID and Client Secret.

1. Open **Settings → Link resolvers**.
2. Under **TIDAL credentials**, choose **Configure TIDAL Client ID and Secret**.
3. Enter the application credentials and save them.
4. Retry the track.

When credentials are configured, Mochy first tries an ISRC lookup when an ISRC is available. If that does not produce a verified match—or the source has no ISRC—it searches TIDAL by the track title and primary artist. Candidate tracks are checked against title, artist, duration, ISRC when available, and version information before a direct link is accepted. Credentials do not guarantee a direct match for every track. Without configured TIDAL credentials, Mochy cannot perform this catalog lookup and can return only a TIDAL search link when **Allow approximate results** is enabled.

### Other providers

Apple Music, Deezer, Pandora, YouTube Music, and YouTube use the native catalog or search paths implemented by Mochy. Whether they return a verified direct link depends on the provider response and the metadata available for the source track. These providers do not require credentials in the Link resolvers settings screen.

SoundCloud can return a verified direct track link through MusicBrainz recording relationships. If no verified relationship is found, a search URL is available only when approximate results are enabled.

## Resolution flow

At a high level, the resolver:

1. Validates the supplied source URL.
2. Reads source metadata from the supported source URL, an available player hint, or a provider lookup.
3. Enriches metadata when possible, including obtaining an ISRC from a verified Deezer recording when the source does not expose one.
4. Queries the selected destination through its implemented catalog or search path.
5. Checks candidate metadata before returning a direct link.
6. Prepares a provider search URL if no verified direct result is available.
7. Returns an approximate search result only when the user has enabled that preference.

The UI and callers must preserve the distinction between verified direct links and search results.

## Matching and verification

The resolver uses source title, artist credits, duration, ISRC, and version information when those fields are available.

- **ISRC:** ISRC-first matching controls lookup order for providers with both ISRC and metadata lookup paths, including Spotify, Apple Music, Deezer, SoundCloud, and TIDAL. When enabled, those providers try ISRC first and then metadata; when disabled, they try metadata first and then ISRC.
- **Title and artist:** When an ISRC is unavailable or does not produce a verified result, the resolver compares normalized title and artist metadata.
- **Duration:** Duration is an additional recording check when both source and candidate provide it.
- **Version conflicts:** When version detection is enabled, candidates with conflicting markers can be rejected. Markers include live, remix, acoustic, instrumental, karaoke, sped up, slowed, demo, and radio edit.
- **Accuracy:** For catalog paths using the shared metadata verifier, Strict and Balanced use different title, artist, and duration tolerances. Strict is the default. Spotify and SoundCloud MusicBrainz relationship matching use their own conservative title, artist, version, and duration checks.
- **Approximate results:** These are controlled separately and must never be labelled as verified direct matches.

Provider catalogs do not expose the same fields consistently. A provider may therefore return only a search URL—or no result—even when a person could identify a likely match from search results.

## Provider implementation notes

- **Spotify:** Uses MusicBrainz recording relationships for keyless lookup and validates returned Spotify track URLs against recording metadata. Its search fallback uses Spotify's `/search/results/` route with cleaned title and artist terms.
- **Apple Music:** Uses Mochy's implemented native Apple catalog lookup path. Returned candidates must pass recording verification.
- **Deezer:** Uses its implemented ISRC and metadata lookup paths. Candidates are checked against source metadata before a direct link is returned.
- **TIDAL:** Client ID and Client Secret are required for catalog access. With credentials, Mochy tries ISRC lookup and title-plus-primary-artist catalog search, then verifies candidate metadata before returning a direct track link. Without credentials, it is search-only.
- **Pandora:** Uses a best-effort public catalog path. A result is accepted only after recording metadata checks.
- **SoundCloud:** Uses MusicBrainz recording relationships and can return a verified direct track link after conservative recording checks. If no verified relationship is found, it can fall back to a search URL when approximate results are enabled.
- **YouTube Music and YouTube:** Use Mochy's catalog backend and recording verification. Catalog availability and returned metadata determine whether a verified link can be produced.
- **Amazon Music:** Search-only destination.

## Cache and diagnostics

When enabled, the local resolution cache reuses recent resolution sessions in a small in-memory least-recently-used map.

To collect diagnostics:

1. Open **Settings → Link resolvers**.
2. Enable **Resolution diagnostics**.
3. Retry the track that failed.
4. Choose **Export diagnostics TXT**.

Diagnostic text is stored locally and bounded to a limited number of recent lines. It can include source/provider lookup failure details. Review it before posting or sending it publicly.

## Troubleshooting

If a verified direct match is not returned:

- Check that the source track title and artist are correct.
- Try a source URL from a service that exposes useful track metadata.
- Check whether the track has multiple versions, such as live, remix, acoustic, or radio edit.
- For TIDAL, verify the Client ID and Client Secret. A source ISRC helps, but TIDAL metadata search can also be attempted when an ISRC is unavailable.
- If you want a provider search URL when direct matching fails, enable **Allow approximate results**.
- Remember that a provider search page is not proof of an exact verified recording.

Provider APIs and catalogs can change independently of Mochy. A provider may stop returning metadata or alter its endpoint, in which case the resolver may return a search destination or no result until the implementation is updated.
