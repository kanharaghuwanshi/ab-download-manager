# Architecture — AB Download Manager (our fork)

Snapshot of upstream AB at `f15b691c` (Dec 2026, version line 1.11.x). Kotlin, Compose
Multiplatform (desktop + Android), Koin DI, Decompose navigation, kotlinx.serialization,
OkHttp for networking, Ktor (CIO) for the local integration server.

## Repositories in the workspace

| Folder (under `MyIDM/`) | Role | Licence |
|---|---|---|
| `ab-download-manager` | **Main app** (this repo). Fork: `kanharaghuwanshi/ab-download-manager`, upstream `amir1376/ab-download-manager` | Apache-2.0 |
| `ab-download-manager-browser-integration` | Browser extension (Chrome MV3 / Firefox). Fork: `kanharaghuwanshi/ab-download-manager-browser-integration` | Apache-2.0 |
| `xdm-reference` | XDM source, **read-only reference** for the video grabber | GPL-3.0 — never copy |

## Gradle modules

| Module | What lives there |
|---|---|
| `downloader:core` | The download engine. KMP (`commonMain` + `desktopMain`/`androidMain`). Download items, jobs, parts, destinations, queues, scheduler, speed limiter, JSON file DB. Package `ir.amirab.downloader`. |
| `downloader:monitor` | Read-only UI-facing state of downloads (`DownloadMonitor`, `IDownloadItemState`, `ProcessingDownloadItemState`, speed calc). |
| `integration:server` | Ktor CIO server on `127.0.0.1:<port>` (default **15151**) that the browser extension / CLI talk to. |
| `integration:remote` | MyIDM Phase 10 (D-036): opt-in phone / LAN server (default **15152**): `RemoteServer` (start/stop/status), `RemoteRoutes` (static page from `resources/remote-web` + `/api/*` with bearer token), `RemoteAccess` (LAN-only addresses, token, LAN IP list), `FailedAuthLimiter`, `RemoteHandler` interface + JSON models. Tests in `src/test`. |
| `shared:app` | Platform-neutral app layer: `DownloadSystem`, categories, settings definitions, "downloader in UI" adapters (`HttpDownloaderInUi`, `HLSDownloaderInUi`), shared Compose pages, `DefinedPaths`. |
| `shared:utils`, `shared:compose-utils`, `shared:config`, `shared:resources(+contracts)` | Utilities, Compose helpers, datastore config, strings/icons. |
| `shared:updater`, `shared:auto-start` | Self-update: ours in `selfupdate` + `desktop/update` (D-047), upstream's is off (`UpdatesOff.kt`, D-037) and OS auto-start. |
| `desktop:app` | Desktop entry point, DI (`di/Di.kt`), all desktop pages, CLI, native-messaging host, tray, power actions. Package `com.abdownloadmanager.desktop`. |
| `desktop:shared`, `desktop:app-utils`, `desktop:mac_utils`, `desktop:slf4j-impl` | Desktop helpers. |
| `android:app` | Android app (not a goal for us; keep it compiling but don't invest). |
| `compositeBuilds/plugins`, `compositeBuilds/shared`, `buildSrc` | Build logic: git-version plugin, installer (NSIS) plugin, platform helpers. Version comes from git tag/branch. App name / data folder: `buildSrc/.../VersionUtil.kt` (MyIDM, D-037). `desktop/app/myidm-release.gradle.kts` puts the built extension into release builds (`extension/chrome`). Release steps: `docs/RELEASE.md`. |

Packaging uses the **Nucleus** plugin (`dev.nucleusframework`, a Compose-desktop packaging fork). Three
launchers are produced: the GUI app, `ABDownloadManagerCli`, and `ABDownloadManagerNativeMessagingHost`.

## Download engine (`downloader/core/src/commonMain/kotlin/ir/amirab/downloader/`)

Core types:

- `IDownloadItem` (`downloaditem/IDownloadItem.kt`) — persisted item: id, folder, name, link, contentLength,
  status, preferredConnectionCount, speedLimit, fileChecksum. Implementations:
  `http/HttpDownloadItem.kt`, `hls/HLSDownloadItem.kt` (polymorphic JSON).
- `Downloader<Item, Job, Credentials>` (`Downloader.kt`) + `DownloaderRegistry` — plugin point. **A new download
  type (yt-dlp, torrent, DASH…) = a new `Downloader` + `DownloadJob` + `IDownloadItem` + a `DownloaderInUi`
  in `shared:app`, registered in `desktop/app/.../di/Di.kt`.** Currently registered: `HttpDownloader`, `HLSDownloader`.
- `DownloadJob` (`downloaditem/DownloadJob.kt`) — live object per download: boot / resume / pause / reset,
  auto-saver (every 1 s), status flow, `onDownloadFinished` → `destination.onAllPartsCompleted`.
- `DownloadManager` (`DownloadManager.kt`) — owns jobs, add/delete/pause/resume, duplicate strategy, global
  `SpeedLimiter`, emits `DownloadManagerEvents` (`OnJobAdded/Starting/Started/Canceled/Completed/Changed/Removed`).

HTTP path (`downloaditem/http/HttpDownloadJob.kt`, ~775 lines — the heart of the engine):

1. `fetchDownloadInfoAndValidate()` — `client.test()` (HEAD/GET probe via `OkHttpHttpDownloaderClient`),
   learns `resumeSupport`, length, ETag, Last-Modified. On resume it throws
   `FileChangedException` if length/ETag changed and `ServerResumeSupportChangeException` if resume support vanished.
2. `createPartsIfNotCreated()` — `splitToRange(minPartSize, connectionCount, size)` → list of `RangedPart(from,to,current)`.
   Unknown length → one blind part.
3. `prepareDestination()` — `SimpleDownloadDestination` creates the file (sparse allocation via
   `EmptyFileCreator`, optional `.abdm`-style incomplete extension).
4. `beginDownloadParts()` — starts up to N `HttpPartDownloader`s. **Dynamic segmentation (IDM-style):** when a part
   finishes and fewer than N are active, the part with the largest remaining length is split
   (`PartSplitSupport`) and a new connection takes the second half.
5. Each `PartDownloader` (`part/PartDownloader.kt`) retries itself (10 tries, 1 s apart), then reports `injured()`;
   when all active parts are injured the job does `downloadFailedRetryOrPause()`, which asks
   **`downloaditem/DownloadRetryPolicy.kt`** (MyIDM): network errors (any transport-level `IOException` in the
   cause chain except HTTP status, destination/validation and certificate errors) → exponential backoff 2 s…15 s and, with
   `DownloadSettings.retryNetworkErrorsIndefinitely` (default on), never give up (download waits for the network);
   408/429/5xx/other I/O → backoff up to `maxDownloadRetryCount` (app default 3); other 4xx on the first attempt →
   fail at once. The counter resets whenever progress was made. Same policy is used by `HLSDownloadJob`.
6. Speed limit: each part reads through a list of `SpeedLimiter`s (global + per-job) using
   `utils/speedlimiter/OkioCustomizedThrottler.kt`.
7. Crash-safe resume: auto-saver calls `saveState()` → `destination.flush()` **then** writes parts JSON, so saved
   progress never exceeds bytes on disk. Writes use `TransactionalFileSaver` (write `x.json.tmp`, atomic move).

HLS path (`downloaditem/hls/`, mostly rewritten in Phase 4a):
- `HLSPlaylistLoader` loads the link; a master playlist is resolved to the chosen (`selectedVariant`/`selectedAudio`
  of `IHLSCredentials`) or best variant plus its audio → `HLSResponseInfo(tracks, master)`. DRM and non-playlists throw
  critical `DownloadValidationException`s.
- `HLSSegmentPlanner` turns the tracks into `MediaSegment` parts (absolute links, init sections, byte ranges, key link
  + IV, `track` 0 = video, 1.. = audio). Part ids: track * 1e9 + position.
- `HLSRequests` decides which captured headers go to segments/keys/sub playlists (cookies only on the same host).
- `HLSKeyStore` fetches AES-128 keys once, keeps them in `downloadData/<id>/keys`, decrypts while downloading.
- `HLSPartDownloader` downloads one part into `downloadData/<id>/<partId>`; `HLSDownloadDestination` joins the parts per
  track and calls `media/MediaMuxer` (`FFmpegMediaMuxer`: `system/tools/ffmpeg.exe`, then PATH; stream copy, input
  format fixed by content sniffing) when there are several tracks or another container is wanted.
- UI: `shared/app/.../downloaderinui/hls/add/HLSQualityConfigurables.kt`.
- DASH (Phase 4b, `downloaditem/dash/`): the same downloader, `HLSPlaylistLoader` looks at the text. `DashManifest` parses
  it into representations (exposed as the same `HLSMaster` choices, keys `dash:<representation id>`), `DashLoader` makes
  `DashTrack`s; `StreamTrack` is the common interface of HLS and DASH tracks (`key` = which quality, parts of another
  key are never reused). Single files are split into 4 MB ranges.
- `capturedPlaylists` (credentials/item): playlist texts from the browser, used when the link does not answer with a playlist.
- Merging: `FFmpegMediaMuxer` reads the start time of every track and delays the later ones (`-itsoffset`).
- Not supported: live, subtitles, DASH with several periods (see ROADMAP 4c).

yt-dlp path (Phase 5): `downloaditem/ytdlp/` (common: item, credentials, `YtDlpFormat`, `YtDlpDownloadJob`, interface
`YtDlpTool`) and `ytdlp/` (desktop: `ExternalYtDlp` runs the process, `YtDlpArguments`, `YtDlpInstaller`, `ToolFinder`).
Media is downloaded into `downloadData/<id>`, the finished file is moved to the output. `desktop/ytdlp/YtDlpFactory.kt` connects
it with the app's proxy and HTTP client. UI: `shared/app/.../downloaderinui/ytdlp/`. A silent add waits up to 2 minutes for the
title (`DownloaderInUi.silentNameTimeout`). Extension: `src/ytdlp/YtDlp.ts`, payload type `"ytdlp"`.

Queues & scheduler (`queue/`): `QueueManager`, `DownloadQueue` (max concurrent, order, start/stop),
`ScheduleTimes` (days of week + start/end time). Persisted by `QueueFileStorage`.
MyIDM (Phase 6): `QueueSchedule` turns `ScheduleTimes` into points in time (over midnight = start day); every queue has one
job that waits for the next change, at most 20 s, and then looks at the clock (`changeBetween`), so PC sleep and clock changes
are handled. `QueueManager.startMissedSchedules()` (called at the end of `DownloadSystem.boot`) starts queues whose time window
is open, unless `QueueModel.stoppedByUserAt` is inside it (`stopByUser()` from the buttons). The global schedule
(`shared/app/.../util/queue/QueueOptions.kt`, file `config/options/queueOptions.json`) is passed to every queue and used when
it has none of its own. `QueueEvent.OnQueueBecomesEmpty` carries completed/failed/paused counts; power actions run only when
`isComplete`. Power actions: `PowerActionConfig.Type` (+ `ExitApp`, done by `PowerActionComponent`), Windows sleep/hibernate
via `SetSuspendState` in `PowerActionWindows`.

Mirrors (MyIDM, Phase 7, D-032): `HttpDownloadItem.mirrors` (other links of the same file). `HttpDownloadJob` probes the main
link (`probeMainLinkOrMirror`; when it fails, the first mirror that answers gives the size, ETags only from the main link) and
then keeps the mirrors with the same size and range support (`checkMirrors`). `http/MirrorSources.kt` picks a link for every
new connection of a part (fewest connections; a link that failed twice rests 30 s) and builds the request for a mirror
(cookies/auth only on the same host). `HttpPartDownloader` asks it through `sourcePicker` and reports through `onSourceResult`
(a retry counts as a failure of the link used before). Without mirrors it always returns the item itself, as upstream.

Torrents (MyIDM, Phase 8, D-034): `downloaditem/torrent/` (commonMain) — `TorrentDownloadItem` + `TorrentCredentials`
(`selectedFiles`, 0-based, null = all), `TorrentDownloader`/`TorrentDownloadJob` (one `RangedPart` per selected file, retry
policy, `TorrentException` = give up), `TorrentDownloadDestination` (deletes only the torrent's own files), `Bencode` +
`TorrentMetainfo`/`MagnetLink` (info hash, safe paths), `TorrentTool` (interface). desktopMain `torrent/`: `ExternalAria2`
(the aria2c daemon over JSON-RPC, restarts it when it died, magnet metadata cache), `Aria2Rpc`, `Aria2Installer`.

Post-download tools (MyIDM, Phase 9, D-035): desktopMain `postaction/` — `ToolProcess` (external process, no shell, stdin
closed, timeout, kills the tree), `ArchiveExtractor` (7-Zip or Windows tar, safe extract, archive/volume names),
`MediaConverter` (`ConvertPreset` for FFmpeg), `CommandTemplate` (user command with placeholders). Test: `PostActionToolsTest`.

## Engine tests (MyIDM, `downloader/core/src/desktopTest`)

- `testutil/TestHttpServer.kt` — JDK `HttpServer` on 127.0.0.1 with per-file knobs: range on/off, ETag, no
  Content-Length, per-connection throttle, injected status codes, connections cut after N bytes,
  `goOffline()/goOnline()` (same port) to simulate network loss.
- `testutil/EngineFixture.kt` — real `DownloadManager` + file DBs + OkHttp client in a temp folder (mirrors `Di.kt`).
- `testutil/CrashWorker.kt` + `CrashHarness.kt` — run the engine in a child JVM, hard-kill it, restart it, and
  verify that every byte the saved parts claim is really on disk.
- `HttpDownloadEngineTest` (15 scenarios), `CrashResumeTest` (3 hard kills), `DownloadRetryPolicyTest` (unit),
  `RealDownloadKillTest` (opt-in via `ABDM_REAL_URL`, real internet file; `ABDM_TEST_USER_AGENT` overrides the UA).

## On-disk data

Data dir = `%USERPROFILE%\.myidm` (or a portable dir next to the exe). Our build has its own name and data folder (D-037):
`desktop/.../utils/LegacyDataDirMigration.kt` copies an old `.abdm` once when `.myidm` is missing (temp folder + rename;
lock/port, logs, native-messaging manifests, update downloads left out). **Running from source uses the same folder as the
installed MyIDM** — don't run both at once. Layout (`shared/app/.../util/DefinedPaths.kt`):

```
.myidm/
  config/
    appSettings.json            app settings (datastore)
    download_db/
      downloadlist/<id>.json    one IDownloadItem per file (+ lastId)
      parts/<id>.json           RangedParts / MediaSegments progress
      queues/                   queue definitions
      categories/categories.json
      extra_download_settings/  per-download extras (e.g. power action on finish)
      checksum_results.json     MyIDM: result of the automatic checksum check per download id (D-033)
    options/                    proxy, dns, per-host settings; MyIDM: queueOptions.json, torrentOptions.json,
                                postDownloadActions.json
    app.lock, app.port          single-instance lock + live port
  system/
    downloadData/<id>/          HLS segment temp files; MyIDM: meta.torrent of a torrent item
    tools/                      MyIDM: yt-dlp.exe, aria2c.exe
    torrent/                    MyIDM: aria2.log, dht.dat, metadata/<infohash>.torrent (magnet cache)
    log/, update/, native-cache/  (MyIDM: log/post-download-actions.log)
```

## Desktop app (`desktop/app/src/main/kotlin/com/abdownloadmanager/desktop/`)

- `App.kt` → `main`, single-instance check (`utils/singleInstance`), Koin start, `AppComponent`.
- `AppComponent.kt` — root Decompose component: opens windows (add download, settings, queues, categories,
  checksum, batch download, per-host settings, power-action alert, updater…). `externalCredentialComingIntoApp()`
  is where links from browser/CLI/clipboard enter the UI.
- `di/Di.kt` — the whole object graph (DBs, `DownloadManager`, registries, `Integration`, `QueueManager`…).
- `pages/` — Compose UI: `home` (main list, category & queue sidebars), `addDownload` (single / multiple),
  `settings`, `queue`, `category`, `checksum`, `batchdownload`, `poweractionalert`, `perhostsettings`, `singleDownloadPage`.
- `actions/onevennts/` — on-download-completion and on-queue-event actions (power action, cleanup). **Hook point
  for post-download actions (checksum auto-verify, extract, FFmpeg).**
- `integration/IntegrationHandlerImp.kt` — implements `IntegrationHandler` for the Ktor server. MyIDM: browser downloads go
  through `LinkRefreshManager.tryTake` first.
- MyIDM Phase 7: `linkrefresh/LinkRefreshManager.kt` ("Refresh Link" menu action, D-031: wait 3 min for the same file from the
  browser, probe size, replace link/headers/ETag, resume). `shared/app/.../util/checksum/ChecksumVerifier.kt` (booted in
  `MainApplication`): hashes a completed download that has `fileChecksum`, results shown in the Checksum column
  (`pages/home/sections/ChecksumCell.kt`), as a notification (`AppComponent.onChecksumChecked`) and re-run by "Verify Checksum".
- `nativemessaging/` + `cli/nativemessaging` — native messaging host + manifest installer for browsers.
- `cli/` — `ABDownloadManagerCli` commands (add http/hls, pause, resume, remove, show, gui). MyIDM: `gui open-torrent <link>`;
  `App.main` sends a single magnet / `.torrent` argument there (what Windows runs for the registered handler).
- MyIDM Phase 8: `torrent/` — `TorrentFactory` (aria2 with the app's paths, proxy and options), `TorrentOptions` (+ storage),
  `TorrentSettingsUi` (settings group), `TorrentLinkHandler` (HKCU magnet / .torrent keys), `TorrentFilesConfigurableRenderer`.
  UI side in `shared/app/.../downloaderinui/torrent/` (`TorrentDownloaderInUi`, link checker that loads the file list, inputs).
- MyIDM Phase 10: `remote/` — `RemoteOptions` (+ storage, `config/options/remoteAccess.json`), `RemoteHandlerImp` (state from
  `DownloadMonitor`/`QueueManager`, add = silent add dialogs via `AppComponent.openAddDownloadDialog`, pause/resume like the main
  window), `RemoteAccessManager` (booted in `AppComponent` after the UI; options → `RemoteServer.apply`), `RemoteSettingsUi`
  (Settings > Phone Access; `RemotePairingConfigurable` + renderer draws the QR code with qrose).
- MyIDM Phase 9: `postaction/` — `PostDownloadOptions` (+ storage), `PostDownloadActionRunner` (queue, order, reports; fed by
  `DesktopOnDownloadCompletionActionProvider`, notifications in `AppComponent`), `PostDownloadSettingsUi` (Settings > After
  Download, `SettingSection.AfterDownload`).

## Browser integration

Extension repo: `ab-download-manager-browser-integration` (Vite + React + TS, `@samrum/vite-plugin-web-extension`).

- Manifest: Chrome **MV3** (service worker), Firefox MV2. Permissions: webRequest, downloads, cookies, tabs,
  contextMenus, storage, notifications; host `*://*/*`.
- `src/linkgrabber/DownloadLinkInterceptor.ts` — catches downloads:
  `webRequest.onSendHeaders` (records request headers, follows redirects) → `onHeadersReceived` (main/sub frame,
  GET, 2xx, not `text/*`, extension in registered list, size ≥ min, not blacklisted, bypass key not held) →
  sends to app. MV3 cannot block responses, so the browser's own download starts anyway; `downloads.onCreated`
  then calls **`handOverToApp()`** (MyIDM): pause the browser download, wait for the app's answer
  (`request.appDecision`), then cancel + erase it if the app took it, or resume it if the app is down/refused.
  `downloads.onCreated` also captures downloads the browser started by itself (e.g. unregistered types,
  `<a download>` handled late) — with `captureAllBrowserDownloads` (MyIDM, default on) the registered-type list
  is not required there. POST, blob: and data: downloads always stay in the browser.
- MyIDM: `src/manifest/myidm.ts` holds a public `key` that pins the Chrome/Edge extension id of our build to
  `aodbldaikfcepegiaknmifjeflkemjbo`; the app's native messaging manifest (`NativeMessaging.kt`) allows it, and
  on Windows it is registered for Chrome and Edge (HKCU).
- MyIDM context menu: "Download all links on this page" (`CHECK_ALL_LINKS_IN_PAGE` → `getAllLinksInPage()` in
  `utils/LinkExtractor.ts`) besides "Download with AB DM" and "Download selected links".
- MyIDM `e2e/` (own `package.json`, puppeteer-core): local test page with 19 cases, mock app, matrix runner for
  Chrome/Edge (`run.mjs`), native messaging check, real end-to-end check. Results: `docs/BROWSER-CAPTURE-RESULTS.md`.
- Media: `onResponseStarted` for URLs matching `*.m3u8` → HLS; any `video/*`/`audio/*` content-type → direct media.
  Stored per tab (`src/media/MediaOnTab.ts`, `MediaRegistry.ts`) and shown in the popup. Phase 4a: HLS is also found by
  Content-Type; variants are sent as master link + `selectedVariant`.
- Phase 4b: DASH (`DashUtils.ts`, sent as type `hls` with variant `dash:<id>`). `public/page-hook.js` (page world) and
  `public/page-relay.js`, registered by `src/media/PageHook.ts` (`scripting` permission, Chrome/Edge only), pass the text of
  playlists the player loads to `MediaOnTab.processCaptured`; they are added to the request (`playlists`) when the user
  downloads. Messages from the page are untrusted: size and count limits, blacklists as for other media.
- Transport (`src/backend/`): HTTP `POST http://localhost:<port>/add` (10 s timeout, optional API key header) or
  native messaging (`NativeMessagingApi`), via `CompositeAppApi`.

Server endpoints (`integration/server/.../Endpoints.kt`): `POST /add` (shows the add-download UI, supports
`silentAdd`/`silentStart`), `GET /queues`, `POST /ping`, `POST /start-headless-download` (API key required).
Payload items are polymorphic: `"http"` or `"hls"` with link, headers, downloadPage, suggestedName
(`hls` also `selectedVariant`, `playlists`).

## End-to-end flow of one browser download

1. User clicks a link → browser request. Extension `onSendHeaders` stores headers (cookies, referer, UA).
2. `onHeadersReceived` decides it is a download → builds `DownloadRequestItem` → `POST /add` (or native messaging).
3. Ktor `Endpoints.kt` → `IntegrationHandlerImp.addDownloadByGui()` → `AppComponent.externalCredentialComingIntoApp()`.
4. Add-download window (`pages/addDownload/single`) probes the link (`HttpDownloaderInUi`), user picks folder,
   category, queue → `DownloadSystem.addDownload()` (`shared/app/.../util/DownloadSystem.kt`) → `DownloadManager.addDownload()`
   (validate, de-duplicate, assign id, write `downloadlist/<id>.json`, create + boot job).
5. Start now / queue → `DownloadManager.resume(id)` → `HttpDownloadJob.resume()` (steps 1–7 above).
6. `DownloadMonitor` turns job state into UI state (progress, speed, parts) for the list and progress window.
7. All parts complete → `onDownloadFinished` → status `Completed` → `OnJobCompleted` event →
   completion actions (power action, cleanup) and notification.
8. Extension side: `downloads.onCreated` cancels and erases the browser's duplicate download.
