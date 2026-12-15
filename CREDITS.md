# Resolver credits and research references

This file records projects reviewed as conceptual or technical references while developing Mochy's streaming-link resolver. It is separate from Mochy's existing project acknowledgements in `README.md`.

**These entries are acknowledgements of related work, not declarations of copied or incorporated source code.** They do not imply endorsement, affiliation, or collaboration. If any third-party source code, assets, or substantial text is ever incorporated into Mochy, it must be identified separately and the applicable licence and notice requirements must be followed.

## Related projects

- **Koda** — [Ivorisnoob/Koda](https://github.com/Ivorisnoob/Koda)
  Related Android music-player project; reviewed as a reference for conservative matching and user-facing handling of uncertain results. Licensed under GPL-3.0.

- **I Don't Have Spotify (IDHS)** — [sjdonado/idonthavespotify](https://github.com/sjdonado/idonthavespotify)
  Cross-service music-link conversion project; reviewed for its provider-oriented conversion workflow and handling of multiple streaming destinations. Licensed under MIT.

- **Open Music Metadata Resolver (OMMR)** — [Wilooper/OpenMusicMetadataResolver-OMMR](https://github.com/Wilooper/OpenMusicMetadataResolver-OMMR)
    Self-hostable metadata-resolution service; reviewed for identifier-based lookup and normalized cross-platform link concepts. Licensed under MIT.

- **Lab86 Music** — [Lab86-io/music](https://github.com/Lab86-io/music)
  Playlist conversion project; reviewed for conservative cross-service matching and avoiding unsupported exact-match claims. Licensed under MIT.

## Actual integration

- **Kurl** — [johnshields/kurl](https://github.com/johnshields/kurl)
  Optional Kurl-compatible fallback is documented in Mochy's resolver guide. Users configure their own endpoint; Mochy does not bundle or preconfigure a shared public endpoint. Refer to the upstream repository for its licence and usage terms.

## Scope and licensing note

The projects listed above are acknowledged as references or integrations, not as sources of copied code. Similar functionality or independently developed implementations do not, by themselves, establish code reuse. Any third-party code, assets, or substantial text incorporated into Mochy must retain the applicable copyright notices and comply with its licence terms.

These acknowledgements do not imply endorsement, affiliation, or collaboration, and are not a legal guarantee against copyright claims.