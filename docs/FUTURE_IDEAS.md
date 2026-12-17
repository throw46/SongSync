# SongSync mod notes / future ideas

Local mod branch maintained alongside `Lambada10/SongSync`. This file records what has been
implemented and what is deliberately deferred, so it survives session/context resets.

## Implemented (as of versionCode 439)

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
- **Lyrics backups before overwrite**: setting `backupLyricsBeforeOverwrite` (default on).
  Previous lyrics are kept app-privately in `filesDir/lyrics_backups` (not `cacheDir`), one JSON
  file per modified song with action (replaced/created), mode (.lrc/embedded), previous content
  and SHA-256 of what was written. Batches get an "Undo batch" button in the completion dialog;
  Settings → Lyrics backups lists every single save and batch with Restore / Restore all /
  Delete / Delete all. Restore warns when lyrics changed after the batch and offers
  "Restore anyway" or "Skip changed". Also creates a backup for single saves from the lyrics
  fetch screen and removes lyrics for songs the batch newly created.
- **Duration-aware matching**: setting `matchByDuration` (default on). Local song duration is
  read from MediaStore and passed through `SongInfo`; Apple, QQ Music, Kugou, NetEase, Spotify and
  LRCLib search hits are ranked by title/artist and closeness to the provider's track duration.
  Lyrics ending early (short lyric coverage) are not rejected because only track metadata is
  compared, never the last lyric timestamp.
- **Offset mode default on**: `directlyModifyTimestamps` now defaults to true for new installs
  (existing toggled preference is preserved).
- **Non-destructive restores**: before a restore changes lyrics, the current content is saved as
  an automatic "Before restore · date" batch, even when backups are otherwise disabled. The
  original backup is then consumed, and the safety batch can itself be restored. Read failures
  abort that song instead of risking an overwrite.
- **Cache management**: Settings → Lyrics cache shows cached search/lyrics counts with
  Clear searches / Clear lyrics / Clear all. This only removes cache entries; song and `.lrc`
  files are untouched.
- **Offline-first startup**: the blocking startup internet dialog is gone. Home and the local
  library open immediately; network failures are reported only when a network action is used.
- **Real batch Cancel**: Cancel now cancels the running `viewModelScope` job instead of only
  hiding the dialog. Cancellation propagates through the song loop and stops at the current
  suspension point; completed songs stay saved. Progress/completion callbacks are ignored once
  cancelled, and hitting the rate-limit threshold also stops the job.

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
- Partial-batch undo/resume metadata (the current job only reports its batch id on completion).
- Existing `MainActivity.onResume` cancels notification id 2 ("Done") from an earlier
  notification attempt; reuse/replace that channel (`batch_download_lyrics`) for progress.

### 2. Other backlog ideas

- **Consistent "has lyrics" filter**: make `hideLyrics` use the same check as batch skip
  (embedded `LYRICS` when embedding, else a non-empty sibling `.lrc`); consider adding a
  "Has lyrics" filter too.
- **Lyrics preview/player**: preview downloaded synced lyrics with a playback position slider
  and +/- offset buttons before saving/overwriting.
- **Provider health page**: last success, average latency, failure count per provider, enable/
  reorder toggles, and a "Test" query. Add short per-provider cooldowns/backoff on HTTP 429 or
  timeouts, and distinguish "rate limited" from "no lyrics" in batch reports.
- **Settings export/import**: JSON export/import of provider, folder blacklist, toggles and
  optionally cached lyrics for reinstall/device migration.
- **Limited-permission mode**: `READ_MEDIA_AUDIO` library browsing when all-files access is
  denied, plus SAF folder picker for saving `.lrc` files.
- **Backup extras**: optional `.lrc.bak` visible next to songs and a setting for how many versions
  per song to retain.
- **Smaller polish**: lyrics-present icon on song rows, persist per-song provider/offset choices,
  "Retry failed only" action and optional text report after batch, move remaining hardcoded UI
  strings to resources, GitHub Actions APK builds/unit tests, dedicated release keystore.
- Release builds currently debug-signed (`RELEASE_STORE_FILE` etc. are optional in
  `build.gradle.kts`; debug keystore used). A dedicated persistent release keystore would avoid
  needing to uninstall/reinstall between builds.
- Per-song saved offset (`offset` in `.lrc`) instead of/in addition to direct timestamp rewriting.
- Batch: optionally refresh existing lyrics without toggling, per-song retry counts, or a
  post-batch report listing failed songs.
- Cache: optional short-lived negative caching for repeated "no lyrics" songs (currently only
  positive results are cached), with Refresh bypassing it.
- Provider notes: translated lyrics via Musixmatch need a signed-in token; many providers rotate
  tokens/need per-request checks and may break upstream (cache reduces repeated calls).
- Android 13+ media permissions: manifest still relies on `MANAGE_EXTERNAL_STORAGE` for broad
  library access; could add `READ_MEDIA_AUDIO` fallback for browsing with limited permissions.
