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
     3 retries → now treated as network errors. (Correction 2026-12-02: this is reproduced by a local test and was
     seen on Hetzner; the proof.ovh.net run it was first blamed on most likely died from the test worker's own
     10-minute timeout. Commit 4a73961e still has the wrong story.)
  Dead links (404/403/410 on the first attempt) still fail at once.
- (Correction 2026-12-02: in the real downloads the per-kill check only tested that saved ranges lie inside the
  pre-allocated file, which proves nothing. Bytes are compared after each kill only in the local `CrashResumeTest`;
  the real runs are backed by the final hash (Debian) or 24 sampled ranges (Hetzner).)
- Real downloads, each with 3 hard kills (25/50/75 %) + resume:
  - Debian 13.8 netinst ISO, 758 MB, 8 connections, via mirror redirect: **SHA-256 matches the official
    SHA256SUMS**, 278 s, avg 2.7 MB/s.
  - Hetzner `nbg1-speed.hetzner.com/1GB.bin`, 1 GB, 8 connections: size exact, 24 ranges (12 at part
    boundaries) byte-compared against the server, all equal. 751 s, avg 1.4 MB/s.
  - Full GUI app from source with the new engine: `POST /add` (silent) → Debian `mini.iso` 64 MB completed,
    SHA-256 matches official. `.abdm` restored from backup and the test file deleted afterwards.

**Pending (engine follow-ups, listed in ROADMAP "Engine follow-ups"):**
- Settings UI switch for `retryNetworkErrorsIndefinitely` (only the default is on; no UI yet).
- UA fallback for servers that drop requests with a Chrome User-Agent (Hetzner; `curl` with a Chrome UA is dropped
  too, so it is the UA and not the TLS fingerprint as first written; a neutral UA works). The real test used `ABDM_TEST_USER_AGENT`.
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

## 2026-12-01 — Phase 3: Browser integration
**Branch:** `phase-3/browser-integration` in both repos → merged into `main` in both.

**Done:**
- e2e kit in the extension repo (`e2e/`): local test page with 19 download cases, mock app on 15151, puppeteer
  runner for Chrome 159 + Edge 158 in throwaway profiles (`--app-mode accept|reject|down`, `--no-extension`),
  `nm-check.mjs`, `real-e2e.mjs`. Results in `docs/BROWSER-CAPTURE-RESULTS.md`.
- **Bug fixed (big):** with the app not running or refusing a download, Chrome/Edge lost the file completely
  (MV3 cancelled the browser download before the app answered; `allowPassDownloadIfAppNotRespond` did nothing).
  Now: pause → ask app → cancel if accepted, resume if not. Reject/down runs: 18 fallback OK + 1 opened in tab, 0 lost.
- New option "Capture All Browser Downloads" (default on): `.xyz` and no-name octet-stream downloads are now caught.
  App-accept runs: 15/16 capturable cases OK in Chrome and Edge, 3 POST/blob/data stay in the browser, no partial
  files. (Correction 2026-12-02: first reported as 16/16; the `.mp4` case was also opened in the tab. The runner's
  check for that was unreachable. The mock app also always answered instantly, so the 500 ms timeout was untested.)
- `onDeterminingFilename` evaluated and not needed (D-017).
- Native messaging: extension id pinned via manifest key (D-016), app allows it, Windows registers Chrome + Edge
  keys. Verified with the packaged app (`createDistributable`): ping OK from Chrome and Edge. (Edge also falls back
  to the Chrome key; we still write its own.)
- Context menu "Download all links on this page" (13 links of the test page sent, data:/buttons excluded).
- Real end-to-end: Chrome → Debian mini.iso 64 MB, 32 s; Edge → Debian 13.8 netinst 758 MB via 302 redirect,
  486 s; both SHA-256 match the official sums, browser copies cancelled.
- Cleanup: `.abdm` restored from backup, test files deleted, the 3 HKCU native messaging keys created by the
  test app removed again. (Only the Chrome and Edge keys were checked to be absent beforehand, not the Firefox one.)

**Pending:**
- POST-form downloads stay in the browser (app would need method + body support).
- Firefox build not tested.
- The real right-click menu was not clicked by automation (handler triggered via `onClicked.dispatch`); check by hand.
- No UI in the app for "the extension is ours" — if the user still has the store extension installed, both capture.
- Engine follow-ups from Phase 2 still open (UA fallback, retry toggle, per-host connections, tail slowdown).

**Known bugs / issues:**
- Extension `tsc --noEmit` reports 27 pre-existing type errors (node_modules typings, manifest types,
  `~/backend/NativeMessaging` import); the Vite build is fine. Not introduced by us.
- GitHub default branch of both forks is still `master` (user action in GitHub settings).

**Next session should start with:**
Phase 4 (video grabber, HLS/DASH): read `docs/XDM-GRABBER-NOTES.md`; extend `e2e/` with local HLS (master +
media, fMP4, AES-128) and DASH test streams first, then: extension detection by Content-Type and `.mpd`, app-side
master playlist + quality picker, fMP4/AES-128 in `HLSDownloadJob`, then DASH. Decide FFmpeg handling (D-006)
before merging tracks. Before that, the user should load the extension by hand (CLAUDE.md steps) and try it.

## 2026-12-02 — Phase 4a: Video grabber, HLS
**Branch:** `phase-4/hls-grabber` in both repos → merged into `main` in both.

**Corrections of earlier reports** (details in the Phase 2/3 entries above): OVH story of bug 3, per-kill check of the
real downloads, Hetzner User-Agent cause, 15/16 instead of 16/16 captured.

**Fixed from earlier phases:**
- Phase 2 regression: a bad/expired HLS playlist was retried forever (its exception was an `IOException`).
- Phase 3 bugs: with the app down, a download still in progress stayed paused (the handover waited for the alert);
  with a slow app the file was downloaded twice; a captured video also opened in the tab.
- Upstream race: two parts finishing together ran "download finished" twice and could end in Error.
- Upstream: failed HLS segments counted as cancelled (never retried); segments got no cookies/referer; changed HLS links
  kept the old segment links.

**Done:** see ROADMAP 4a. Tests: 40 engine tests pass, 1 opt-in skipped (18 new HLS tests; three runs in a row green; they
need FFmpeg on the PATH and compare decoded frames with the source). Chrome e2e: capture matrix (see
`BROWSER-CAPTURE-RESULTS.md`) and `e2e/media-e2e.mjs` (14 checks with the mock app).
Real app (packaged) + Chrome + extension, ffprobe + full decode:
- local: 240p, 120p (both with separate audio merged), AES-128 behind a login cookie
- Mux `x36xhzz` 184p: 20.0 MB, 634.6 s; Apple fMP4 example 270p + separate AAC: 40.0 MB, 600.0 s
Test files deleted, `.abdm` restored, the 3 HKCU native messaging values put back (all absent before).

**Pending:**
- Look at the quality/audio choice in the add dialog (only compiled; the silent path with a chosen variant is tested).
- Edge: automation can't start it (exits with code 0 while the user's Edge runs in the background). Firefox untested.
- `android:app` was not compiled.
- 4b list in ROADMAP; Phase 2 engine follow-ups (UA fallback, retry switch, per-host connections, tail slowdown).
- Planned for 4a but moved to 4b: one-time playlist links, `.mpd` detection.

**Known bugs / issues:**
- Without FFmpeg a `.ts` stream saved as `.mp4` is joined TS data (plays, wrong extension).
- A missing segment (404) takes about 50 s until the download shows an error.
- Extension type check: 27 old errors, unchanged.
- GitHub default branch of both forks is still `master` (user action).

**Next session should start with:**
Phase 4b: ask the user whether the quality picker looks right, then DASH. Extend `HLSTestStreams` with DASH output
(`ffmpeg -f dash`), write failing tests, build `DashDownloader` on the same parts/muxer, then `.mpd` detection in
the extension and the one-time playlist text. Close Edge fully (startup boost) before the Edge e2e runs.

## 2026-12-02 — Phase 4b: DASH and one-time playlists
**Branch:** `phase-4/dash` in both repos → merged into `main` in both.

**Bugs found and fixed:**
- Engine race (upstream, HTTP and HLS): a finished part still counted as active for a moment, or the "start the next part"
  request was dropped while the loop was running. With few connections a download could **hang forever**. Found because an
  HLS resume test hung now and then; `oneConnectionNeverStalls` fails before and passes after the fix. The HTTP job had the
  same code and got the same fix, but there is no HTTP test that fails without it. (It may also explain the Phase 2
  "tail slowdown"; not measured.)
- 4a: merging separate audio moved every track to 0, so an audio that starts later was out of sync (0.48 s in the test).
- 4a: the edit dialog forgot the chosen quality and could replace the parts of a paused download by the best quality; parts of
  two qualities with the same segment lengths could be mixed after a link change.

**Done:** see ROADMAP 4b. Engine tests: 74 pass, 1 opt-in skipped (18 DASH engine tests, downloads compared frame by frame, 15 manifest
tests, 1 stall test). `media-e2e.mjs` with the mock app: all checks of 5 cases (hls, dash, once, blob, referer); Chrome capture
matrix unchanged in all 4 modes (accept, slow, reject, down; the runner now waits long enough for the 10 s file). Packaged app + Chrome, ffprobe + full decode: the same 5 cases; public DASH:
- Akamai BBB 180p + audio (SegmentTemplate): 21.2 MB, 634.6 s; Shaka Angel One 144p + audio (SegmentBase): 1.8 MB, 60.0 s
- Axinom multi-DRM: not listed in the popup, refused by the app with the DRM message
Test files deleted, `.abdm` restored, the 3 HKCU native messaging keys written by the test app removed. (Before the run only
the Chrome one was seen to be absent this time; the check of the others was broken by quoting.)

**Pending:**
- **Not looked at in a window:** quality/audio choice, name of pasted links, "HLS / DASH" type (compiled only).
- Edge and Firefox not run (Firefox build compiles; no page hook there). `android:app` not compiled.
- WebM (VP9/Opus) tested only with local streams, not from a public one.
- ROADMAP 4c; Phase 2 engine follow-ups.

**Known bugs / issues:**
- A setting stored while the extension starts is missed until the next change (upstream `Config.boot`, only matters for tests).
- Live streams: HLS gets the segments listed at the start, DASH is refused.
- `.m3u8`/`.mpd` loaded inside a Web Worker or on Firefox are not captured (the app asks the link itself).
- Older known issues of 4a still hold.

**Next session should start with:**
Phase 5 (yt-dlp): new download type around an external `yt-dlp.exe`. First ask the user how the quality list looks in the add
dialog (Phase 4). Plan: find yt-dlp like FFmpeg (tools folder, PATH), `-J` for formats, reuse `HLSQualityConfigurables`,
progress template output, pause = kill + `--continue`.

## 2026-12-03 — Phase 5: yt-dlp
**Branch:** `phase-5/yt-dlp` in both repos → merged into `main` in both. Work of two sessions; the first one was stopped by the
user before its END steps.

**Done:** see ROADMAP Phase 5.

**Tested** (the user asked for fewer tests):
- First session: whole engine suite 106 pass, 3 opt-in skipped (**before** the last commit and the app-exit hook). Real kill tests (YouTube 240p
  and audio, archive.org, PeerTube): hash equal to a download without kills. A 480p run was only decoded, not hash checked.
- Second session: yt-dlp tests 33 pass (26 engine, 7 unit) incl. `closingTheAppEndsYtDlp`; its failure without the hook was not
  shown. `ytdlp-e2e.mjs` with the mock app: all checks. Packaged app + Chrome + real yt-dlp on a local page: 15.2 MB, 60 s,
  decodes without errors. Capture matrix only `down`: 19 fallback + 1 opened in tab, nothing lost.
- The first session had seen 16 LOST in `down`. Not seen again without the native messaging keys. Its guess, not proven: the
  registered native host woke the real app, which took the downloads. Run the matrix only without these keys.

**Pending:**
- **Nobody has looked at the dialogs** (quality lists of HLS/DASH and yt-dlp, audio only, edit dialog).
- The whole engine suite and the modes accept/slow/reject were not run again after the last change. Edge, Firefox, Android: not run.
- No internet video was downloaded in the second session.

**Known bugs / issues:**
- A silent add whose file name is already in the list opens the add dialog (by design); it looked like a lost download in a
  test because of an entry left from an earlier run. Clean `.abdm` before e2e runs.
- yt-dlp without login: private/age-restricted videos fail. Playlist pages are refused.
- The first session used about 450 MB for videos and 260 MB for repeated yt-dlp downloads (estimated; 300 MB were agreed).
- Test runs of the packaged app registered its build folder for autostart (HKCU Run, "AB Download Manager"); asked the user.

**Next session should start with:**
Phase 6 (queue, scheduler, categories, auto-shutdown): ask the user which of these they miss while using the app, and whether
the quality lists look right. Run the whole engine suite once first.

## 2026-12-04 — Phase 6: Queue, scheduler, power actions
**Branch:** `phase-6/queue-scheduler` → merged into `main` (app repo only; the extension was not changed).

**Before the phase (same session):** whole engine suite on `main` 107 pass, 3 opt-in skipped. Autostart entry (HKCU Run) removed
and "Start On Boot" saved as off in `.abdm/config/appSettings.json` (user asked); checked after a restart: the entry stays away,
the native messaging keys come back (they had been missing since 03:19, cause unknown).

**Done:** see ROADMAP Phase 6, D-029, D-030.

**Tested** (short, as the user wants):
- New tests first failed on the old code (4 of 5 queue tests), now pass: `DownloadQueueTest` (9), `QueueScheduleTest` (6),
  `UrlPatternTest` (2). Whole engine suite: 124 pass, 0 fail, 3 opt-in skipped.
- Packaged app, real downloads (Debian `mini.iso`, 64 MB each, SHA-256 equal to Debian's SHA256SUMS), Main queue with
  "When Done: Exit the app" and the global schedule:
  1. Window already open when the app starts: the queue started at once, finished, the app exited after the 30 s alert.
  2. Start time 2 min ahead: the item stayed "Added" until then, started 2.5 s after the start time, finished, app exited.
- Chrome capture matrix (mock app, native messaging keys removed for the run and back afterwards): accept 17 OK, slow 17 OK
  (15 browser copies removed), reject 19 fallback + 1 opened in tab. Nothing lost; the same as before.

**Pending:**
- **Not looked at in a window:** Settings "Scheduler For All Queues", "When Done" lists, "Later" button, notification, and still the
  Phase 4/5 quality dialogs. Computer use can't reach the app (the build folder exe is not in the Start menu).
- Sleep and hibernate were never run (they would stop the session); this PC has Modern Standby (S0), where Windows decides
  what `SetSuspendState(sleep)` does. Shutdown was not run either (only the code path of the alert, with "Exit the app").
- Notification text and sound not seen. Edge, Firefox, Android not run; `android:app` not compiled (`QueueEvent` changed, the
  Android code does not construct it).
- Upstream has one new commit (`update dependencies`), not merged.

**Known bugs / issues:**
- A power action stops downloads of other queues too (upstream behaviour).
- The scheduler of a queue looks at the clock at most every 20 s while it waits, so a start can be up to 20 s late after a
  clock change (on time otherwise, test: 2.5 s).
- Strings of Phase 6 are only in English.

**Next session should start with:**
Ask the user to look at the new settings/dialogs (and the old quality dialogs) and to try sleep once by hand. Then Phase 7
(link refresh, mirrors, checksum verify). Run the whole engine suite once first.

## 2026-12-04 — Phase 7: Link refresh, mirrors, checksum verify
**Branch:** `phase-7/links-mirrors-checksum` → merged into `main` (app repo only; the extension was not changed).

**Before the phase:** the whole engine suite was not run again at the start (user's choice: it ran at the end of Phase 6 and
only docs changed since).

**Done:** see ROADMAP Phase 7, D-031, D-032, D-033.

**Tested** (short, as the user wants):
- Engine suite after the engine change: 133 pass, 0 fail, 3 opt-in skipped (HLS/DASH tests ran). New `MirrorDownloadTest` (6):
  parts on both servers, main server goes offline in the middle, main link 503 at start, mirror with another size not used,
  cookies stay on their host, a resting link is skipped. Not shown that they fail on the old code (the feature did not exist).
- Real internet, opt-in `RealMirrorTest`, Debian `mini.iso` (64 MB), SHA-256 equal to Debian's SHA256SUMS:
  4 links (deb.debian.org + 3 mirrors) 20 s; first link dead (404) + 2 mirrors 29 s. Bytes per mirror were not measured there.
- Packaged app, user clicked in the window (computer use can't reach the app: it is not in the Start menu):
  1. Add dialog with checksum + Mirrors field → completed in 17 s, Checksum column "OK (SHA-256)" (user confirmed with a screenshot).
  2. Second copy without mirrors, paused at ~25%, "Refresh Link" → "Waiting for a new link" (user confirmed). The browser part was
     sent by curl to `/add` (same `addDownloadByGui` as the extension's HTTP and native messaging paths): first a file of another
     size (not taken), then `mini.iso` from mirrors.kernel.org with a Referer → the item took the new link and header, resumed,
     completed, checksum OK (SHA-256). User confirmed: "Waiting" and "Link refreshed" notifications came; the wrong file opened the
     normal add dialog and did not touch the item, but "Not the same file" was not seen. Cause: all refresh notifications used one
     tag, so "Link refreshed" 6 s later replaced it. Fixed after the test (own tag for that warning); compiled, **not run again**.
- `.abdm` backed up to `%USERPROFILE%\.abdm-backup-phase7-20261204-1125` before the app run; the test downloads are still in the list
  (two `mini.iso` in `Downloads\ABDM\Compressed`).

**Pending:**
- A real click in Chrome on a page for "Refresh Link" (and the download page opening) was not done; extension unchanged.
- The "Verify Checksum" menu action, a mismatch result and the edit dialog's Mirrors field were not tried in the window.
- Still not looked at: Phase 4/5/6 dialogs listed in earlier entries (quality lists, When Done, Later, scheduler settings).
- Android code compiles? Not checked (`HttpDownloadItem` got a new field with a default; Android does not construct it by name).

**Known bugs / issues:**
- Right after the first download the "All" list looked empty in the user's screenshot (the item was saved as Completed); after an
  app restart it is shown in "All" too (user confirmed). Cause unknown, not reproduced; maybe upstream.
- The new Checksum column is hidden for users with a saved table layout; turn it on by right-clicking the header.
- Refresh Link matches by name or "the only waiting item"; with two waiting items and other names the next download is not taken.
- Mirrors are probed at every start/retry (a few small requests); a slow mirror is not measured, only failures move parts away.
- Strings of Phase 7 are only in English.

**Next session should start with:**
Phase 8 (torrent + magnet): decide the engine first in DECISIONS (libtorrent binding vs external aria2c; licence check). Ask the
user whether "All" shows the downloads now, and to try Refresh Link once from a real page in Chrome.

## 2026-12-09 — Phase 8: Torrent + magnet
**Branch:** `phase-8/torrent` → merged into `main` (app repo only; the extension was not changed).

**Before the phase:** user confirmed that "All" now shows the downloads (the Phase 7 issue). Refresh Link from a real Chrome page:
user said "later". User had emptied `%TEMP%`, so test tools were downloaded again. Engine suite at the start: all green except
`DownloadQueueTest.globalScheduleStartsAndStops` in one slow run under load (6m27s); it passed 3 of 3 times alone → flaky timing.

**Done:** see ROADMAP Phase 8 and D-034. Commits: engine (`9afc741a`), UI/settings/handler (`29c7b073`), extra trackers (`3fef610e`).

**Tested** (short, as the user wants):
- `TorrentEngineTest` (local tracker + aria2c seeder; skipped without aria2c, set `ABDM_ARIA2C` or have it on the PATH): 5/5 pass,
  also after the last engine change — selected files under another name and remove keeps other files, pause/resume in the
  middle, magnet gets its files from peers, aria2 killed in the middle is started again, a seeding torrent deleted with its files.
  The whole engine suite was **not** run again after the torrent work (only new files + `EngineFixture` changed).
- Packaged app (`createDistributable`), `.abdm` backed up to `%USERPROFILE%\.abdm-backup-phase8-20261209`:
  1. The app installed aria2c itself (pinned zip, hash checked) on the first torrent.
  2. Debian `debian-13.8.0-amd64-netinst.iso.torrent` added silently through `/add` (type `torrent`): completed in 653 s,
     SHA-256 `3770c7a5…931e` = Debian's SHA256SUMS. Debian's tracker was unreachable from this PC, peers came only from DHT
     after ~6 min → added extra public trackers (D-034).
  3. Exe started with a local multi-file `.torrent` path (what Windows does on double-click) → the running app opened the add
     dialog; Download was clicked there; 5 files in a folder, all equal to the seed (SHA-256), 32 s.
  4. Exe started with a Debian magnet link without trackers (new build with extra trackers) → add dialog, metadata in ~10 s.
     Not downloaded again; the dialog was left open.
- Probe outside the app: Debian torrent with aria2 DHT only (entry point set): 0 peers in 4 min; with 2 public UDP trackers:
  44 peers, 187 MB in 4 min.

**Pending / not tested:**
- Choosing only some files in the add dialog (engine test only), the edit dialog, the settings group and the files list were not
  looked at in the window; seeding limits not watched in the app (engine tests only).
- The Windows handler switch was **not** turned on (changes the user's registry; ask first). The exe-argument path it uses was tested.
- Phase 7 fix "Not the same file" notification (own tag) still not seen in a run.
- Refresh Link from a real Chrome page (user: later). Android build not checked (new `shared` files are common code).
- Test items in the list: Debian netinst (id 2) in `Downloads\ABDM\Compressed`, "Holiday Photos" (id 3) in `Downloads\ABDM`.

**Known bugs / issues:**
- aria2's peer/tracker traffic does not use the app's proxy; no uTP, no BitTorrent v2; seeding stops when the app exits.
- aria2's DHT finds few peers here; without the extra trackers a torrent whose tracker is blocked can wait minutes.
- The torrent dialogs have no checksum field (a single checksum does not fit multi-file torrents; pieces are checked by aria2).
- A "Default apps" choice for magnet in Windows wins over our HKCU keys. New strings are English only.
- `DownloadQueueTest.globalScheduleStartsAndStops` is flaky under heavy load.

**Next session should start with:**
Phase 9 (post-download actions: extract, FFmpeg convert, run command). Before that, ask the user to look at the torrent add dialog
with a multi-file torrent (choose some files) and the Settings > Download Engine > Torrent group, and whether to turn on the
magnet/.torrent handler.

## 2026-12-09 — Phase 9: Post-download actions
**Branch:** `phase-9/post-download-actions` → merged into `main` (app repo only; the extension was not changed).

**Before the phase:** the whole engine suite (left out at the end of Phase 8) was run: 139 pass, 0 fail, 3 opt-in skipped
(torrent tests ran, aria2c from `.abdm\system\tools`).

**Done:** see ROADMAP Phase 9 and D-035. Commits `a7dbf677` (actions, settings, runner), `f3620d39` (no-audio message).

**Tested** (short, as the user wants):
- New `PostActionToolsTest` 9/9 (no skips: Windows tar and FFmpeg present): file name stays one argument, unusable commands and a
  `.bat` with `&` in the name refused, archive/volume names, zip extracted + archive deleted + second copy gets "(2)", single top
  folder moved up, a zip with `../` refused and nothing written outside, tar.gz with Windows tar, FFmpeg MP3/MP4 + a silent video
  gives "the file has no audio track", certutil command gets the file with spaces and `&` as one argument.
- Packaged app, real downloads added silently through `/add`, actions set in `postDownloadActions.json` (default: extract,
  MP3, certutil hash command; Compressed: extract + delete archive), `.abdm` backed up to
  `%USERPROFILE%\.abdm-backup-phase9-20261209`:
  aria2 zip (GitHub) → 8 files, single top folder kept, zip deleted; 7-Zip `7z2301-extra.7z` → 18 files; WinRAR theme `.rar` →
  36 files (all three with Windows tar, archives deleted); `Example.ogg` (Wikimedia) → `Example.mp3` 192 kbit/s; a 10 MB mp4
  with sound → mp3 of the same length (125.95 s); certutil hashes in the log equal the files' SHA-256; no temp files left.
  A Big Buck Bunny clip without sound showed FFmpeg's unclear error → fixed (clear message) and tested again.
- After the test the test config was **deleted** (all actions off again, as default). The test downloads are still in the list
  (ids 4–9) and their results in `Downloads\ABDM\Compressed`, `Videos`, `Music`.

**Not tested / pending:**
- **User could not look at the window (no PC); the user asked to be reminded.** Settings > After Download (default set, category
  selector, "Own actions"), the notifications ("Done after download", the red one) and "Open the folder" were not seen. The user
  said to go on as if these pass.
- Stopping the actions on a checksum mismatch (in code; `/add` can't give a checksum), the 7-Zip path (not installed here),
  real archives with a password or in several parts.
- Still from Phase 8: torrent dialogs/settings in the window, the magnet/.torrent handler (not turned on), Phase 7 "Not the same
  file" notification, Refresh Link from a real Chrome page.

**Known bugs / issues:**
- Archive passwords are not supported (reported as such). Archives in several parts need 7-Zip.
- A category's own set replaces the default set as a whole. The command gets the downloaded file, not the extracted folder.
- A multi-file torrent (a folder) gets no extract/convert, only command and open folder.
- New strings are English only. `DownloadQueueTest.globalScheduleStartsAndStops` stays flaky under heavy load.

**Next session should start with:**
Remind the user (asked for it) to check in the window: Settings > After Download (set an action, pick a category, "Own actions"),
that a download shows the "Done after download" notification, and "Open the folder"; also the Phase 8 torrent dialog/settings and
whether to turn on the magnet handler. Then Phase 10 (LAN web UI for phone).

## 2026-12-09 — Phase 10: LAN web UI for phone
**Branch:** `phase-10/lan-web-ui` → merged into `main` (app repo only; the extension was not changed).

**Before the phase:** the Phase 9 window checks (Settings > After Download, notifications, "Open the folder") and the Phase 8 torrent
dialog/settings were reminded at the start; the user went on with Phase 10 (not looked at yet).

**Done:** see ROADMAP Phase 10 and D-036. Commits `8634f329` (server, page, settings, tests), `80e79e75` (add result for links that
need the PC, rows kept between polls, page demo).

**Tested** (short, as the user wants):
- `integration:remote` tests 9/9: LAN-only addresses (private, link-local, ULA, 100.64/10 yes; public, names no), token compare and
  format, wrong-token window; server: page + security headers, every API route 401 without/with a wrong token and the handler not
  called, actions, 400/413 bodies, 10 wrong tokens → 429, new token works without restart, busy port reported, stop.
  Found and fixed while testing: `embeddedServer` inside `withContext` became Ktor's `CoroutineScope.embeddedServer`, so starting
  never returned.
- Packaged app (`createDistributable`), `.abdm` backed up to `%USERPROFILE%\.abdm-backup-phase10-20261209`, Phone Access turned on in
  `remoteAccess.json` (token made by the app). Over the Wi-Fi address 10.227.72.96 with curl: listens on 0.0.0.0:15152 while 15151
  stays on 127.0.0.1 (not reachable on the LAN IP); page 200; no/wrong token 401; `/ping` and `/queues` 404 on the LAN port.
  Real downloads added through `/api/add`: Debian `netboot/gtk/netboot.tar.gz` (93 MB, 6 MB/s) and `hd-media/boot.img.gz` (103 MB)
  with a 1 MB/s limit set through the API (saved in `appSettings.json`, speed ~1 MB/s), pause → paused, resume, stop all → paused,
  Main queue start → running / stop → paused, limit off, completed; SHA-256 of both = Debian's SHA256SUMS.
  A link whose file is already in the list (`mini.iso`, `netboot.tar.gz`) opens the add window on the PC instead → the API now
  reports it (`waitingOnPc:1`, after ~13 s); a new link reports `added:1` in ~2 s.
- Page in the built-in browser at 375×812 with the demo server (fake data): list, progress, Pause click, add 2 links (toast), Queues
  Start, speed-limit dialog (On, 2 MB/s), wrong token → pairing screen, pasting the whole link pairs. Found: the list was rebuilt
  every poll, so a tap could hit a removed button → rows are now updated in place (checked: same row nodes after 2 polls).
  The real app's page was not opened in a browser with the real token (printing the token was refused by the permission system).

**Not tested / pending:**
- **Real phone: user tested after the session, "everything works"** (QR from Settings > Phone Access scanned, the page used over
  Wi-Fi). Not reported in detail: the firewall prompt, "New token", the address chips.
- The duplicate test left one add window open on the PC (`netboot.tar.gz`; the `mini.iso` one closed with the first app run): Cancel it.
- Phone Access is still **on** in the test `.abdm` (`remoteAccess.json` holds the token); turn it off if not wanted.
- Still from Phase 8/9: After Download settings, torrent dialog/settings, magnet handler, "Not the same file", Refresh Link from Chrome.

**Known bugs / issues:**
- Plain HTTP: on a shared Wi-Fi the token can be read; "New token" is the only way to unpair one phone (no device list).
- A silent add that needs the user opens a window on the PC; the phone only learns that after ~13 s.
- The completed list shows the last 100 items. Page strings are English only. `DownloadQueueTest.globalScheduleStartsAndStops` stays
  flaky under heavy load.

**Next session should start with:**
The window checks still open from Phase 8/9 (After Download settings, torrent dialog/settings, magnet handler). Then Phase 11
(polish, installer, release build).

## 2026-12-09 — Phase 11: Polish, installer, release build
**Branch:** `phase-11/release` → merged into `main`, in both repos (app + extension).

**Before the phase:** nothing broken from Phase 10. The Phase 10 test app was still running with an add window open; it was ended
(user said to kill it). The Phase 8/9 window checks (After Download settings, torrent dialog/settings, magnet handler) are still not
done by the user. User decisions: name **MyIDM**, new data folder with a copy of `.abdm`, updater **off**.

**Done:** see ROADMAP Phase 11 and D-037. App commits `1e360e0e` (branding, `.myidm` + one-time copy, updater off), `4eb4ba8e`
(extension in release builds, NSIS changes), docs. Extension commits `9d4a416` (renamed "MyIDM Browser Integration", links),
`c9396d3` + follow-up (e2e `--extension`, `.myidm`). New: `docs/RELEASE.md`. NSIS 3.13 installed with winget (user OK).

**Tested** (short, as the user wants):
- `createReleaseFolderForCi` → `build\ci-release\binaries\MyIDM_1.0.0-phase-11-release-snapshot_windows_x64.exe` (77 MB) + `.zip`
  (90 MB); app folder has `MyIDM.exe`, `MyIDMCli.exe`, `MyIDMNativeMessagingHost.exe`, `extension\chrome` + README.
- Installer through Explorer (Next / I Agree / Install / Finish, user OK): `%LOCALAPPDATA%\MyIDM`, Start menu (MyIDM + Browser
  Extension Folder), desktop shortcut, uninstall entry "MyIDM" (publisher MyIDM). `.abdm` copied to `.myidm` on the first start
  (15/15 list files, `system\migrated-from-abdm.txt`); `.abdm` untouched (backup `%USERPROFILE%\.abdm-backup-phase11-20261209`).
- Window: title "MyIDM", old downloads list shown, Help > Check for Update greyed out, About shows MyIDM, version, "Based on AB
  Download Manager", github.com link.
- Chrome + Edge native messaging keys point to `.myidm\config\native_messaging\...`, path = installed `MyIDMNativeMessagingHost.exe`.
  `nm-check.mjs --extension <installed copy>`: Chrome ping OK. An `add` sent straight to the native host reached the app.
- Real downloads: Debian `cdrom/gtk/initrd.gz` (67 MB) through `/add`; `hd-media/gtk/depthcharge/amd64-generic.disk.img.gz`
  (70 MB) clicked in a throwaway Chrome with the **installed** extension → MyIDM, 16 s, browser copy canceled. Both SHA-256 =
  Debian's SHA256SUMS.
- Installer run again over the running app: app closed, files replaced, restarted, list and settings kept.
- Uninstall (silent, of the redirected copy, see below): files, uninstall entry, Start menu, desktop shortcut gone, `.myidm` kept.

**Found while testing:**
- An installer started from this shell runs inside the Claude app's MSIX package and lands in
  `%LOCALAPPDATA%\Packages\Claude_*\LocalCache\Local\MyIDM` (invisible to Chrome/the user). Start installers and the app with
  `explorer.exe "<path>"` (now in CLAUDE.md and RELEASE.md).
- User's Chrome check with `cdrom/gtk/vmlinuz` "not caught": that link is no download (no Content-Type, no extension; Chrome opens it
  as a page). A test link must be a real file type. Two earlier e2e runs used `initrd.gz`, whose name was already in the list → the app
  opened its "Download already exists" window (as designed); those windows were cancelled.
- `nm-check.mjs --browser edge` fails to start headless Edge 158 (`Target closed`), also with the old extension: environment, not
  this phase. Edge's registry key is right; Edge not tested otherwise.

**Pending / not tested:**
- **User: load the extension once in your own Chrome/Edge** from Start menu > MyIDM > Browser Extension Folder (`chrome`), remove the
  old unpacked "AB Download Manager Browser Integration" card, then download a real file (e.g. a `.zip`/`.iso`).
- No tagged release yet: version is `1.0.0-phase-11-release-snapshot`; a tag `v1.11.3-myidm.1`, pushing it and a GitHub release need
  the user's OK (`docs/RELEASE.md` §2, §5). Upgrade between two different versions not tested (same version reinstalled).
- Not tested: the portable zip on its own, first install on a PC without `.abdm`, uninstall of the real install with "Remove User Data".
- Still from Phase 8/9: After Download settings, torrent dialog/settings, magnet handler, "Not the same file", Refresh Link from Chrome.
- Test items 14–16 in the list (initrd.gz, vmlinuz, amd64-generic.disk.img.gz) in `Downloads\ABDM\Compressed` (the last file was deleted
  by the e2e).

**Known bugs / issues:**
- Installer not signed (SmartScreen warns). Same app icon as upstream AB.
- MyIDM and an official AB can't run at the same time (port 15151, same native messaging host name `com.abdownloadmanager`).
- Uninstall leaves the native messaging and magnet/.torrent registry keys (written by the app, not the installer).
- `DownloadQueueTest.globalScheduleStartsAndStops` stays flaky under heavy load (engine suite not re-run: only a test-path line changed
  in the engine module).

**Next session should start with:**
Ask the user whether the extension loaded from the install folder catches a real browser download in their Chrome/Edge, and whether to
tag and publish `v1.11.3-myidm.1` (RELEASE.md). Then the Phase 8/9 window checks. All roadmap phases are done; next work: pick from the
"Later" lists (own icon, archive passwords, HTTPS for the phone page, UA fallback…) or an upstream sync.

## 2026-12-09 — Phase 11b: logo, first release, website
**Branches:** `phase-11b/logo` (app + extension) → `main`, pushed. New repo `kanharaghuwanshi/myidm` (public).

**Done** (user asked for it: tag + GitHub release in a separate `myidm` repo, an install website on Vercel, a new logo):
- Logo (D-038): `assets/myidm` SVGs + PNGs; `icon.ico/png/icns`, NSIS sidebar/header, phone page icon, extension icons + popup/options
  logo, in-app Compose vector (`MyIdmAppIcon.kt`). App commit `df2325c0`, extension `f65bec5`.
- Tag `v1.11.3-myidm.1` on `df2325c0` (pushed). Release build from the tag: version `1.11.3-myidm.1`, installer 77,229,922 bytes
  (SHA-256 `a5c2ec13…1a27`), zip 89,611,700 bytes (`afc7f5ca…1da8`).
- GitHub release https://github.com/kanharaghuwanshi/myidm/releases/tag/v1.11.3-myidm.1 with exe, zip and `SHA256SUMS.txt`
  (all three download publicly, sizes checked).
- Website `myidm/website` (static HTML/CSS: hero + download, features, install, extension steps, downloads with SHA-256, FAQ,
  credits); Vercel project `myidm` (team `kanha-030c`, Git-connected to `myidm`, root `website`, Vercel Authentication turned off
  with the user's OK) → https://myidm.vercel.app (200, our page).
- Installed: GitHub CLI 2.106.1 (winget, user OK), logged in by the user through the browser device code.

**Tested:**
- Tagged installer over the installed snapshot through Explorer: real version upgrade, `system\.version` = `1.11.3-myidm.1`, list kept
  (18 files), new logo in the installer sidebar and the window title bar. `:desktop:app:classes` green after the icon change.
- Website looked at locally (desktop width, all sections) and live (served by Vercel, assets 200).

**Not tested / pending:**
- The user's own Chrome/Edge with the extension from the install folder (still asked for).
- Website on a real phone (has a responsive layout, not looked at at phone width); the OG preview image in a social app.
- The app's About page with the new logo (title bar checked only); the tray icon.

**Next session should start with:**
Ask whether the extension from the install folder catches downloads in the user's Chrome/Edge. For the next release follow RELEASE.md §5
(tag here, release + website in `myidm`). Then the Phase 8/9 window checks or items from the "Later" lists.

**Website redesign (same day, user: "looks AI-made, make it real and professional, both themes"):** removed the mock window,
gradient text, glows and stat strip; neutral GitHub-like palette, light and dark themes (system default + toggle saved in
`localStorage`), real screenshots that switch with the theme (main window, 8-part progress window, Settings > After Download),
plain factual copy, download table + checksums, release notes, FAQ, footer columns. Screenshots come from a portable copy in
`%USERPROFILE%\myidm-demo` (own `.myidm` data folder next to the exe, API port 15161, public demo downloads only), so no personal
data is shown. Checked at 1280 px (light + dark) and 375 px (light); live at https://myidm.vercel.app (`myidm` commit `ad4c456`).
The demo app registered its own native-messaging path while it ran; the installed MyIDM was restarted afterwards and the
Chrome key points to the installed host again.

## 2026-12-09 — Phase 12: Android APK, multipage website, extension zips
**Branches:** app `phase-12/android` → `main`, tag `v1.11.3-myidm.2`; extension `phase-12/store` → `main`; `myidm` `main`.

**Asked by the user:** multipage website; an Android APK with the features that can work on a phone, on the website; a direct way to
get the extension. User OK'd: Android SDK install + licence, keystore in `%USERPROFILE%\.myidm-signing`, extension as zip download +
store-publishing preparation (no store links to upstream's extension).

**Done:**
- Android SDK (cmdline-tools 17093898, SHA-1 checked; platform-tools, platforms;android-37.0, build-tools;36.1.0) in
  `C:\Users\Admin\Android\Sdk` (sdkmanager now forwards to the new "android" CLI; used `android --no-metrics sdk install`).
- Android branding (D-039) commit `c1cff7c6`; keystore (RSA 4096, PKCS12, alias `myidm`), password only in `signing.properties`.
- Release v1.11.3-myidm.2 (Windows exe/zip, `MyIDM_1.11.3-myidm.2_android_universal.apk` 13.4 MB, extension zip, SHA256SUMS) on
  https://github.com/kanharaghuwanshi/myidm/releases/tag/v1.11.3-myidm.2.
- Extension: author field names MyIDM; `npm run package:zips`; `store/` with listing, permission reasons, 3 screenshots, promo tile.
- Website: 8 pages generated by `myidm/site/build.py` (Home, Features + Windows/Android comparison, Download with all files and
  SHA-256, Android with install steps and the certificate fingerprint, Browser extension, Release notes, FAQ, Privacy); mobile menu.

**Tested:**
- APK: `apksigner verify` v2+v3 OK, signer `CN=MyIDM, O=MyIDM`, SHA-256 `4b7f5a78…99a4`; `aapt2 dump badging`: `com.myidm.android`,
  label MyIDM, target/compile SDK 37, ABIs arm64/armv7/x86/x86_64; manifest has the SEND (share) and VIEW intent filters.
- Website at 1280 px (light, dark) and the narrow pane (menu open), all pages; download links match the release asset names.

**Not tested / pending:**
- **The APK was not run on any phone or emulator** (none here). User: install it on a phone (Android 8+) and try a download, the
  built-in browser and "Share → MyIDM".
- Store submissions (Edge Add-ons free account / Chrome Web Store USD 5) are for the user; after the store assigns an id, add it to
  `NativeMessaging.kt` allowed origins.
- Windows build of .2 not installed again (same code as .1 apart from the version).

**Next session should start with:**
Ask how the APK behaved on the user's phone and fix what breaks. Then (if wanted) the store submissions, using
`ab-download-manager-browser-integration/store/STORE-LISTING.md`.

## 2026-12-10 — Phase 13: download buttons on page items
**Branches:** app `phase-13/page-buttons`, extension `phase-13/page-buttons` (not merged yet).

**Asked by the user:** an extension setting that, when on, puts a download button on every item of a page (e.g. every YouTube
video); clicking it opens the download window, and that window has a checkbox for whether page-button downloads open it at all.

**Done:**
- Extension: option "Download Buttons on Pages" in the options page and the popup (off by default); `PageButtons.ts` (content
  script) and `PageButtonDownload.ts` (background, new command `page_button_download`, `options.fromPageButton`). D-040.
- App: `AddDownloadOptionsFromIntegration.fromPageButton`, `ImportOptions.fromPageButton`, `PageButtonOptionsStorage`
  (`pageButtonOptions.json`), silent import when the window is turned off, checkbox in the single Add Download window, switch in
  Settings > Browser Integration.
- `e2e/pagebuttons-e2e.mjs` (mock app).

**Tested:**
- `:desktop:app:classes` green; extension `build:chrome` (no new tsc errors; the old ones in manifest/webext-bridge types remain).
- `pagebuttons-e2e.mjs`: Chrome twice and Edge once, 11/11 (no buttons while off, buttons on thumbnail/file/video only, title
  link skipped, late thumbnail, a click sends one request with the right type/link and `fromPageButton`, the link is not opened,
  buttons removed when off). The first Chrome run failed because a fixed 1.5 s wait was too short; the test now waits up to 8 s.
- Real youtube.com in headless Chrome: search page 42/42 thumbnails with a button, watch page player + 25 sidebar thumbnails.

- App (`:desktop:app:run`, a `POST /add` with `fromPageButton`): the Add Download window opens with the checkbox; ticking it
  writes `{"showAddDialog":false}` to `pageButtonOptions.json`, unticking turns it back; Settings > Browser Integration shows the
  switch. Found and fixed: the extra row cut off the window's buttons, so the window is 32 dp taller when opened from a page
  button. Closed with Cancel, nothing added.

**Not tested / pending:**
- The silent path (window turned off -> added and started at once) was not run, to keep the user's download list untouched.
- The user's own Chrome with the rebuilt extension + app together; a real yt-dlp download from a YouTube button; Firefox.
- Seen during the check: the Add Download window of the dev run sometimes opened minimized / minimized itself when another
  window took focus (not looked into; may be how it behaves when the app starts in the background).

**Next session should start with:**
Ask the user to try the buttons in their Chrome with the app (rebuild/reinstall both) and the window's checkbox; fix what breaks,
then merge both `phase-13/page-buttons` branches to `main`.

## 2026-12-11 — Release v1.11.3-myidm.3 (Phase 13 page buttons)
**Asked by the user:** merge Phase 13 and publish a new release.

**Done:**
- Both `phase-13/page-buttons` branches merged to `main` and pushed (app `d1d3805e`, extension `322390c`); extension version 1.5.3
  (`f127dc2`).
- Tag `v1.11.3-myidm.3` (pushed). Release build: installer 77,254,549 bytes (SHA-256 `fad6dbbc…3065`), zip 89,633,461 bytes
  (`418af189…9f15`), APK 13,431,846 bytes (`66463d86…3aad`), extension zip 208,522 bytes (`eb403568…517e`).
- GitHub release https://github.com/kanharaghuwanshi/myidm/releases/tag/v1.11.3-myidm.3 (all 5 assets download publicly, sizes
  checked); website `release.json`, release notes and extension page updated (`myidm` `47f7f19`), live on https://myidm.vercel.app.
- RELEASE.md: the APK signing task needs `ANDROID_HOME` in the environment (the first build failed without it).

**Tested:**
- Zip has `MyIDM.exe`, `MyIDMCli.exe`, `MyIDMNativeMessagingHost.exe`, the extension (manifest 1.5.3, content script with the page
  buttons) and `extension\README.txt`. APK: `apksigner` signer `CN=MyIDM, O=MyIDM`, SHA-256 `4b7f5a78…99a4`; `aapt2`:
  `com.myidm.android`, version 1.11.3-myidm.3.
- Engine and phone-page test suites not re-run (no engine or phone-page change since `.2`).

**Not tested:**
- The installer was not run (not installed over the current version); the user's own Chrome with extension 1.5.3.

**Next session should start with:**
Ask the user to install `.3` (from Explorer) and reload the extension, then try the page buttons on YouTube and the window's checkbox.

## 2026-12-12 — UI polish: window opening, port in use, compact settings
**Branch:** `phase-14/ui-polish` (not merged, not released).

**Asked by the user:** no flicker when Settings (and other windows) open, a friendly message instead of the error when the phone
access address/port is already taken, whether the app runs in development mode, less vertical space between settings.

**Done:**
- All `CustomWindow`s fade in (D-041); Settings pages change with a short cross-fade.
- `RemoteServerStatus.PortInUse` with a nearby free port; Phone Access shows a message and "Use port N" in place of the QR code; the
  port is applied 500 ms after the last change. Browser integration's dialog explains a taken port in plain words.
- Settings redesigned flat like the Claude app, with shadcn/ui's design rules, and a search over all pages; the queue config page
  has the same look (D-042; Android unchanged).
- Development mode: the installed app was already in production mode (`app.debug=false`, packaged exe); nothing to change.

- Floating progress widget with five templates, pause/resume and a list with details per file (D-043), Settings > Appearance and the widget's right-click menu.
- "Download First" and the priority list (D-044): context menu, Tools > Priority List (drag to reorder), badge in the table, bolt in the
  widget's list.

**Tested:** `DownloadPriorityTest` (real downloads from the local server: boost, limit of concurrent downloads, 10 files in order,
files stay correct while priorities change, pause, dead server, balancer) and the whole engine suite; in the app: menu, list, drag,
widget, restart. Before that: widget with real downloads from a local server: all templates, drag (position saved), right-click menu, "Pause all",
paused/completed state, list with 1, 4 and 8 files (pause, resume, reconnect, cancel, scroll, a server without resume), preview from the settings, CPU and memory (numbers in D-043). new test `busyPortIsReportedWithoutUncaughtException` (failed before the fix with the uncaught `BindException`);
`:integration:remote:test`. App run from the classes with a separate data folder: opacity/content sampled while Settings and Queues
open (fade 0 -> opaque, no other colour in between), both port clashes, "Use port N", every Settings page, search, a select, the proxy dialog and the
queue config looked at in dark and/or light theme.

**Not tested:** priority on a real internet line and with running yt-dlp/torrent downloads; widget over a real full screen game/video and with several monitors; packaged/installed build, Android APK (the shared module compiles for Android), other monitors/scales.

**Next session should start with:** merge and release if the user is happy with it.

## 2026-12-12 — Release v1.11.3-myidm.4 (Phase 14 UI polish, progress widget, Download First)
**Asked by the user:** merge Phase 14 and publish it, without any tests.

**Done:** `phase-14/ui-polish` merged to `main` (`586c8cc1`) and pushed; tag `v1.11.3-myidm.4` pushed. Built from the tag: installer
77,573,271 bytes (SHA-256 `0178ae2b…9e7c`), zip 89,960,043 bytes (`d1911e45…08df`), APK 13,448,230 bytes (`34c39c18…e41e`); extension
zip 1.5.3 reused. GitHub release https://github.com/kanharaghuwanshi/myidm/releases/tag/v1.11.3-myidm.4; website updated.

**This release was not tested:** only the build succeeded. No test suite was run for it, the installer, zip and APK were not opened,
installed or checked (signature and contents included). What was tried while developing is in the Phase 14 entry above.

**Next session should start with:** install `.4` from Explorer over `.3`, then the checklist in RELEASE.md section 4.

## 2026-12-12 — Phase 15: UI redesign (branch `phase-15/ui-redesign` in the app and the extension, not merged)
**Done:** shared flat design system for the desktop app; add download, progress and completed popups; "other downloads" with
drag-and-drop priority in the progress popup, reused in the Priority List window; widget that grows into one card (all five
templates); main window and all dialogs; extension 1.6.0 with shadcn/ui (popup, options, media list, page buttons). See D-045.
**Checked:** `DownloadPriorityTest` (new test for `insertBefore`), desktop and Android compile, Chrome and Firefox builds. Screenshots
of the running app: home, menus, add (single, multiple), progress with drag, completed, priority list, queues, settings, per host,
batch, enter URL, edit, category, about, widget closed/open in all templates (dark), several in light. Extension in a throwaway
Chrome: popup, options, page-button e2e and HLS media e2e against a mock app.
**Not checked:** Android on a device, checksum/updater/power action/error windows in the running app, right-to-left languages, UI scales
other than 100 %, several monitors, Firefox and Edge at runtime, the selection popup on pages, the widget's CPU use after the change.
**Next:** user feedback, then merge, release and update the website's screenshots.

## 2026-12-12 — Release v1.11.3-myidm.5 (Phase 15 UI redesign, extension 1.6.0)
**Done:** `phase-15/ui-redesign` merged to `main` in the app (`25f657a6`) and the extension (`6851b44`), pushed; tag
`v1.11.3-myidm.5`. Installer 77,690,468 bytes (SHA-256 `4aa4e0d8…8724`), zip 90,083,597 (`4d567ec9…675c`), APK 13,464,614
(`9592a539…9ab8`), extension zip 1.6.0 246,462 (`5b174287…b4c0`). GitHub release
https://github.com/kanharaghuwanshi/myidm/releases/tag/v1.11.3-myidm.5; website updated.

**Tested:** all engine tests and the phone page tests pass; the packaged app from the zip started with a separate data folder and
downloaded a file correctly; APK signature and app id; extension version in the zip.
**Not tested:** installing over the previous version, the installer itself, native messaging with the new extension, the APK on a phone.
Website screenshots of the new design were added on 2026-12-13.

**Next session should start with:** install `.5` from Explorer, reload the extension, RELEASE.md section 4.

## 2026-12-13 — Phase 16: Auto-update
**Branch:** `phase-16/auto-update`.
**Done:** own updater (D-047): `selfupdate` package and `myidm-install-update.ps1` in `shared/updater`, `desktop/update` (window, badge,
settings page), `scripts/myidm/UpdateManifest.java` and `release.ps1`. Fixed `DetachedLauncher`: paths with spaces were split.
**Tested:** 7 automated tests (versions, foreign/changed/broken manifests, cuts, pause, resume after restart, no Range, changed package,
failed install, helper that doesn't start, popup/remind/skip). Real installers in a folder with a space: `.5` → `.6` in 15 s with user
files kept; a version that doesn't report its start → rollback. In the packaged app: popup, settings page, Restart & Update with a failing
installer → app closed, old version restored and opened again with the reason. `release.ps1` without `-Publish`.
**Not tested:** check and download from GitHub (the current release has no `update.json`), the complete successful update started from
the window, the RunOnce recovery after a power cut, antivirus/PowerShell policies of other PCs, light theme.
**Next session should start with:** release `1.11.3-myidm.6` (RELEASE.md), install it by hand once; the following release is the first
real automatic update: watch it and `.myidm\system\update\myidm\helper.log`.

## 2026-12-13 — Release v1.11.3-myidm.6 (Phase 16 auto-update)
**Done:** `main` and tag pushed; GitHub release https://github.com/kanharaghuwanshi/myidm/releases/tag/v1.11.3-myidm.6 with installer,
zip, APK, extension 1.6.0, `SHA256SUMS.txt` and the signed `update.json`; website updated. Fixed `release.ps1` when started with `-File`
(after the tag, it does not affect the app).
**Tested:** installed over the old version on the user's PC through Explorer (silent): new files, data folder unchanged, `/ping` works,
the installed app read and accepted `update.json` from GitHub by itself.
**Not tested:** the engine tests were not run again (engine unchanged); the APK on a phone.
**Next session should start with:** the next release is the first real automatic update (`.6` → `.7`): update from inside the app and
check `.myidm\system\update\myidm\helper.log`.
