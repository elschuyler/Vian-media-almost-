# Project Receipts Ledger (Part 032)

## Phase 156: Main Player Live-Position Horizontal Seek, Smooth Seek HUD & Slider Scrub Polish (Option A)
* Timestamp: 2026-11-22T14:04:00Z
* One-line summary: Fixed horizontal swipe-forward backward jumps in Main Player by reading live playback state on seek start, decoupling smooth seek HUD updates from 300ms preview throttling, and polishing `PlaybackProgressRow` slider scrubbing.
* Files touched:
  - app/src/main/java/shura/media/ui/screens/player/PlayerGestureModifier.kt
  - app/src/main/java/shura/media/ui/screens/PlayerScreen.kt
  - app/src/main/java/shura/media/ui/screens/PlaybackProgressRow.kt
  - BLUEPRINT.md
  - receipts/RECEIPTS_032.md
* What was actually done:
  - `PlayerGestureModifier.kt` (`L47–57`, `L73–84`, `L105`, `L158–198`, `L223–234`): Replaced static `startPositionMs`, `durationMs`, and `isPlaying` parameters with `getPositionMs: () -> Long`, `getDurationMs: () -> Long`, and `getIsPlaying: () -> Boolean` read at the exact moment `GestureType.SEEK` triggers (prior to `curOnSeekStart()`). Added `onSeekHudUpdate: (seekSec: Int) -> Unit` updated immediately whenever `actualSeekSec` changes, initialized `lastSeekTime = System.currentTimeMillis()` on `GestureType.SEEK` start (stopping the immediate frame-1 `seekTo` on touch-slop crossing), and guarded `curDuration > 0L` before clamping `targetPos` in both live preview and `onSeekCommit`.
  - `PlayerScreen.kt` (`L1348–1420`, `L1469–1474`): Passed live `mediaController` getters (`currentPosition`, positive non-`TIME_UNSET` `duration`, `isPlaying`) to `playerGestureDetector`, wired `onSeekHudUpdate = { seekOffsetSec = it }`, guarded duration before clamping in `onSeekUpdate`/`onSeekCommit`, and reset `seekOffsetSec = 0` when `GestureType.NONE` is emitted.
  - `PlaybackProgressRow.kt` (`L172–200`): Initialized `lastSeekTime = now` when `!isScrubbing`, clamped `scale` to `0f..1f`, guarded `duration > 0L` in both `onValueChange` preview seeks (`>= 300ms` after scrub start) and `onValueChangeFinished`, and set `currentPosition = targetPos` synchronously before `isScrubbing = false`.
* How it was verified: Static verification only — Python delimiter tokenizer across all `.kt` files (`73` files scanned, `0` curly/paren/bracket errors), `grep` confirmed all updated symbols (`getPositionMs`, `getDurationMs`, `getIsPlaying`, `onSeekHudUpdate`, `lastSeekTime`), silent workspace security scan (`0` exposed keystores/credentials), and workspace `compile_applet` + `lint_applet`. Local `./gradlew` / Android SDK is not present in this container; Android Gradle compilation happens on GitHub Actions CI after export and on-device testing has not run.
* Any deviation from what was requested: None (implemented Option A exactly as agreed).
* Any known issue or follow-up needed: Export/push to GitHub Actions CI for `assembleDebug`/`assembleMinifiedDebug`, then execute the On-Device Verification Guide (especially idle-playback -> forward-drag seek and bottom-slider scrub).

## Phase 157: Service-Owned `content://` Title Resolution & Numeric MediaStore/SAF ID Guard (Option A)
* Timestamp: 2026-11-22T17:55:00Z
* One-line summary: Fixed numeric `content://` IDs appearing as track titles in Main Player, Notification Player, Widget, Mini Player, and Floating Video Player by moving `DISPLAY_NAME` resolution into `PlaybackService` (`serviceScope`), replacing the single-slot override with a bounded LRU cache in `PlayerManager`, and guarding raw numeric ID fallbacks across all entry points.
* Files touched:
  - app/src/main/java/shura/media/data/MediaUriResolver.kt
  - app/src/main/java/shura/media/service/PlayerManager.kt
  - app/src/main/java/shura/media/service/PlaybackService.kt
  - app/src/main/java/shura/media/ui/PlayerActivity.kt
  - app/src/main/java/shura/media/MainActivity.kt
  - app/src/main/java/shura/media/ui/screens/MainScreen.kt
  - app/src/main/java/shura/media/widget/MediaWidgetProvider.kt
  - app/src/main/java/shura/media/ui/screens/PlayerScreen.kt
  - app/src/main/java/shura/media/ui/components/MiniPlayerOverlay.kt
  - app/src/main/java/shura/media/ui/components/FloatingVideoPlayerOverlay.kt
  - BLUEPRINT.md
  - receipts/RECEIPTS_032.md
* What was actually done:
  - `MediaUriResolver.kt`: Added `isGenericTitlePlaceholder`, `isNumericMediaIdTitle`, `extractImmediateDisplayTitle`, `needsContentTitleResolution`, and a `MediaStore.MediaColumns.DATA` fallback after `DISPLAY_NAME` column queries in `queryCleanDisplayName`.
  - `PlayerManager.kt`: Replaced scalar `activeTitleOverrideMediaId`/`activeTitleOverrideValue` with a synchronized 256-entry LRU `resolvedTitleOverrides` map; added `seedResolvedTitle`, `getTitleOverride`, `getTitleOverrideForItem`, and `secondaryUri` support in `updateActiveTitleOverride` (which refreshes `PlayerSnapshot`, `lastObservedTitle`, and triggers `PlaybackService.refreshNotificationMetadataIfActive`); updated `getResolvedTitleForItem` to prefer cached overrides and filter generic/numeric `content://` metadata; synced active-index metadata in `applyFolderQueueAroundCurrent` and replaced raw `extractCleanTitleFromUri` fallbacks in `updateSnapshot`, `flushProgressToStorage`, and player listeners with `extractImmediateDisplayTitle`.
  - `PlaybackService.kt`: Added deduplicated `resolveMediaItemTitleIfNeededAsync` on `serviceScope` called from `applyStagedPlaybackRequest`, `onMediaItemTransition`, `ACTION_PLAY_FILE`, and companion `resolveActiveTitleIfNeeded`; synced resolved metadata across matching queue `MediaItem` entries via `replaceMediaItem` without requiring `PlayerActivity` to stay alive or hitting a 2s polling timeout, and updated `forwardingPlayer.getMediaMetadata` to mask unverified numeric `content://` titles with `"Vian Media"` until resolved.
  - `PlayerActivity.kt` & `MainActivity.kt`: Reordered `isAudio` hint evaluation before initial title selection, checked `PlayerManager.getTitleOverride` / `extractImmediateDisplayTitle`, and removed duplicate 2000ms title-polling loops (keeping content-URI sibling subtitle detection in `PlayerActivity` on `PlayerManager.backgroundScope`).
  - `MainScreen.kt` & `MediaWidgetProvider.kt`: Seeded cleaned MediaStore names via `PlayerManager.seedResolvedTitle` across all 5 player-launch paths and queue builders in `MainScreen`, and updated `MediaWidgetProvider` `PLAY_FILE` to use `getTitleOverride` / `extractImmediateDisplayTitle`.
  - `PlayerScreen.kt`, `MiniPlayerOverlay.kt`, `FloatingVideoPlayerOverlay.kt`: Updated `getFastImmediateName` and `getDisplayNameFromUri` fallback to avoid numeric IDs, replaced dead `title == null` check in `onMediaItemTransition` with `needsContentTitleResolution` delegating to `PlaybackService.resolveActiveTitleIfNeeded`, synced active-index metadata in `resolveSiblingPlaylistItems`, guarded `onMediaMetadataChanged` against numeric/placeholder metadata, and wired `getResolvedTitleForItem` + `onMediaMetadataChanged` into both overlays.
* How it was verified: Static verification only — Python delimiter/brace tokenizer across all `.kt` files, targeted `grep` audit confirming stale `activeTitleOverrideMediaId` / 2000ms title loops removed and new title helpers wired cleanly, silent workspace security scan, and workspace `compile_applet` + `lint_applet`. Local `./gradlew` / Android SDK is not installed in this container; Android Gradle compilation runs on GitHub Actions CI after export and on-device testing has not run.
* Any deviation from what was requested: None (implemented Option A as agreed).
* Any known issue or follow-up needed: Export/push to GitHub Actions CI for `assembleDebug`/`assembleMinifiedDebug`, then run the On-Device Verification Guide across direct open, background video/audio notification playback, reopening Main Player from Notification, Library clicks, and widget playback.

## Phase 158: Floating Video Player & Mini Player TopBar Editor Button (1:B, 2:B, 3:A, 4:Both)
* Timestamp: 2026-11-22T19:08:00Z
* One-line summary: Added a `28.dp` (`20.dp` icon) Editor button (`AppIcons.Edit`) as the leftmost topbar action in both `FloatingVideoPlayerOverlay` and `MiniPlayerOverlay`, visible only for local video items and launching `EditorActivity` with proper URI grants and playback flush/teardown.
* Files touched:
  - app/src/main/java/shura/media/service/PlaybackService.kt
  - app/src/main/java/shura/media/ui/components/FloatingVideoPlayerOverlay.kt
  - app/src/main/java/shura/media/ui/components/MiniPlayerOverlay.kt
  - BLUEPRINT.md
  - receipts/RECEIPTS_032.md
* What was actually done:
  - `PlaybackService.kt`: Added companion helpers `resolveEditableLocalVideoUri(context, item, tracks)` and `isEditableLocalVideo(...)` requiring a local scheme (`content://`, `file://`, `/`), `MediaUriResolver.isSafeExternalUri`, non-audio/non-image MIME/extension, and a `C.TRACK_TYPE_VIDEO` group when tracks are populated (working even when Mini Player disables the video renderer via `setVideoTrackEnabled(false)`). Added `openEditorForCurrentMedia()` that flushes playback progress, builds `Intent(ACTION_EDIT)` with `"uri"`, `data`, `clipData`, `FLAG_GRANT_READ_URI_PERMISSION`, and `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TOP | FLAG_ACTIVITY_SINGLE_TOP`, launches via `safeStartActivity`, and calls `hideOverlay()` when launched. Wired `onOpenEditor = { openEditorForCurrentMedia() }` into both overlay composables.
  - `FloatingVideoPlayerOverlay.kt`: Added `onOpenEditor` parameter, tracked `currentMediaItem` and `currentTracks` via `LaunchedEffect(player)` and `Player.Listener` (`onMediaItemTransition`, `onTracksChanged`, `onTimelineChanged`), resolved `canEditVideo` on `Dispatchers.IO`, and placed the `28.dp` (`20.dp` `AppIcons.Edit`) `IconButton` immediately left of Break Aspect Ratio (`1:B`, `2:B`, `3:A`).
  - `MiniPlayerOverlay.kt`: Added `onOpenEditor` parameter, tracked `currentMediaItem` and `currentTracks` across `LaunchedEffect(player)` and `Player.Listener` (`onMediaItemTransition`, `onTracksChanged`, `onTimelineChanged`), resolved `canEditVideo` on `Dispatchers.IO`, aligned the topbar actions `Row` with `Alignment.CenterVertically`, and placed the `28.dp` (`20.dp` `AppIcons.Edit`) `IconButton` leftmost before Switch to Floating Player (`1:B`, `2:B`, `3:A`, `4:Both`).
* How it was verified: Static verification only — Python delimiter/brace tokenizer across all `.kt` files (`69` files scanned, `0` errors), targeted `grep` confirming `onOpenEditor`, `openEditorForCurrentMedia`, `resolveEditableLocalVideoUri`, `isEditableLocalVideo`, `canEditVideo`, and `AppIcons.Edit` wiring, silent workspace security scan (`0` exposed keystores/credentials), and workspace `compile_applet` + `lint_applet`. Local `./gradlew` / Android SDK is not installed in this container; Android Gradle compilation runs on GitHub Actions CI after export and on-device testing has not run.
* Any deviation from what was requested: None (followed `1:B`, `2:B`, `3:A`, `4:Add to both` strictly).
* Any known issue or follow-up needed: Export/push to GitHub Actions CI for `assembleDebug`/`assembleMinifiedDebug`, then execute the On-Device Verification Guide across Floating Player and Mini Player with local videos, audio tracks, and network streams.

## Phase 159: Video Editor "Edit Finished File" In-Place Reload, Main Player Speed/Skip-Silence Hygiene & SAF Missing-File Handling
* Timestamp: 2026-11-28T14:24:00-08:00
* One-line summary: Fixed Video Editor `"Edit Finished File"` `content://` deadlock via `currentMainUri` keying, reset `skipSilenceEnabled` and synced playback speed across `PlaybackService`/`PlayerScreen` (Option A), and handled wrapped SAF `FileNotFoundException` errors gracefully in `PlaybackService.onPlayerError`.
* Files touched:
  - app/src/main/java/shura/media/ui/screens/VideoEditorScreen.kt
  - app/src/main/java/shura/media/data/SettingsManager.kt
  - app/src/main/java/shura/media/service/PlaybackService.kt
  - app/src/main/java/shura/media/ui/screens/PlayerScreen.kt
  - BLUEPRINT.md
  - receipts/RECEIPTS_032.md
* What was actually done:
  - `VideoEditorScreen.kt`: Re-keyed `extRawInitial`, `convertedUri`, `isConverting`, `uri`, `LaunchedEffect(currentMainUri)`, and `repairVideo()` from `uriString` to `currentMainUri`; reset `currentPositionMs`, `durationMs`, `joinDurationMs`, `videoWidth`, `videoHeight`, `videoHasAudio`, `isPlaying`, `currentTool`, and `backupEditState` in the `"Edit Finished File"` button click; reset `savedEditorPlayPosMs`, `currentPositionMs`, `durationMs`, `playerError`, `convertedUri`, and trim bounds on `"Make Primary (Main) Video"`.
  - `SettingsManager.kt`: Added non-blocking `isHistoryLoaded()` helper exposing `initialLoadDeferred.isCompleted`.
  - `PlaybackService.kt`: Added `lastPlaybackMediaKey`, `resolveMediaKey()`, and `applyInitialMediaSettings()` resetting `skipSilenceEnabled = false` and applying per-URI saved speed (with async completion if Room history is still loading) across `applyStagedPlaybackRequest()`, `ACTION_PLAY_FILE`, and non-repeat `onMediaItemTransition()` on key changes; expanded `onPlayerError` `isNotFoundError` check to inspect `causeMessage` for `"FileNotFoundException"`, `"Missing file for"`, and `"ENOENT"`.
  - `PlayerScreen.kt`: Keyed `playbackSpeed` and `userAdjustedSpeedInSession` on `activeMediaUriString`, added `LaunchedEffect(activeMediaUriString, mediaController)` waiting for `SettingsManager.ensureHistoryLoaded()` without overriding manual adjustments, deferred `controller.setPlaybackSpeed(playbackSpeed)` in `DisposableEffect` unless history is loaded, added `onPlaybackParametersChanged` listener, synced `skipSilence` from `controller.skipSilenceEnabled` on attach/transition/sheet open, and kept speed-button short-tap strictly speed-only.
* How it was verified: Static verification only — Python delimiter tokenizer across all `.kt` files (`73` files scanned, `0` delimiter errors), targeted `grep` audit confirming all updated symbols/keys, silent security scan (`0` findings), and workspace `compile_applet` + `lint_applet`. Local `./gradlew` / Android SDK is not present in this container; Android Gradle compilation happens on GitHub Actions CI after export and on-device testing has not run.
* Any deviation from what was requested: Included resetting `convertedUri`, `durationMs`, and trim bounds on `"Make Primary (Main) Video"` (`VideoEditorScreen.kt:L4401`) alongside `"Edit Finished File"` because switching primary clip to a `content://` joined clip shares the exact same `currentMainUri` reload path.
* Any known issue or follow-up needed: Export/push to GitHub Actions CI for `assembleDebug`/`assembleMinifiedDebug`, then run the On-Device Verification Guide for Video Editor `"Edit Finished File"`, Main Player speed / Skip Silence, and missing SAF file playback.

## Phase 160: Notification Player Thumbnail Restoration Across All Players (Option A)
* Timestamp: 2026-11-30T12:31:50-08:00
* One-line summary: Restored notification player thumbnails across Main, Floating, Mini, and Background players (Option A) by eliminating `Bitmap.Config.HARDWARE` propagation in `MyBitmapLoader`/`VideoThumbnailFetcher`, enabling `MediaStore.Files` video detection, adding a serialized deferred `MediaMetadataRetriever` fallback for `file://`/SAF/unindexed videos, and adding sanitized `LogKeeper` failure logs.
* Files touched:
  - app/src/main/java/shura/media/MyBitmapLoader.kt
  - app/src/main/java/shura/media/VideoThumbnailFetcher.kt
  - BLUEPRINT.md
  - receipts/RECEIPTS_032.md
* What was actually done:
  - `MyBitmapLoader.kt`: Added `.allowHardware(false)` + `Bitmap.Config.ARGB_8888` to Coil `ImageRequest`, added `ensureSoftwareNotificationBitmap(..., maxDim = 256)` across `decodeBitmap()` and all `loadBitmap()` stages to copy API 26+ `Bitmap.Config.HARDWARE` bitmaps to software `ARGB_8888` and scale oversized bitmaps to `<=256px`, added `isStaticImageHint()` + `setRetrieverDataSource()`, restored a last-resort `MediaMetadataRetriever` (`embeddedPicture` -> `getScaledFrameAtTime`/`frameAtTime`) video fallback serialized via `videoRetrieverMutex` and deferred up to `800ms` while `PlayerManager.playbackState.value` is `STATE_BUFFERING`/`STATE_IDLE` when Coil and `loadThumbnail` fail, and logged sanitized `LogKeeper.logWarn` failure diagnostics (scheme, stage, exception class only).
  - `VideoThumbnailFetcher.kt`: Converted `Bitmap.Config.HARDWARE` thumbnails returned by `contentResolver.loadThumbnail` to software `ARGB_8888` when `!options.allowHardware` (keeping `MainScreen.kt` `allowHardware(true)` GPU thumbnails fast), excluded MediaStore `/audio/` and `/images/` early, and allowed `MediaStore.Files` video URIs via guarded `contentResolver.getType(data)?.startsWith("video/")`.
* How it was verified: Static verification only — Python delimiter tokenizer across all `.kt` files (`73` files scanned, `0` errors), symbol/reference `grep` across `MyBitmapLoader.kt` and `VideoThumbnailFetcher.kt`, silent workspace security scan (`0` exposed keystores/credentials), and workspace `compile_applet` + `lint_applet`. Local `./gradlew` / Android SDK is absent; Android Gradle compilation runs on GitHub Actions CI after export and on-device testing has not run.
* Any deviation from what was requested: None (implemented Option A strictly as approved).
* Any known issue or follow-up needed: Export/push to GitHub Actions CI for `assembleDebug`/`assembleMinifiedDebug`, then execute the On-Device Verification Guide across Library MediaStore videos, `file://`/SAF videos, audio files, Floating/Mini/Main players, and background notification playback.

## Phase 161: GIF Export Temp Preservation, Floating Player Progress Persistence & Floating↔Main Speed Sync (1:A, 2:A, 3:A)
* Timestamp: 2026-12-02T11:37:00-08:00
* One-line summary: Fixed GIF export `FileNotFoundException` in `FFmpegService`, added Floating Player progress persistence parity (`10s` periodic save + `[X]`/`onTaskRemoved`/`stopPlaybackAndRelease` flushes), and aligned Floating ↔ Main playback speed preservation and URI/filename lookup.
* Files touched:
  - app/src/main/java/shura/media/service/FFmpegService.kt
  - app/src/main/java/shura/media/ui/screens/VideoEditorScreen.kt
  - app/src/main/java/shura/media/service/PlayerManager.kt
  - app/src/main/java/shura/media/service/PlaybackService.kt
  - app/src/main/java/shura/media/data/SettingsManager.kt
  - app/src/main/java/shura/media/ui/components/FloatingVideoPlayerOverlay.kt
  - app/src/main/java/shura/media/ui/screens/PlayerScreen.kt
  - BLUEPRINT.md
  - receipts/RECEIPTS_032.md
* What was actually done:
  - `FFmpegService.kt`: Removed `editor_*`, `join_*`, and `audio_add_*` from `onCreate()`'s pre-run cache sweep (`L93`) so `VideoEditorScreen`'s live `editor_converted_*.mp4`, `join_*`, and `audio_add_*` temp files are not deleted before `processFiles()` reads them.
  - `VideoEditorScreen.kt`: Added `isGif` (`mimeType == "image/gif" || extRaw == "gif"`) and `isWebp` checks (`L403–415`, `L450`, `L554`) so `file://` GIFs/WebPs pre-convert even when `contentResolver.getType()` returns `null`, and added existence verification for `convertedUri` cache files on Save with fallback to `currentMainUri` (`L3981–3995`).
  - `PlayerManager.kt`: Added `periodicProgressSaveJob` (`startPeriodicProgressSave()` / `stopPeriodicProgressSave()`, triggered on `onIsPlayingChanged` and stopped on pause/idle/end/release) calling `flushProgressToStorage(player)` every `10_000L` while playing outside `PlayerScreen`.
  - `PlaybackService.kt`: Added `PlayerManager.flushProgressToStorage()` in `onTaskRemoved()` (`L1163`), changed `stopPlaybackAndRelease()` teardown to `performFullPlaybackTeardown(flushProgress = true)` (`L2136`), and passed resolved title into `settings.getPlaybackSpeed()` in `applyInitialMediaSettings()` (`L398, L410`).
  - `SettingsManager.kt`: Added optional `fileName: String? = null` to `savePlaybackSpeed()` and `getPlaybackSpeed()` (`L549–574`), using `findHistoryEntityLocked(normUri, fileName)` for `historyByFileName` fallback on speed lookup.
  - `FloatingVideoPlayerOverlay.kt`: Updated speed pill click (`L647–658`) to persist speed with resolved title under both `localConfiguration.uri` and `mediaId` (when distinct), and added `PlayerManager.flushProgressToStorage()` to the `[X]` Close button (`L670`).
  - `PlayerScreen.kt`: Initialized `playbackSpeed` from matching live `mediaController.playbackParameters.speed` when active (`L619–626`), preserved live non-default speed in `LaunchedEffect` and `DisposableEffect` attach instead of overwriting matching `ExoPlayer` speed with `1.0f` (`L635–640`, `L1026–1038`), passed `currentMediaTitle`/`immediateName` to speed reads/writes (`L628`, `L1095`, `L1837`, `L2281`), and synced distinct `mediaId` speed writes.
* How it was verified: Static verification only — Python delimiter/brace tokenizer across all `.kt` files (`69` files scanned, `0` errors), targeted symbol `grep`, silent workspace security scan (`0` exposed keystores/credentials), and workspace `compile_applet` + `lint_applet`. Local `./gradlew` / Android SDK is not present in this container; Android Gradle compilation happens on GitHub Actions CI after export and on-device testing has not run.
* Any deviation from what was requested: None (implemented `1:A`, `2:A`, `3:A` as approved).
* Any known issue or follow-up needed: Export/push to GitHub Actions CI for `assembleDebug`/`assembleMinifiedDebug`, then run the On-Device Verification Guide across GIF edit save, Floating Player progress resume/close, and Floating ↔ Main playback speed transfer.

## Phase 162: CI Coil 2 `VideoThumbnailFetcher` Fix & External-App Cold-Start Main Player Timeline Persistence/Resume (Option A)
* Timestamp: 2026-12-03T09:07:35-08:00
* One-line summary: Fixed the GitHub Actions CI compilation failure in `VideoThumbnailFetcher.kt` (Coil 2 `Options` API compatibility) and resolved cold-start Room history overwrite/`0L` shadowing and deferred external-app resume seeking across `SettingsManager.kt`, `PlayerManager.kt`, `PlaybackService.kt`, `PlayerActivity.kt`, and `PlayerScreen.kt`.
* Files touched:
  - app/src/main/java/shura/media/VideoThumbnailFetcher.kt
  - app/src/main/java/shura/media/data/SettingsManager.kt
  - app/src/main/java/shura/media/service/PlayerManager.kt
  - app/src/main/java/shura/media/service/PlaybackService.kt
  - app/src/main/java/shura/media/ui/PlayerActivity.kt
  - app/src/main/java/shura/media/ui/screens/PlayerScreen.kt
  - BLUEPRINT.md
  - receipts/RECEIPTS_032.md
* What was actually done:
  - `VideoThumbnailFetcher.kt` (`L60`): Replaced `!options.allowHardware` (Coil 3 API, failing CI under `io.coil-kt:coil-*:2.7.0`) with `options.config == Bitmap.Config.ARGB_8888`, preserving software `ARGB_8888` conversion for API 26+ hardware thumbnails requested by `MyBitmapLoader` without forcing extra copies on `MainScreen`'s `RGB_565` requests.
  - `SettingsManager.kt` (`L32`, `L253-387`, `L492-640`, `L758-763`): Added `dirtySpeedUris` and `mergeDirtyWithRoomRowLocked()` inside `initializeHistoryFromPrefsAndRoom()` so pre-load mutations (`markAsOpened`, `savePlaybackSpeed`, etc.) merge with Room rows instead of being skipped and clobbering `positionMs` to `0L`; updated `persistUpsert()` to persist the live merged entity (skipping deleted URIs); guarded `indexFileNameLocked()` against overwriting non-zero saved positions with `0L` from new URIs; updated `markAsOpened()` to inherit non-zero `positionMs`/`durationMs`/`playbackSpeed`/`isPortrait` from `historyByFileName` when a URI lacks direct progress; updated `findHistoryEntityLocked()` to fall through empty stubs to `historyByFileName`.
  - `PlayerManager.kt` (`L71`, `L265-282`, `L947-971`): Added `checkAsyncResumeIfZero` on `PendingPlaybackRequest`/`stagePlaybackRequest` and updated `flushProgressToStorage()` to also persist distinct non-blank `mediaId` keys alongside `localConfiguration?.uri`.
  - `PlayerActivity.kt` (`L144-189`) & `PlayerScreen.kt` (`L820-876`, `L1378-1388`): Passed `checkAsyncResumeIfZero = !historyReady && startPos == 0L` when staging playback while `SettingsManager` history is still loading, and checked `!isFinished(...)` on `PlayerScreen` `ON_RESUME` re-prepare.
  - `PlaybackService.kt` (`L74-77`, `L366-573`, `L755-780`, `L2080-2104`): Added `allowAsyncResumeSeekForKey`/`isPerformingInternalResumeSeek`, `tryApplyDeferredResumeSeekOnMain()`, synchronous `effectiveStartPos` re-check in `applyStagedPlaybackRequest()`, async `ensureHistoryLoaded()` resume check in `applyInitialMediaSettings()`, awaits of `ensureHistoryLoaded()` prior to `markAsOpened()` + speed/resume sync in `resolveMediaItemTitleIfNeededAsync()`, outgoing `flushProgressToStorage(player)` before replacing active queue items in `applyStagedPlaybackRequest()` / `ACTION_PLAY_FILE`, and `onPositionDiscontinuity` `DISCONTINUITY_REASON_SEEK` cancellation of pending deferred seeks on manual user scrubs.
* How it was verified: Static verification only — Python delimiter/brace tokenizer across all `.kt` files (`69` files scanned, `0` errors), targeted symbol `grep`, silent workspace security scan (`0` exposed keystores/credentials), and workspace `compile_applet` + `lint_applet`. Local Android SDK / `./gradlew` is not present in this container; Android Gradle CI compilation and on-device testing have not run.
* Any deviation from what was requested: None (implemented Option A for both items cleanly, including the direct outgoing-item `flushProgressToStorage` before item replacement in `PlaybackService`).
* Any known issue or follow-up needed: Export/push to GitHub Actions CI to confirm `:app:compileDebugKotlin` and `:app:compileMinifiedDebugKotlin` pass cleanly, then verify cold-start external-app playback resume and progress persistence on-device.

## Phase 163: Codec Recovery Scoping, PlaybackService FGS Startup Guarantee, GIF Export & Reload Fixes, Join GIF/MP3 & LogCatcher Filter (All Option A)
* Timestamp: 2026-12-15T05:22:30-08:00
* One-line summary: Scoped ExoPlayer codec blacklisting per media item with software fallback safety and track-change UI guards, enforced synchronous `startForeground()` across `PlaybackService.onStartCommand()`, added `READ_MEDIA_IMAGES`, protected editor/GIF temp caches and `"Edit Finished File"` reloads, enabled multi-clip Join for GIF/MP3 exports, and exempted `.decoder`/`.encoder` codec tokens from `LogCatcher` filename redaction.
* Files touched:
  - app/src/main/java/shura/media/service/PlayerManager.kt
  - app/src/main/java/shura/media/service/PlaybackService.kt
  - app/src/main/AndroidManifest.xml
  - app/src/main/java/shura/media/ui/screens/WelcomeScreen.kt
  - app/src/main/java/shura/media/ui/screens/PermissionsManagerScreen.kt
  - app/src/main/java/shura/media/data/CacheManager.kt
  - app/src/main/java/shura/media/service/FFmpegService.kt
  - app/src/main/java/shura/media/ui/screens/VideoEditorScreen.kt
  - app/src/main/java/shura/media/LogCatcher.kt
  - BLUEPRINT.md
  - receipts/RECEIPTS_032.md
* What was actually done:
  - `PlayerManager.kt`: Added per-item `blacklistedDecodersMediaKey` + `clearBlacklistedDecodersForMedia()`, cleared blacklist inside `releaseOwnedPlayer()`, preserved software fallback video decoders (`softwareOnly` / `c2.android.*` / `OMX.google.*`) inside `customMediaCodecSelector` while allowing `FfmpegAudioRenderer` takeover for failing audio streams when `decoderPriority != 0`, and added `onlyIfVideoUiHidden` guard inside `setVideoTrackEnabled()`'s main-looper runnable.
  - `PlaybackService.kt`: Reset per-item codec blacklist on `applyStagedPlaybackRequest()`, `onMediaItemTransition()` (new item), and `ACTION_PLAY_FILE`; added `DecoderInitializationException` codec extraction and `300L` Codec2 stop-to-prepare delay in `onPlayerError()`; guarded `onTracksChanged()` against premature video teardown during `hasStagedPlaybackRequest()` or active UI; removed the `mediaItemCount > 0` early return in `ensureForegroundNotificationSlotForOverlayStart()` so `startForeground()` always executes synchronously; restructured `onStartCommand()` for overlay commands, `ACTION_HIDE_OVERLAY`, `ACTION_APPLY_STAGED`, and empty restarts; guarded `canDrawOverlays` in `openOverlay()`.
  - `AndroidManifest.xml`, `WelcomeScreen.kt`, `PermissionsManagerScreen.kt`: Added `READ_MEDIA_IMAGES` manifest permission and API 33+ runtime checks/requests alongside audio/video.
  - `CacheManager.kt` & `FFmpegService.kt`: Added `CacheManager.isEditorSessionActive` and `FFmpegStatus`/`CompressionStatus` guards in `purgeOrphanedTempFiles()`, removed `FFmpegService`'s premature deletion of active `editor_converted_*` files, and aborted cleanly with error tracking if `FFmpegService`'s internal GIF pre-conversion fails.
  - `VideoEditorScreen.kt`: Scoped `CacheManager.isEditorSessionActive` across `DisposableEffect(Unit)`, added `editorReloadNonce` to key state/conversion cleanly on `"Edit Finished File"` and `"Make Primary (Main) Video"` without mutating old-key states, added ExoPlayer `STATE_READY` duration/`trimEndMs` recovery, guarded Save against missing pre-converted caches by re-preparing cleanly, and generalized `joinPaths` export to support `"gif"` and `"mp3"` formats as well as `"mp4"`.
  - `LogCatcher.kt`: Updated `FILE_NAME_REGEX` with lookbehind/lookahead guards to keep codec identifiers like `c2.android.opus.decoder` unredacted while preserving filename/path redaction.
* How it was verified: Static verification only — Python brace/paren/bracket tokenizer across all Kotlin sources, targeted symbol `grep` audit, silent workspace security scan, and workspace `compile_applet` + `lint_applet`. Local `./gradlew` / Android SDK is not installed in this container; Android Gradle compilation runs on GitHub Actions CI after export and on-device testing has not run.
* Any deviation from what was requested: None (`All option a` implemented strictly as approved).
* Any known issue or follow-up needed: Export/push to GitHub Actions CI to confirm `:app:compileDebugKotlin` and `:app:compileMinifiedDebugKotlin` pass cleanly, then run the On-Device Verification Guide for VP9/Opus playback, overlay startup, GIF export + `"Edit Finished File"`, and joined GIF/MP3 exports.

## Phase 164: MediaStyle Notification Player Restoration Across All Players (Option A)
* Timestamp: 2026-12-17T05:33:00-08:00
* One-line summary: Restored Media3's rich `MediaStyle` Notification Player (`1001`) across Main, Floating Video, Mini, Widget, and Background players (Option A) by stopping `PlaybackService.onStartCommand()` from overwriting `1001` with the plain fallback notification or killing idle/recovery self-intents.
* Files touched:
  - app/src/main/java/shura/media/service/PlaybackService.kt
  - BLUEPRINT.md
  - receipts/RECEIPTS_032.md
* What was actually done:
  - `PlaybackService.kt` (`L213–225`, `L1875–1949`): Changed `promoteSessionNotificationNow(forceForeground)` to return `Boolean` (`true` only when `mediaSession != null`, `player.mediaItemCount > 0`, and `onUpdateNotification` succeeds). Updated `onStartCommand()` `"ACTION_VIDEO_OVERLAY"`, `"ACTION_MINIPLAYER"`, and `"ACTION_OVERLAY"` to run `applyStagedPlaybackRequest()`, `showOverlay(...)`, and `promoteSessionNotificationNow(forceForeground = true)` directly, calling `ensureForegroundNotificationSlotForOverlayStart(abortAfterSatisfyingContract = true)` only if `promoteSessionNotificationNow` returns `false` (empty queue) or `canDrawOverlays` is false. Removed `ensureForegroundNotificationSlotForOverlayStart()` from `"ACTION_APPLY_STAGED"` and `"ACTION_HIDE_OVERLAY"`, and updated `else ->` so only `intent == null` (OS sticky restart while completely idle) performs teardown while Media3's internal `intent != null` bare self-intents run `applyStagedPlaybackRequest()` and pass straight through to `super.onStartCommand()`.
* How it was verified: Static verification only — Python brace/paren/bracket delimiter tokenizer across all `.kt` files under `app/src/main/java` (`69` files scanned, `0` errors), targeted `grep` audit of `PlaybackService.kt`, silent workspace security scan (`0` exposed keystores/credentials), and workspace `compile_applet` + `lint_applet`. Local `./gradlew` / Android SDK is not installed in this container; Android Gradle compilation runs on GitHub Actions CI after export and on-device testing has not run.
* Any deviation from what was requested: None (implemented Option A strictly as approved).
* Any known issue or follow-up needed: Export/push to GitHub Actions CI for `assembleDebug`/`assembleMinifiedDebug`, then run the On-Device Verification Guide across Main Player, Floating Video Player, Mini Player, Background Play, and empty-queue Widget overlay launch.
