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
| Engine automated tests | **Has** | Phase 2: `downloader/core/src/desktopTest` (22 tests + opt-in real-internet kill test) |
| Servers that reject "fake browser" clients | **Partial** | Default UA is Chrome 120; some servers (e.g. Hetzner speed test) drop requests with a Chrome UA. Works with a custom UA in settings; automatic UA fallback is todo |
| Speed limiter (global + per download) | **Has** | `SpeedLimiter`, `OkioCustomizedThrottler` |
| Queues, max concurrent, ordering | **Has** | `QueueManager`, `DownloadQueue` |
| Scheduler (days + start/stop time) | **Has** | `ScheduleTimes` per queue |
| Categories (by extension, folder per category) | **Has** | `shared/app/.../util/category` |
| Auto-shutdown after download / queue | **Has** | `PowerActionConfig.Type.Shutdown`, power-action alert window |
| Per-host settings, proxy (incl. PAC/system), DNS-over-HTTPS, custom UA | **Has** | settings pages |
| Batch download (pattern links), clipboard, CLI, QR share | **Has** | |
| Checksum | **Partial** | Expected checksum stored per item + manual checker page; **no auto-verify on finish** |
| Chrome/Edge integration | **Has** | Phase 3: 16/16 capturable test cases caught in Chrome + Edge, no file lost when the app is down, native messaging works. POST/blob/data stay in the browser by design |
| Browser context menu | **Has** | "Download with AB DM", "download selected links", Phase 3: "download all links on this page" |
| Video grabber — direct media | **Partial** | `video/*`/`audio/*` responses listed per tab in popup |
| Video grabber — HLS | **Partial** | Media playlists with `.ts` only; no master/quality choice, no fMP4, no AES-128, no separate audio, no remux |
| Video grabber — DASH | **Missing** | |
| yt-dlp integration | **Missing** | |
| Refresh expired links | **Partial** | User can edit a download's link manually; no automatic refresh |
| Mirrors | **Missing** | |
| Torrent + magnet | **Missing** | |
| Post-download actions (extract, FFmpeg convert, run command) | **Missing** | Hook exists: `actions/onevennts/getOnDownloadCompletionAction.kt` |
| LAN web UI for phone | **Missing** | Local Ktor server exists but bound to 127.0.0.1 with only add/ping/queues |
| Windows installer | **Has** | NSIS via `installer-plugin` (`createInstallerNsis`) |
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

### Phase 4 — Video grabber (HLS/DASH) `[todo]`
Design from `docs/XDM-GRABBER-NOTES.md` (ideas only, no XDM code).
- Extension: HLS by Content-Type too; DASH detection (`.mpd`, `dash+xml`); page-world playlist-body capture.
- App: HLS master playlist → quality + audio picker; fMP4/`EXT-X-MAP`; AES-128; separate audio rendition.
- New `DashDownloader` (SegmentBase/List/Template/Timeline).
- Merge/remux with FFmpeg (external, user-installed or auto-fetched) — D-006.
- DRM detection → clear "not supported" message.
- May need 2 sessions: 4a HLS completeness, 4b DASH + merge.

### Phase 5 — yt-dlp integration `[todo]`
- New download type backed by an external `yt-dlp.exe` process (auto-download/update into `.abdm/system/tools`).
- Format list → picker (reuse Phase 4 dialog); progress parsing; pause = kill + `--continue`.
- Browser button "Download with yt-dlp" for supported sites.

### Phase 6 — Queue, scheduler, categories, auto-shutdown polish `[todo]`
Mostly exists already; only fill gaps found while using it.
- Global scheduler (not only per-queue), more power actions (sleep/hibernate/exit app), category rules by
  URL/host, sound/notification options, "download later".

### Phase 7 — Link refresh, mirrors, checksum verify `[todo]`
- Refresh expired link: re-open source page/redirect link with captured cookies; "refresh address" flow like IDM
  (catch the new link from browser for an existing download).
- Mirrors: multiple URLs per item, segments spread across mirrors, failover.
- Checksum auto-verify after completion (MD5/SHA-1/SHA-256/SHA-512), result shown in list.

### Phase 8 — Torrent + magnet `[todo]`
- Pick engine (decide in DECISIONS.md first): libtorrent binding vs external aria2c process. Licence check needed.
- New download type, file selection, seeding ratio/limits, magnet handler registration on Windows.

### Phase 9 — Post-download actions `[todo]`
- Action pipeline on completion: verify checksum → extract (zip via JDK; 7z/rar via external 7-Zip) → FFmpeg
  convert presets → run custom command → move/open folder.
- Per-category default actions.

### Phase 10 — LAN web UI for phone `[todo]`
- Separate opt-in server bound to LAN, auth (token/QR pairing), HTTPS optional; small responsive web UI:
  list, add link, pause/resume, queue control, speed limit.
- Never expose the existing 127.0.0.1 integration API on LAN.

### Phase 11 — Polish, installer, release build `[todo]`
- Branding of our build, NSIS installer, extension packaging for Chrome/Edge (unpacked or self-signed CRX),
  upgrade/migration of `.abdm` data, release checklist.

## Upstream sync
Every few phases: `git fetch upstream && git merge upstream/master` (upstream still uses `master`) on a `sync/upstream-<date>` branch off `main`,
build, smoke-test, merge. Keep our code in new files/packages where possible to keep conflicts small.
