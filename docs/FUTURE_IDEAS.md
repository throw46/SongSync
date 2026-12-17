# SongSync mod notes / future ideas

Local mod branch maintained alongside `Lambada10/SongSync`. This file records what has been
implemented and what is deliberately deferred, so it survives session/context resets.

## Implemented (as of versionCode 436)

- **Extra lyric providers + fallback**: All providers mode (parallel search + lyrics results,
  streamed per provider, tap to pick, remembered per song), automatic fallback to other providers
  when the selected provider has no synced lyrics; provider actually used is shown in the header.
- **Persistent lyrics cache**: `util/LyricsCache.kt`, stored in `filesDir/lyrics_cache.json`
  (not `cacheDir`, which is cleared on launch); successful provider searches and lyrics only;
  30-day expiry; debounced writes; LRU caps.
- **Skip already-present lyrics in batch**: toggle in the batch warning dialog
  (`skipExistingLyrics`, default on, persisted in DataStore). Checks embedded `LYRICS` tag via
  TagLib when embedding, otherwise an existing non-empty `.lrc` file. Separate "Skipped" counter.
- **Permissions moved to Settings**: no onboarding gate; app opens on Home. All-files access,
  notification permission (Android 13+), and notification-listener access live under
  Settings → Permissions. Home shows a "Storage access needed" banner when all-files access is
  missing, and library loading catches `SecurityException` instead of hanging.
- **Release builds**: R8 minified, debug-signed, versionCode incremented per build. APKs copied to
  the Desktop.

## Deferred / next ideas

### 1. Background batch downloads (foreground service or WorkManager)

Current batch runs in `HomeViewModel.viewModelScope` and is tied to the activity/Compose dialog.
It continues briefly when backgrounded but can be killed by the OS with no resume.

What proper background support needs:
- Own the job in a **foreground Service** (or WorkManager worker running as foreground) with a
  persistent progress notification ("Downloading lyrics 42/300") and a Cancel action.
- Persist the queue index + counts (and completed set) so an interrupted job can resume and skip
  already-finished songs using the existing "existing lyrics" check.
- UI dialog becomes an observer of shared job state; reopening the app reattaches.
- Manifest: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, service declaration; Android 13+
  `POST_NOTIFICATIONS` (now grantable from Settings); Android 14/15 FGS type/time limits apply.
- Consider 2–3 concurrent workers (per-song work is network-bound) with a shared rate-limit guard.
- While in there: **fix Cancel**. Right now `onCancel` only closes the dialog; it does not cancel
  the `viewModelScope` job, so the batch keeps running/downloading after Cancel.
- Existing `MainActivity.onResume` cancels notification id 2 ("Done") from an earlier
  notification attempt; reuse/replace that channel (`batch_download_lyrics`) for progress.

### 2. Other backlog ideas

- Release builds currently debug-signed (`RELEASE_STORE_FILE` etc. are optional in
  `build.gradle.kts`; debug keystore used). A dedicated persistent release keystore would avoid
  needing to uninstall/reinstall between builds.
- Per-song saved offset (`offset` in `.lrc`) instead of/in addition to direct timestamp rewriting.
- Batch: optionally refresh existing lyrics without toggling, per-song retry counts, or a
  post-batch report listing failed songs.
- Cache: setting to clear `lyrics_cache.json`; maybe negative caching for repeated "no lyrics"
  songs (currently only positive results are cached).
- Provider notes: translated lyrics via Musixmatch need a signed-in token; many providers rotate
  tokens/need per-request checks and may break upstream (cache reduces repeated calls).
- Android 13+ media permissions: manifest still relies on `MANAGE_EXTERNAL_STORAGE` for broad
  library access; could add `READ_MEDIA_AUDIO` fallback for browsing with limited permissions.
