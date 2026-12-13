# Roadmap

Goal: a personal Windows download manager that matches or beats IDM, built on AB Download Manager.
Status markers: `[todo]`, `[in progress]`, `[done]`. One phase per session (big phases may take several).

## Feature gap: AB today vs goal

Checked against upstream AB `f15b691c` on 2026-12-01. **Has** = works today, **Partial** = exists but
incomplete, **Missing** = not there.

| Feature | Status | Notes / where |
|---|---|---|
| Segmented multi-connection HTTP | **Has** | `HttpDownloadJob`; default 8, UI allows up to 256 |
| Dynamic segment splitting (IDM-style) | **Has** | `PartSplitSupport`, `dynamicPartCreationMode` |
| Crash-safe resume | **Has** | 1 s autosave, flush-before-save, atomic JSON writes. Phase 2: local hard-kill test compares bytes; real downloads checked by final hash (758 MB) / sampled ranges (1 GB) |
| Resume validation (size/ETag) | **Has** | `FileChangedException`, `ServerResumeSupportChangeException` (tested) |
| Retry / network loss | **Has** | Phase 2: `DownloadRetryPolicy` — backoff 2–15 s, waits indefinitely on network errors (IDM-like auto-resume), dead links (4xx) fail fast |
| Engine automated tests | **Has** | `integration/remote/src/test` (9 tests: auth, LAN-only, actions); `downloader/core/src/desktopTest` (148 tests incl. HLS, DASH, yt-dlp, queues, mirrors, torrent, post-download tools; 4 opt-in real-internet tests) |
| Servers that reject "fake browser" clients | **Partial** | Default UA is Chrome 120; some servers (e.g. Hetzner speed test) drop requests with a Chrome UA. Works with a custom UA in settings; automatic UA fallback is todo |
| Speed limiter (global + per download) | **Has** | `SpeedLimiter`, `OkioCustomizedThrottler` |
| Queues, max concurrent, ordering | **Has** | `QueueManager`, `DownloadQueue` |
| Scheduler (days + start/stop time) | **Has** | `ScheduleTimes` per queue; Phase 6: by the clock (sleep), over midnight, missed starts made up, scheduler for all queues |
| Categories (by extension, folder per category) | **Has** | `shared/app/.../util/category`; URL patterns, a host name matches that host and its sub domains (Phase 6) |
| Auto-shutdown after download / queue | **Has** | Phase 6: shut down, sleep, hibernate or exit the app; only when the queue really completed |
| Per-host settings, proxy (incl. PAC/system), DNS-over-HTTPS, custom UA | **Has** | settings pages |
| Batch download (pattern links), clipboard, CLI, QR share | **Has** | |
| Checksum | **Has** | Phase 7: expected checksum (MD5/SHA-1/SHA-256/SHA-512) checked automatically when a download completes; Checksum column, notification, "Verify Checksum"; manual checker page |
| Chrome/Edge integration | **Has** | 17/17 capturable test cases caught in Chrome (2026-12-02), no file lost when the app is down, slow or refusing; native messaging works. Edge last tested in Phase 3. POST/blob/data stay in the browser by design |
| Browser context menu | **Has** | "Download with AB DM", "download selected links", Phase 3: "download all links on this page" |
| Video grabber — direct media | **Partial** | `video/*`/`audio/*` responses listed per tab in popup |
| Video grabber — HLS | **Has** | Phase 4a: master/quality/audio, fMP4, byte range, AES-128, FFmpeg merge. 4b: links that work only once, playlists made by the page. Missing: live, subtitles |
| Video grabber — DASH | **Has** | Phase 4b: SegmentTemplate/Timeline/List/Base, quality + audio choice. Missing: live, several periods, subtitles |
| yt-dlp integration | **Has** | Phase 5: own download type, quality/audio choice, pause/resume, installs and updates yt-dlp itself, browser button. Missing: logins (cookies), playlists, live, subtitles |
| Refresh expired links | **Has** | Phase 7: "Refresh Link" takes the next browser download of the same size as the new link (IDM-like); no automatic refresh without the browser |
| Mirrors | **Has** | Phase 7: Mirrors field (add/edit), parts spread over all links, failing links skipped, main link down at start handled |
| Torrent + magnet | **Has** | Phase 8: own download type on an external aria2c (D-034); magnet / .torrent (web or file), file selection, seed ratio/time, upload limit, extra trackers, opt-in Windows handler. Missing: proxy for peers, uTP, BitTorrent v2, seeding after the app exits |
| Post-download actions (extract, FFmpeg convert, run command) | **Has** | Phase 9 (D-035): extract (7-Zip or Windows tar), FFmpeg presets, own command, open folder; a set for all downloads and per category. Missing: archive passwords, per-download choice in the add dialog |
| LAN web UI for phone | **Has** | Phase 10 (D-036): own opt-in server (port 15152), LAN-only, token from a QR code; list, add links, pause/resume, queues, stop all, speed limit. Missing: HTTPS, delete, per-download details |
| Android app | **Has** | Phase 12: signed APK (`com.myidm.android`), engine features in common code; no yt-dlp/torrent/FFmpeg/extension (D-039) |
| Windows installer | **Has** | Phase 11: MyIDM NSIS installer + portable zip with the unpacked extension, own data folder, own auto-updater (D-047); no Authenticode signature |
| DRM bypass | **Never** | Out of scope by rule |

## Phases

### Phase 1 — Setup & docs `[done]`
- Explore AB, extension, XDM grabber; build & run AB on Windows; write CLAUDE.md + docs/*.

### Phase 2 — Download engine hardening `[done]` (2026-12-01)
- [x] Engine test harness (`TestHttpServer` on JDK HttpServer, `EngineFixture`), 15 end-to-end scenarios.
- [x] Hard-kill crash/resume test (`CrashHarness`/`CrashWorker`): saved progress matches bytes on disk (local test).
- [x] Network-loss handling: `DownloadRetryPolicy` (backoff 2–15 s, indefinite wait on any transport error,
      first-attempt 5xx retried, 4xx dead links fail fast). Fixed 3 real bugs found by tests/real downloads.
- [x] Real downloads with 3 hard kills each + hash/size check (Debian ISO 758 MB with official SHA-256, Hetzner 1 GB).
      The "2+ GB" target was replaced by these two runs (bandwidth ~3 MB/s); a 2 GB run adds nothing new.
- [x] Upstream #1575 (restore state on storage failure) merged.
- Moved to later phases (see "Engine follow-ups" below): settings toggle for indefinite retry, UA fallback,
  adaptive connection count, disk-full/AV-lock tests on Windows, per-connection UI details.

#### Engine follow-ups (pick up in Phase 6/7 or a small "2b" session)
- Settings UI switch for `retryNetworkErrorsIndefinitely` (default on, not exposed yet).
- UA fallback: when a server closes the connection before any response with the default Chrome UA, retry the
  probe with a neutral UA and keep it for that download (seen on `nbg1-speed.hetzner.com`).
- Adaptive connections: lower the connection count for a host after resets/429 (proof.ovh.net blocks the IP for
  several minutes after ~8 parallel connections); maybe a per-host max-connections default.
- Disk-full and file-locked (antivirus) behaviour on Windows (upstream #1575 covers storage failure restore; untested here).
- Per-connection speed/status details in the progress window.

### Phase 3 — Browser integration `[done]` (2026-12-01)
Work in `ab-download-manager-browser-integration` (and app server only if needed).
- [x] Measured with an automated e2e kit (`e2e/`, 19 cases, Chrome 159 + Edge 158, mock app, control run).
      Results: `docs/BROWSER-CAPTURE-RESULTS.md`.
- [x] `onDeterminingFilename` evaluated: **not needed** — after takeover no partial files are left behind;
      the real problem was the app-down path (below).
- [x] Fallback fixed: with the app down or refusing, Chrome/Edge used to **lose** the file; now the browser
      download is paused, then resumed if the app does not take it.
- [x] New option "Capture All Browser Downloads" (default on): unregistered types / files without a name are caught.
- [x] Native messaging on Windows: fixed extension id via manifest key, allowed in the app, registered for Chrome
      and Edge; ping verified from both with the packaged app.
- [x] Context menu "Download all links on this page". ("Download video on this page" moves to Phase 4.)
- [x] Real end-to-end: Chrome + Debian mini.iso (64 MB), Edge + Debian netinst (758 MB, redirect), hashes match.
- [x] Steps to load the unpacked build documented in CLAUDE.md.
- Left for later: POST-form downloads (app would need the request body), Firefox build not tested,
  per-site/user allow list UI for "capture all", automatic test of the real context menu click.

### Phase 4 — Video grabber (HLS/DASH) `[done]` (leftovers: 4c)
Design from `docs/XDM-GRABBER-NOTES.md` (ideas only, no XDM code).

**4a HLS `[done]` (2026-12-02)**
- [x] Engine: master playlists (best or chosen variant + separate audio), fMP4/`EXT-X-MAP`, byte ranges, AES-128,
      captured headers for segments/keys, segment errors retried/reported, DRM reported at once.
- [x] FFmpeg merge to MP4 (external process). Without FFmpeg a stream with separate audio stops with a clear error,
      keeps its segments and finishes after FFmpeg is installed.
- [x] App: quality and audio choice in the add dialog (compiled, **not yet looked at in a running window**).
- [x] Extension: detection by Content-Type, master + chosen variant, cookies/referer kept, no audio/I-frame entries.
- [x] Public streams through browser + app (Mux 20 MB, Apple fMP4 40 MB): full decode without errors.

**4b DASH and one-time playlists `[done]` (2026-12-02)**
- [x] DASH in the engine (D-023: same downloader as HLS): SegmentTemplate (number, time, timeline), SegmentList,
      SegmentBase in 4 MB ranges, WebM, BaseURLs, presentationTimeOffset; DRM reported (also when only the media tells it).
- [x] Extension: `.mpd`/`dash+xml`, qualities listed; page hook captures playlist texts (one-time links, blob: playlists,
      links that need a Referer); the app uses them when the link does not work and keeps them until finished (D-024).
- [x] Variants are no longer loaded by the extension itself (it could use up one-time links the player needs).
- [x] App: pasted `.m3u8`/`.mpd` links open as "HLS / DASH" with an `.mp4` name; codec shown in the quality list.
- [x] Fixed: download stuck forever (engine race, HTTP + HLS), audio out of sync after merging, quality swapped by the
      edit dialog.
- [x] Public DASH streams through browser + app: full decode without errors. DRM stream refused.

**4c leftovers `[todo]`** (small, pick up when needed)
- DASH with several periods (inserted ads) and live; subtitles; audio groups with other codecs (AC-3/EC-3) for the same video; live playlists (only the segments listed
  at the start are downloaded today); streams whose init section changes in the middle are only joined.
- "Download video on this page" context menu; get FFmpeg automatically (D-006).
- One-time AES-128 keys (only playlists are captured); Firefox has no page hook (MV2).
- Qualities in the popup are in the order of the manifest, the same height twice differs only in the bitrate.

### Phase 5 — yt-dlp integration `[done]` (2026-12-03)
- [x] New download type with an external `yt-dlp.exe` (installed and updated into `.abdm/system/tools`, SHA-256 checked).
- [x] Quality or audio only (m4a/mp3) in the add dialog (**not yet looked at in a window**); progress; pause ends the whole
      process tree, resume continues the partial files; a yt-dlp left over from a crash is ended first; the app's proxy is used.
- [x] Links of well-known video pages open as yt-dlp; extension: button in the popup and context menu "Download video on this
      page" (only the link is sent, no cookies).
- Later: logins (cookies), playlists, live, subtitles, PAC proxy.

### Phase 6 — Queue, scheduler, categories, auto-shutdown polish `[done]` (2026-12-04)
- [x] Fixed: a queue whose last item failed or was paused counted as complete (could shut the PC down); quick queue
      events were lost by the debounce; an item downloaded outside the queue was not waited for.
- [x] Scheduler by the clock (a long delay did not count PC sleep), stop time over midnight belongs to the start day, a start
      missed while the app was closed is made up (not when the user stopped the queue in that window).
- [x] Scheduler for all queues (Settings > Download Engine), for queues without their own; empty queues are left alone.
- [x] "When Done": nothing, shut down, sleep, hibernate, exit the app (queue and single download); the alert can't run twice.
- [x] Notification when a queue is done (completed/failed/paused counts, can be turned off); "Later" button in the add dialog
      (Main queue, not started); category URL patterns: host names match only that host and its sub domains.
- Not done / later: sleep and hibernate never really run (this PC has Modern Standby); dialogs not looked at in a window;
  "download later" in the multi-add dialog; a power action stops downloads of other queues too (as before).

### Phase 7 — Link refresh, mirrors, checksum verify `[done]` (2026-12-04)
- [x] Checksum auto-verify after completion (MD5/SHA-1/SHA-256/SHA-512): Checksum column, notification, "Verify Checksum" (D-033).
- [x] "Refresh Link" like IDM: opens the download page, the next browser download of the same file (same size) gives the item its
      new link and cookies, then it resumes; another size is added as a normal download (D-031).
- [x] Mirrors: Mirrors field in add/edit, parts spread over all links, a failing link rests (failover), main link down at start,
      cookies only to the same host (D-032).
- Later: automatic refresh without the browser (e.g. re-open a redirect link that hands out signed links); refresh for HLS /
  yt-dlp items; mirrors from the browser extension / metalink files; per-link speed in the progress window.

### Phase 8 — Torrent + magnet `[done]` (2026-12-09)
- [x] Engine: one aria2c 1.37.0 for the app, over JSON-RPC on 127.0.0.1 with a random secret; installed by the app (pinned zip,
      SHA-256 checked) or taken from the PATH (D-034).
- [x] New download type `TorrentDownloadItem`: magnet links, `.torrent` from the web (through the app's proxy) or from disk;
      pause/resume, crash/kill of aria2 handled, speed limit, move, delete with files.
- [x] File selection in the add/edit dialogs (check box per file); selected files keep the item's name as root.
- [x] Seeding: ratio and time limits, upload limit (Settings > Download Engine > Torrent); extra public trackers (on by default,
      never for private torrents); DHT on/off.
- [x] Windows: "Open magnet links and .torrent files with this app" (HKCU, opt-in); the exe opens such an argument in the running
      app's add dialog (`gui open-torrent`). Magnet links from the browser and the clipboard become torrents.
- Later: proxy for peer traffic (aria2 can't), uTP, BitTorrent v2, seeding after the app exits, per-file progress in the
  progress window, a "Torrent" category, translations of the new strings.

### Phase 9 — Post-download actions `[done]` (2026-12-09)
- [x] Pipeline after completion, one download after the other: wait for the checksum check (no actions on a mismatch) →
      extract → convert → command → open folder; each result as a notification and in `system/log/post-download-actions.log`.
- [x] Extract: 7-Zip when installed, else Windows' own `tar.exe` (zip, 7z, rar, tar.*), safe (listed, extracted into a hidden
      folder, checked, moved), single top folder not wrapped, optional delete of the archive and its parts.
- [x] FFmpeg presets: MP3, M4A, MP4 (H.264/AAC); the original is kept.
- [x] Own command with `{file}` `{folder}` `{name}`, no shell, file name always one argument, 10 min limit.
- [x] Settings > After Download: a set for every download and an own set per category (outside the upstream `Category`).
- Later: archive passwords, per-download choice in the add dialog, move to another folder (the download list would lose the
  file), extract inside a multi-file torrent folder, translations.

### Phase 10 — LAN web UI for phone `[done]` (2026-12-09)
- [x] Separate opt-in server `integration:remote` (port 15152), only local-network clients; the 127.0.0.1 integration API is not
      served there (D-036).
- [x] Pairing: random 256-bit token, QR code + link in Settings > Phone Access (token in the URL fragment), Bearer header,
      constant-time compare, wrong-token limit per address, "New token" unpairs all phones.
- [x] Responsive page (no framework, no build step): Active / Completed / Queues, progress, speed, time left, pause / resume / start,
      add links (start now or Main queue; reports links that need a decision on the PC), queue start/stop, stop all, speed limit.
- Later: HTTPS (self-signed), delete from the phone, per-download details (parts, errors), a list of paired phones, page
  translations, push instead of polling.

### Phase 11 — Polish, installer, release build `[done]` (2026-12-09)
- [x] Our own build "MyIDM" (D-037): exe/installer/Start menu/uninstall entry/window names, own upgrade UUID, publisher, About
      ("Based on AB Download Manager") and links to our fork; installs next to an official AB instead of over it.
- [x] Data in `%USERPROFILE%\.myidm`; the first start copies `.abdm` once (crash-safe, old folder untouched).
- [x] Built-in updater off (it would have replaced our build with upstream AB).
- [x] NSIS installer + portable zip (`createReleaseFolderForCi`) carry the unpacked extension (`extension\chrome`, renamed
      "MyIDM Browser Integration", same id) and a "Browser Extension Folder" Start-menu shortcut. Self-signed CRX: not possible
      (Chrome/Edge refuse off-store CRX files), so the extension is loaded unpacked once.
- [x] Release checklist `docs/RELEASE.md` (version scheme `v<upstream>-myidm.<n>`, build, test, publish).
- [x] Own logo (D-038) in the app, exe, installer, extension and phone page.
- [x] First release **v1.11.3-myidm.1** on https://github.com/kanharaghuwanshi/myidm/releases and install website
      https://myidm.vercel.app (repo `myidm`, Vercel, D-038).
- Later: code signing (SmartScreen warns), uninstall removing
  the native messaging / magnet registry keys, Firefox build.

### Phase 12 — Android app, multipage website, extension zips `[done]` (2026-12-09)
- [x] MyIDM for Android (D-039): own app id `com.myidm.android`, name, icons, updater off; signed universal APK (Android 8+).
- [x] Release v1.11.3-myidm.2 with Windows, APK and the extension zip; website split into pages (Features with a Windows/Android
      comparison, Download, Android, Browser extension, Release notes, FAQ, Privacy), generated by `myidm/site/build.py`.
- [x] Extension: `npm run package:zips` (unpacked zip + store zip without the key), `store/STORE-LISTING.md` with texts,
      permission reasons, screenshots and promo tile for Edge Add-ons / Chrome Web Store (submitting needs the user's account).
- Later: test the APK on a phone; Google Play / F-Droid; publish the extension in the stores (then allow its store id in
  `NativeMessaging.kt`); Firefox build.

### Phase 13 — Download buttons on page items `[done]` (2026-12-10)
- [x] Extension option "Download Buttons on Pages" (options page + popup, off by default): a download button on video
      thumbnails (YouTube, youtu.be, Vimeo, Dailymotion, Twitch, Instagram, TikTok, Facebook links that show a picture), big
      `<video>` players and links to the registered file types. Video pages go to yt-dlp, files and plain video files directly (D-040).
- [x] The app's Add Download window, when opened from such a button, has "Don't show this window for page download buttons";
      Settings > Browser Integration can turn the window back on. Off = added and started at once.
- Later: buttons on images; per-site on/off; Firefox check.

### Phase 14 — UI polish and progress widget `[done]` (2026-12-12, released untested as v1.11.3-myidm.4)
- [x] Windows fade in (D-041), a taken port is explained instead of crashing, flat compact settings with search (D-042).
- [x] Floating progress widget: bar, pill, ring, speedometer, speed graph (D-043).
- [x] "Download First": priority list, the first one gets most of the connections (D-044).
- Later: progress on the taskbar button, download history with statistics.

### Phase 15 — UI redesign `[done]` (2026-12-12, released as v1.11.3-myidm.5)
- [x] Flat design system as the default of the desktop app (D-045).
- [x] Popups, priority list in the progress popup, widget as one growing card, all other windows.
- [x] Extension 1.6.0: shadcn/ui instead of daisyUI.
- [x] User review, merge, release.
- [x] New website screenshots.

### Phase 16 — Auto-update `[done]` (2026-12-13, released as v1.11.3-myidm.6)
- [x] Signed release manifest, daily/manual check, release notes, skip and remind later (D-047).
- [x] Resumable download, verification, install with rollback, recovery after a shutdown.
- [x] Window, badge, Settings > Updates; `scripts/myidm/release.ps1`.
- [ ] First real update over the internet: possible when the release after the first one with the updater is published.

## Upstream sync
Every few phases: `git fetch upstream && git merge upstream/master` (upstream still uses `master`) on a `sync/upstream-<date>` branch off `main`,
build, smoke-test, merge. Keep our code in new files/packages where possible to keep conflicts small.
