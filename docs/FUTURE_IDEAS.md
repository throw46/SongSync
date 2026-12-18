# SongSync mod notes / future ideas

Local mod branch maintained alongside `Lambada10/SongSync`. This file records what has been
implemented and what is deliberately deferred, so it survives session/context resets.

# Implemented (as of versionCode 445)

- **Failed song details in batch dialogs (v445)**: Batch completion and rate-limit dialogs now
  show a scrollable "Failed songs (N)" list with each song's title, artist, and failure reason
  ("Song search: ..." or "Lyrics: ..."). Retry failed still retries exactly those songs.

# Implemented (as of versionCode 444)

- **Embed LRC deletion cleanup (v444)**: "Delete .lrc after embedding" now applies after every
  successful embed in the run, including songs that already had embedded lyrics. In that case
  the existing embedded lyrics are backed up first, replaced by the `.lrc` text, and then the
  `.lrc` is deleted so a song with both is consolidated into embedded-only. Undo restores both
  the old embedded lyrics and the `.lrc` file.

## Implemented (as of versionCode 443)

- **Lyrics location badges + LRC embedding tool (v443)**:
  - Row badges now distinguish four states: no lyrics (warning icon), `.lrc` only
    (document icon), embedded only (subtitles icon), and both (both icons). Badges are
    detected together in one lazy probe per visible row (semaphore 2) instead of checking
    only the current mode's destination.
  - Home overflow and selection overflow add **Embed LRC files** / **Embed LRC files (all
    songs)**. For each song with a non-empty sibling `.lrc`, the `.lrc` text is written to
    the embedded `LYRICS` tag. The `.lrc` is deleted after a successful embed when the persisted
    "Delete .lrc after embedding" switch is on (default on). v444 removed the earlier v443
    exception that kept the `.lrc` when embedded lyrics already existed; existing embedded
    lyrics are now backed up, replaced by the `.lrc` text, and the `.lrc` removed.
  - Every conversion writes normal backups (embedded old value/new value and, when
    removed, the `.lrc` text) regardless of the backup setting, so the completion dialog
    can undo the whole batch. Conversion batches are labeled in Settings → Backups, with
    removed `.lrc` entries labeled "Removed .lrc file". Safety backups protect undo.
  - Read failures abort that song (nothing deleted); `.lrc` deletion is only attempted
    after its backup is committed. Progress reports Removed .lrc / Kept .lrc / Skipped /
    Failed; Cancel stops after the current song and committed songs remain undoable in
    Backups.

## Implemented (as of versionCode 442)

- **Copy lyrics respects offset (v442)**: the clipboard button now copies the effective
  timed lyrics after the current offset is applied (e.g. `00:06.000` with `-2s` copies as
  `00:04.000`), matching preview/save behavior.
- **Lazy lyrics-status + toggles (v441)**: row status badges are no longer computed for every
  song on load. Each row probes once only when it scrolls into view (deduplicated, 2 concurrent
  TagLib reads for embedded mode / 8 for `.lrc` mode) and results are cached in memory. New
  Settings toggle **Lyrics status icons** (default on) can disable the icons entirely.
  New Settings toggle **Provider backoff** (default on) can disable all provider cooldowns for
  cases where a provider is wrongly skipped.
- **Album selection (v441)**: `Song` now carries `albumId` / `albumName` from MediaStore (no
  extra file scan). Long-press one song, open the selection-mode overflow and choose
  "Select album: …" to select every library song with that album id. Search also matches album
  names now.
- **Consistent lyrics-status UI**: song rows show a lyrics-present/missing icon using the same
  destination check as batch skip (embedded `LYRICS` when embedding, otherwise non-empty sibling
  `.lrc`). The "Only show songs without LRC file lyrics" filter uses the same check and now
  correctly shows an empty list when every song has lyrics. Added "Select missing lyrics" in the
  top-bar overflow (normal and selection mode).
- **Retry failed songs**: the batch completion dialog tracks songs that failed and offers
  "Retry failed (N)" to rerun only those songs without re-processing successful/skipped ones.
- **Provider health and backoff**: `util/ProviderHealth.kt` tracks OK / no-lyrics / error counts,
  latency, last error and temporary cooldowns (30s base, 60s+ for rate limits, capped at 5m).
  Batch queries and All providers skip cooling providers (reported as neutral "Cooling down");
  Refresh and a successful lookup clear the cooldown. Settings → Provider health shows status,
  stats, last error and a Reset backoffs button.
- **Lyrics timing preview**: "Preview timing" in the lyrics result screen opens a dialog with a
  scrubber and -/+ 0.1s offset buttons. When a local song file is available it also plays the
  track with play/pause and live position; remote-only searches still scrub.
- **Release output location**: APKs are stored in `SongSync/builds/` (git-ignored), keeping only
  the latest version's debug and release APKs. Nothing is copied to Desktop.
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
- **Release builds**: R8 minified, debug-signed with the debug keystore, versionCode incremented
  per build. APKs are copied to `SongSync/builds/` (git-ignored), replacing older versions so only
  the latest debug and release APKs remain.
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

- **Lyrics filters**: add a "Has lyrics" filter to complement "Only show songs missing lyrics".
- **Provider health extras**: enable/reorder provider toggles, average latency and a "Test" query
  in the provider health dialog; distinguish "rate limited" from generic errors in batch reports.
- **Settings export/import**: JSON export/import of provider, folder blacklist, toggles and
  optionally cached lyrics for reinstall/device migration.
- **Limited-permission mode**: `READ_MEDIA_AUDIO` library browsing when all-files access is
  denied, plus SAF folder picker for saving `.lrc` files.
- **Backup extras**: optional `.lrc.bak` visible next to songs and a setting for how many versions
  per song to retain.
- **Smaller polish**: persist per-song provider/offset choices, optional text report after batch,
  move remaining hardcoded UI strings to resources, GitHub Actions APK builds/unit tests,
  dedicated release keystore.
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
