# Progress log

Newest entry at the bottom. Template:

```
## YYYY-MM-DD — Phase N: <name>
**Branch:** ...
**Done:** ...
**Pending:** ...
**Known bugs / issues:** ...
**Next session should start with:** ...
```

## 2026-12-01 — Phase 1: Setup & docs
**Branch:** `setup/project-docs` → merged into `master`.

**Done:**
- Explored AB end to end: Gradle modules, download engine (`HttpDownloadJob`, parts, dynamic splitting,
  destinations, JSON file DB, queues/scheduler, speed limiter), HLS downloader, desktop app (DI, pages,
  completion actions, native messaging, CLI), Ktor integration server, browser extension (MV3 interceptor,
  media detection, HTTP/native-messaging transport). Written up in `docs/ARCHITECTURE.md`.
- Explored XDM's grabber (extension request watcher, page-world playlist hook, capture classification,
  HLS/DASH parsing, segment download, AES-128 key store, transmux/merge, link refresher). Ideas-only notes in
  `docs/XDM-GRABBER-NOTES.md`.
- Feature gap table (has/partial/missing) and adjusted 11-phase plan in `docs/ROADMAP.md`.
- Toolchain check: Oracle JDK 25.0.4.1, Git 2.54, Node 24.16 / npm 11.13 already installed. Nothing else needed.
- Build verified: `.\gradlew.bat :desktop:app:classes` → BUILD SUCCESSFUL. `.\gradlew.bat :desktop:app:run`
  → app started ("AB Download Manager-1.0.0-master-snapshot started"), integration server on 127.0.0.1:15151,
  `POST /ping` → `pong`, `GET /queues` → `[{"id":0,"name":"Main"}]`, data dir `%USERPROFILE%\.abdm` created.
- Extension build verified: `npm ci && npm run build:chrome` → `dist/chrome` produced.
- Created `CLAUDE.md` (goal, rules incl. XDM licence rule, build/run commands, session protocol),
  `docs/DECISIONS.md` (D-001…D-012).
- Local-only: added `bin/` to `.git/info/exclude` (VS Code Java extension output).

**Pending:**
- Not yet tested: loading the unpacked extension in Chrome/Edge against the dev app; a real download through the
  browser; the full `createReleaseFolderForCi` / NSIS installer build.
- Nothing pushed to GitHub — user pushes `master` themselves.

**Known bugs / issues:**
- AB has no automated tests in `downloader:core` (`desktopTest` task exists, no test sources).
- Dev runs share `.abdm` with an installed AB (none installed on this machine right now).
- Upstream DI has a known circular-dependency workaround in `DesktopOnDownloadCompletionActionProvider`
  (`by inject()` instead of constructor) — keep in mind when adding completion actions.
- Gradle prints deprecation warnings (Gradle 10 incompatibility) — upstream issue, harmless for now.

**Next session should start with:**
Phase 2 (engine hardening): create `phase-2/engine-hardening` from `master`, add a local test HTTP server + first
engine tests under `downloader/core/src/desktopTest` (range/no-range, ETag change, drop mid-transfer, 503 retry),
then the hard-kill resume test.

## 2026-12-01 — Phase 2: Download engine hardening
**Branch:** `phase-2/engine-hardening` → merged into `main`. (Before that: both forks switched to `main` + HTTPS
remotes, D-013; upstream #1575 merged via `sync/upstream-2026-12-01`.)

**Done:**
- Engine test harness in `downloader/core/src/desktopTest` (no new libraries, only `kotlin("test")`):
  `TestHttpServer` (range on/off, ETag, no length, throttle, injected statuses, cut connections, connection
  resets, offline/online on the same port), `EngineFixture` (real `DownloadManager` like `Di.kt`),
  `CrashWorker` + `CrashHarness` (engine in a child JVM, hard kill, restart, per-worker logs).
- 22 automated tests, all green: 15 engine scenarios, 1 hard-kill crash test (3 kills, saved progress always
  matches the bytes on disk), 6 retry-policy unit tests. Plus opt-in `RealDownloadKillTest` (env `ABDM_REAL_URL`).
- New `downloaditem/DownloadRetryPolicy.kt` used by HTTP and HLS jobs; `DownloadSettings.retryNetworkErrorsIndefinitely`
  (default true). Bugs fixed (each has a test):
  1. First attempt failing with a network error or 5xx paused at once (no retry) → now retried with backoff.
  2. Network outage longer than ~20 s put the download into Error → now waits indefinitely (backoff 2→15 s)
     and resumes by itself when the network returns.
  3. Real-world: TLS resets / "unexpected end of stream" (server or firewall dropping connections) only got
     3 retries → now treated as network errors. Found on a real proof.ovh.net download.
  Dead links (404/403/410 on the first attempt) still fail at once.
- Real downloads, each with 3 hard kills (25/50/75 %) + resume:
  - Debian 13.8 netinst ISO, 758 MB, 8 connections, via mirror redirect: **SHA-256 matches the official
    SHA256SUMS**, 278 s, avg 2.7 MB/s.
  - Hetzner `nbg1-speed.hetzner.com/1GB.bin`, 1 GB, 8 connections: size exact, 24 ranges (12 at part
    boundaries) byte-compared against the server, all equal. 751 s, avg 1.4 MB/s.
  - Full GUI app from source with the new engine: `POST /add` (silent) → Debian `mini.iso` 64 MB completed,
    SHA-256 matches official. `.abdm` restored from backup and the test file deleted afterwards.

**Pending (engine follow-ups, listed in ROADMAP "Engine follow-ups"):**
- Settings UI switch for `retryNetworkErrorsIndefinitely` (only the default is on; no UI yet).
- UA fallback for servers that drop "Chrome UA + Java TLS" requests (Hetzner: OkHttp/Java with the default
  Chrome UA gets "unexpected end of stream"; `curl`/neutral UA works). The real test used `ABDM_TEST_USER_AGENT`.
- Adaptive / per-host connection limits: proof.ovh.net blocks the IP for many minutes after ~110 MB with 8
  connections (the engine now waits it out instead of failing, but it can't finish while blocked).
- Tail slowdown: on Hetzner the last ~20 MB came at ~100 KB/s (few connections left at the end) — investigate
  more aggressive splitting near the end.
- Disk-full / antivirus-locked file behaviour on Windows not tested.

**Known bugs / issues:**
- Upstream `ABDMFileHandle.flushOrThrowIfRuined` prints an `IllegalStateException: closed` stack trace when the
  auto-saver flushes a handle a finished part already closed. It is caught and ignored (download continues);
  only log noise. Possible upstream issue to report.
- Logs from `OkHttp`/engine print full stack traces for expected network errors in some paths (noise).
- A `:desktop:app:run` process can outlive its Gradle task when the task is stopped; check for a leftover
  `java.exe` with `compose.application.resources.dir` before starting the app again.

**Next session should start with:**
Phase 3 (browser integration): create `phase-3/browser-integration` from `main` in **both** repos; build a local
test page covering every download type (plain, redirect, Content-Disposition, `<a download>`, JS navigation,
POST form, blob/data URL, cookie-protected), load the unpacked `dist/chrome` extension in Chrome and Edge
against the dev app, and record what is caught vs missed before changing code. Optionally first a short "2b"
for the UA fallback + settings toggle if the user prefers.
