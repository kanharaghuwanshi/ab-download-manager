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
| Crash-safe resume | **Has** | 1 s autosave, flush-before-save, atomic JSON writes. Needs a kill-test to prove it |
| Resume validation (size/ETag) | **Has** | `FileChangedException`, `ServerResumeSupportChangeException` |
| Retry | **Has** | Part-level + job-level, app default 3 retries |
| Speed limiter (global + per download) | **Has** | `SpeedLimiter`, `OkioCustomizedThrottler` |
| Queues, max concurrent, ordering | **Has** | `QueueManager`, `DownloadQueue` |
| Scheduler (days + start/stop time) | **Has** | `ScheduleTimes` per queue |
| Categories (by extension, folder per category) | **Has** | `shared/app/.../util/category` |
| Auto-shutdown after download / queue | **Has** | `PowerActionConfig.Type.Shutdown`, power-action alert window |
| Per-host settings, proxy (incl. PAC/system), DNS-over-HTTPS, custom UA | **Has** | settings pages |
| Batch download (pattern links), clipboard, CLI, QR share | **Has** | |
| Checksum | **Partial** | Expected checksum stored per item + manual checker page; **no auto-verify on finish** |
| Chrome/Edge integration | **Partial** | MV3 extension catches most downloads via webRequest + `downloads.onCreated` cancel. Gaps: POST/blob/data downloads, some JS-triggered downloads, MV3 can't block so browser starts then cancels |
| Browser context menu | **Has** | "Download with AB DM", "download selected links" popup |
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

### Phase 2 — Download engine hardening `[todo]`
Engine is already strong, so this phase is about *proving* it and closing edge cases.
- Add an engine test harness: a local HTTP test server (Ktor/OkHttp MockWebServer) serving files with/without
  Range, ETag changes, slow/flaky responses, 403/503, connection drops.
- Kill-the-process resume test (hard kill mid-download → restart → resume → hash matches).
- Network-loss handling: auto-resume when connectivity returns (IDM-like) instead of erroring after N retries.
- Review defaults: connections, min part size, retry count/backoff (exponential), timeouts.
- Disk-full and file-locked (antivirus) handling on Windows.
- Expose per-connection status in UI if missing details (speed per segment).
- Done when: all harness scenarios pass and a 2+ GB real download survives a kill + resume with correct hash.

### Phase 3 — Browser integration `[todo]`
Work in `ab-download-manager-browser-integration` (and app server only if needed).
- Measure what is missed today (test page with: plain link, redirect, `Content-Disposition`, `<a download>`, JS
  `window.location`, POST form download, blob/data URL, cookie-protected link, Edge).
- Evaluate `chrome.downloads.onDeterminingFilename` for cleaner takeover (see XDM notes §2).
- Fallback: if the app is not running, let the browser keep the download (already partly handled).
- Native messaging install on Windows (registry) for Chrome + Edge; verify `ABDownloadManagerNativeMessagingHost`.
- Context menu: "Download all links", "Download video on this page".
- Load the unpacked dev build in Chrome & Edge; document the steps.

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
