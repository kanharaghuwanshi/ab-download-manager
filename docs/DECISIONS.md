# Decisions

Format: `D-NNN — title` · date · decision · reason. Add new ones at the bottom; never rewrite old ones,
mark them "superseded by D-xxx" instead.

## D-001 — AB Download Manager is the base · 2026-12-01
**Decision:** Build on a fork of AB (`kanharaghuwanshi/ab-download-manager`), not from scratch.
**Reason:** AB already has a solid segmented engine with dynamic splitting, crash-safe resume, queues,
scheduler, categories, speed limits, browser extension and Windows installer, under Apache-2.0.

## D-002 — XDM is reference only · 2026-12-01
**Decision:** XDM (`xdm-reference`) may be read to understand ideas. No code, comments, or file structure is
copied into AB or the extension. Ideas are written down in our own words in `docs/XDM-GRABBER-NOTES.md`
and reimplemented in AB's style.
**Reason:** XDM is GPL-3.0; AB is Apache-2.0. Copying would force GPL on the whole project.

## D-003 — Small, separated changes to stay sync-able with upstream · 2026-12-01
**Decision:** Prefer new files/packages/modules and registration points (`DownloaderRegistry`,
`DownloaderInUiRegistry`, completion-action providers, DI) over editing large upstream files. Branch per phase:
`phase-N/<name>`. Periodic upstream merges on `sync/upstream-<date>` branches.
**Reason:** Keeps merge conflicts small when pulling upstream AB fixes.

## D-004 — Default branch is `master` · 2026-12-01 · **superseded by D-013**
**Decision:** The fork's default branch is `master` (inherited from upstream). "Merge to main" in our docs/prompts
means merge to `master`. Not renaming it.
**Reason:** Renaming would diverge from upstream and break `origin/HEAD` and tooling for no gain.

## D-005 — JDK 25 (Oracle) is accepted for local builds · 2026-12-01
**Decision:** Build with the already-installed Oracle JDK 25.0.4.1 (`jvm.toolchain=25` in `gradle.properties`).
JetBrains Runtime 25 (what upstream CI uses) is optional; switch to it only if a JBR-specific issue appears
(e.g. window decorations via `jbr-api`).
**Reason:** Build and run verified working with Oracle JDK 25; fewer tools to install.

## D-006 — FFmpeg as an external process for muxing/conversion · 2026-12-01
**Decision:** Merge/remux of HLS/DASH and post-download conversion call an external `ffmpeg.exe` (user-installed or
fetched into `.abdm/system/tools`), not a linked library and not a home-made transmuxer (for now).
**Reason:** Free, robust, handles every container/codec; process boundary avoids licence mixing (FFmpeg
LGPL/GPL builds) and native-library packaging. A pure-Kotlin TS concat stays as fallback when FFmpeg is absent.

## D-007 — No DRM bypass, ever · 2026-12-01
**Decision:** Widevine/PlayReady/FairPlay/EME-protected content is detected and reported as unsupported. HLS
AES-128 with a key the server openly serves is standard encryption, not DRM, and is supported.
**Reason:** Project rule; legal.

## D-008 — External tools run as separate processes · 2026-12-01
**Decision:** yt-dlp (Unlicense), FFmpeg, 7-Zip, and (if chosen) aria2c are invoked as child processes, never
bundled as linked code. Tool binaries live in `.abdm/system/tools`, with version check/update in-app.
**Reason:** Licence isolation, easy updates (yt-dlp changes weekly), small app.

## D-009 — Local-only ignores go in `.git/info/exclude` · 2026-12-01
**Decision:** IDE output folders (`bin/` from the VS Code/Eclipse Java extension) are excluded via
`.git/info/exclude`, not by editing upstream `.gitignore`.
**Reason:** Avoid needless diffs with upstream.

## D-010 — Secrets never go into the repo or docs · 2026-12-01
**Decision:** SSH key passphrases, API keys, tokens are never written into CLAUDE.md, docs, commits or memory.
Claude does not type passphrases or tokens. (Push method updated by D-013.)
**Reason:** Repo is pushed to GitHub; safety rule.

## D-011 — Windows desktop only; Android left as-is · 2026-12-01
**Decision:** Target Windows 11 desktop. Keep `android:app` untouched and compiling where cheap, but don't
develop or test it. Desktop builds skip Android (`SKIP_ANDROID_BUILD=true` for CI-style release builds).
**Reason:** Personal Windows tool; Android SDK adds setup cost.

## D-012 — Language · 2026-12-01
**Decision:** Chat replies in Hinglish; code, comments, commits and docs in English.
**Reason:** User preference.

## D-013 — `main` branch and HTTPS remotes · 2026-12-01
**Decision:** At the user's request, both forks (app + extension) use `main` as the working/default branch and HTTPS
remotes (`https://github.com/...`) authenticated by Git Credential Manager, so Claude can push without an SSH
passphrase. `upstream` remotes point to amir1376's repos over HTTPS; upstream syncs merge `upstream/master` into `main`.
The old `master` branch on GitHub stays until the user switches the default branch to `main` in GitHub settings.
**Reason:** Easier pushing; supersedes D-004.

## D-014 — Wait for the network instead of failing · 2026-12-01
**Decision:** On network/transport errors a download retries with exponential backoff (2 s → 15 s cap) and never
gives up while `DownloadSettings.retryNetworkErrorsIndefinitely` is true (default). HTTP 408/429/5xx keep the
limited retry count (`maxDownloadRetryCount`, app default 3); other 4xx on the first attempt fail at once.
Implemented in one new file (`DownloadRetryPolicy.kt`) called from the HTTP and HLS jobs.
**Reason:** IDM-like behaviour (sleep/Wi-Fi drops, server resets) without hammering servers; dead links still
reported immediately; small diff against upstream.

## D-015 — Engine tests without extra libraries · 2026-12-01
**Decision:** The engine test server is the JDK's built-in `com.sun.net.httpserver.HttpServer`; the only new test
dependency is `kotlin("test")`. Crash tests run the engine in a child JVM started with the test classpath.
Real-internet tests are opt-in through environment variables so the normal suite never downloads from the internet.
**Reason:** No version catalog changes, nothing new to keep in sync with upstream, offline-safe test runs.

## D-016 — Pin our extension id with a manifest key · 2026-12-01
**Decision:** The Chrome/Edge manifest of our extension build carries a public `key`
(`src/manifest/myidm.ts`), which fixes the id to `aodbldaikfcepegiaknmifjeflkemjbo`. The app's native messaging
manifest allows that id next to the store id. No private key is kept (not needed for unpacked extensions; a
`.crx` package in Phase 11 would need a new key pair and a new id).
**Reason:** Unpacked extensions otherwise get a path-based id, so native messaging could never be allowed for our build.

## D-017 — Pause, ask the app, then cancel or resume · 2026-12-01
**Decision:** On Chrome/Edge (MV3) the extension pauses the browser's own download while the app decides, and only
cancels it after the app accepted; otherwise it resumes it. `onDeterminingFilename` was evaluated and not adopted.
**Reason:** MV3 cannot block responses; cancelling first lost the file whenever the app was down. Measured: no
partial files remain after takeover, so `onDeterminingFilename` would add complexity without benefit.

## D-018 — Capture every download the browser starts (default on) · 2026-12-01
**Decision:** New extension option `captureAllBrowserDownloads` (default true): when the browser itself turns a
response into a download, the extension takes it regardless of the registered file-type list. The list still
decides for plain navigations (so PDFs/images the browser would display are not hijacked unless listed).
POST, blob: and data: downloads always stay in the browser (the app cannot fetch them).
**Reason:** Project goal "catch every download"; files without an extension were missed before.

## D-019 — Extension e2e kit in its own folder · 2026-12-01
**Decision:** `e2e/` in the extension repo has its own `package.json` (puppeteer-core only) and drives the
installed Chrome/Edge with throwaway profiles; no browser binaries are downloaded, upstream `package.json` is untouched.
**Reason:** Repeatable measurements without touching the user's browser profiles and with no upstream diff.

## D-020 — FFmpeg input is never guessed · 2026-12-02
**Decision:** `FFmpegMediaMuxer` picks the input demuxer itself from the first bytes (`-f mpegts|mov|...`) and allows
only the `file` protocol. ffmpeg is taken from `.abdm/system/tools` or absolute PATH folders, never the working directory.
**Reason:** The segments come from the internet; a "segment" that is really a playlist could otherwise make ffmpeg read
local files or other addresses.

## D-021 — Captured cookies stay on their host · 2026-12-02
**Decision:** `Cookie`/`Authorization` (and basic auth) are sent only to the host of the playlist; Referer, Origin and
User-Agent go to all segment hosts. Range, conditional, `Sec-*`, `Proxy-*` and `Host` headers are never replayed.
**Reason:** Segments often live on other CDNs; login cookies must not leak there. Sites that need cookies on a sibling
sub domain may fail, then revisit.

## D-022 — The handover never waits for the user · 2026-12-02
**Decision:** Extends D-017: the paused browser download is resumed without waiting for the "can't connect" alert, the
app gets 10 s to answer `/add`, and a copy that completed before the answer is deleted once the app took it.
**Reason:** Phase 3 version left running downloads paused when the app was down, and kept a second copy when it was slow.

## D-023 — DASH uses the HLS downloader · 2026-12-02
**Decision:** No separate `DashDownloader` (as first planned). The "hls" type downloads both; the loader decides by the
text of the manifest. Types, item class and saved data keep their HLS names.
**Reason:** After planning, both are lists of segments per track: job, parts, retry, keys, muxing and the add/edit UI are the
same. A copy would be ~1500 lines to keep in sync with upstream.

## D-024 — Captured playlist text is only a fallback · 2026-12-02
**Decision:** The app always asks the link first and uses the browser's text only when the server refuses or does not answer
with a playlist. The text is saved with the download until it is finished. Playlists made by the page (blob:) get a link on
the page itself (`#abdm-...`). The extension waits for the player's text and does not load variants on its own.
**Reason:** A fresh playlist has fresh tokens; a link that works once must stay for the player. Pages can fake such messages,
so they must never replace a working answer.

## D-025 — Encrypted media is checked in the file, too · 2026-12-02
**Decision:** The first part of every track is checked for encrypted MP4 sample entries (`encv`/`enca` + `sinf`/`schm`); then
the download stops with the DRM message.
**Reason:** Some manifests don't announce the protection; the result would be a big unplayable file.

## D-026 — yt-dlp is an external program that the app controls completely · 2026-12-03
**Decision:** Own download type around `yt-dlp.exe`. The user's yt-dlp configuration and plugins are ignored, the link is always
the last argument after `--`, formats are only accepted in fixed forms. The app prefers its own copy (official GitHub release,
SHA-256 from the release's checksum file, checked for updates every 7 days) to one on the PATH.
**Reason:** A download must do what the app shows; nothing from a page or the browser may become an option.

## D-027 — A killed yt-dlp download is rolled back before it continues · 2026-12-03
**Decision:** Pausing kills the whole process tree. Before the next start the last 64 KB of a partial file are dropped, and
fragmented downloads are put together again from their complete fragments (`--keep-fragments`).
**Reason:** yt-dlp appends a fragment before it writes its state; a kill could leave a fragment in the file twice without any
decode error.

## D-028 — No cookies for yt-dlp · 2026-12-03
**Decision:** The extension sends only the link of the page.
**Reason:** yt-dlp talks to many hosts of a site, and a login should not be stored in a download. Videos behind a login fail.

## D-029 — A queue is complete only when all of its work is done · 2026-12-04
**Decision:** The power action of a queue (shut down, sleep...) runs only when its last event was a finished download and
nothing failed or was paused. A failed or paused item gives a notification instead. Removing the last item is not an end.
**Reason:** Before, pausing or a dead link at the end could shut the PC down; a user leaving the PC overnight rather wants to
see the failed item than a PC that is off. IDM shuts down anyway; the user confirmed on 2026-12-04 that they want it this way.

## D-030 — The scheduler looks at the clock, and the global schedule is only a default · 2026-12-04
**Decision:** Every queue waits at most 20 s and then compares the clock with its schedule; only the latest change since the
last look counts (after sleep: a passed stop time stops the queue but runs no power action when it is more than 2 min late).
A stop time not later than the start time is on the next day. The global schedule applies to queues without their own and
never starts an empty queue. A missed start is made up at app start, but not in a window in which the user stopped the queue.
**Reason:** A single long `delay` misses times after PC sleep; a PC woken in the morning must not shut down because of the
night's stop time; "Download later" items must not start because an empty queue was made active.

## D-031 — Refresh link takes the next captured download of the same size · 2026-12-04
**Decision:** "Refresh Link" (HTTP downloads only) pauses the item, opens its download page and waits 3 minutes. The next
download the browser sends belongs to it when the file name is the same, or when it is the only waiting item. The link is
probed first: a different size (or a web page) means another file, so it is added as a normal download and the item keeps its
old link. When the size is the same, the item takes the new link, headers (cookies) and the new ETag, then resumes.
**Reason:** IDM's "refresh download address" works the same way. Signed CDN links of the same file often come from another
server with another ETag; refusing them would make refresh useless, and the user asked for exactly this link. The size check
keeps a wrong click from mixing two files.

## D-032 — Mirrors: same size and range support, cookies stay on their host · 2026-12-04
**Decision:** An HTTP item may have `mirrors` (other links of the same file). At every start the engine probes them and uses
only those with the same size and range support. Each new connection takes the link with the fewest connections; a link that
fails twice in a row rests 30 s (failover). When the main link does not answer at start, the first mirror that answers gives
the size; ETags are compared only for answers of the main link. Cookie/Authorization headers and username/password are sent to
a mirror only when it is on the same host as the main link.
**Reason:** Real mirrors are different servers (different ETags), so only the size can be compared. Spreading by connection
count needs no speed measurement and gives the slow server fewer bytes anyway (its parts take longer, the fast server's parts
are split dynamically). Sending a site's cookies to another host would leak them.

## D-033 — Checksum results live outside the download item · 2026-12-04
**Decision:** The automatic checksum check stores its results in `download_db/checksum_results.json` (one map), not in the
download item. A result is forgotten when the download starts again or is removed.
**Reason:** Keeps the upstream item format unchanged (easier upstream sync); the result is derived data that can always be
computed again ("Verify Checksum").

## D-034 — Torrents through an external aria2c over JSON-RPC · 2026-12-09
**Decision:** Torrents and magnet links are downloaded by **aria2c 1.37.0**, one process for the whole app, started lazily with
`--enable-rpc` on 127.0.0.1 (random port, random secret, `--stop-with-process=<app pid>`) and controlled over JSON-RPC
(`ExternalAria2`). Nothing from a link or a torrent goes on the command line. The app installs aria2c itself into
`system/tools` from the pinned GitHub release zip, checked against SHA-256 `67d01530…b288` (cross-checked with Scoop's manifest),
or uses one on the PATH. The app keeps the item, parts and the torrent file (`downloadData/<id>/meta.torrent`); aria2 only
downloads (`check-integrity` on every start, `select-file`, `index-out` to rename, `bt-remove-unselected-file`).
Defaults: seed ratio 1.0, at most 30 min, upload unlimited, DHT on, and three public UDP trackers added to public torrents and
magnet links (never to private torrents; editable, can be emptied).
**Reason:** aria2 is mature, small, and as a separate process its GPL-2.0 licence does not mix with the Apache-2.0 app (same as
yt-dlp and FFmpeg, D-008). Rejected: jlibtorrent (native library per platform inside the JVM, a crash takes the app down, bigger
work), Bt (pure Java, unmaintained). Extra trackers: on this PC Debian's tracker was unreachable and aria2's DHT found no peers in
4 minutes, while public trackers gave 44 peers at once; magnet metadata came in ~10 s instead of minutes.
**Costs:** peer and tracker traffic of aria2 does **not** use the app's proxy (only the `.torrent` download does); no uTP and no
BitTorrent v2; seeding stops when the app exits; a Windows "Default apps" choice for magnet beats our HKCU keys.

## D-035 — Post-download actions: own queue, external tools, settings outside the category · 2026-12-09
**Decision:** Actions run in `PostDownloadActionRunner`, a queue of its own fed by the completion hook (the hook only adds
the download), one download after the other, in a fixed order: checksum result (a mismatch or a failed check stops all
actions) → extract → convert → command → open folder; a failing step does not stop the others. Extracting uses 7-Zip when it is
installed (tools folder, PATH, Program Files) and otherwise Windows' own `System32	ar.exe` (bsdtar/libarchive reads zip, 7z,
rar, tar.*), never a `tar.exe` from the PATH (GNU tar can't read zip/rar). An archive is listed first (entries with `..`, a drive
or a leading slash stop it), extracted into a new hidden folder, checked again (no links/junctions, everything inside), then
moved next to the archive. Converting uses FFmpeg presets with `file:` paths. The user's command is split into arguments before
`{file}`/`{folder}`/`{name}` are filled in, runs without a shell, and a `.bat`/`.cmd`/`cmd` command refuses file names with
characters cmd.exe treats as commands. All actions are off by default; the settings live in
`config/options/postDownloadActions.json` (a default set + a set per category id), not in the upstream `Category` class.
**Reason:** Upstream runs completion actions one after the other in the event collector: a long extract would hold up the next
download's actions (and power actions). `tar.exe` comes with Windows 10/11, so extracting works without installing anything.
Extract-then-check keeps a bad archive from writing outside the download folder even if a tool misbehaves. Keeping the settings
outside `Category` keeps upstream sync easy (same idea as D-033).
**Costs:** no archive passwords (reported as not supported); archives in several parts need 7-Zip; a category set replaces the
default set as a whole; the command sees the downloaded file, not the extracted folder.

## D-036 — Phone / LAN access: separate server, LAN-only, token in the QR code · 2026-12-09
**Decision:** The phone page is served by a server of its own (`integration:remote`, Ktor CIO, default port **15152**), off by
default and started from Settings > Phone Access. The browser-integration server stays on 127.0.0.1:15151 and none of its routes
exist on the new server. It binds to all interfaces but answers only clients with a local-network address (private IPv4,
link-local, loopback, IPv6 ULA, 100.64/10), so a router port forward does not open it to the internet. Every `/api/*` call needs
`Authorization: Bearer <token>`: 32 random bytes made on the first start and kept in `config/options/remoteAccess.json`, compared
in constant time; 10 wrong tokens from one address in 10 minutes block that address for the rest of the window. The QR code holds
`http://<lan-ip>:<port>/#t=<token>`; the token is in the fragment, so browsers never send it to the server or in a Referer, and the
page moves it to `localStorage` and removes it from the address bar. The page sends the token only in the header (no cookie →
no CSRF), the server sends no CORS headers, a strict CSP (no inline script) and `no-store`. Plain HTTP, no HTTPS.
Adding a link from the phone uses the browser's silent add (the app checks the link, picks name, category, start or Main queue);
the API waits up to 13 s and reports links whose add window opened on the PC instead (`waitingOnPc`). The phone can't delete
downloads or files and can only change the global speed limit among the settings.
**Reason:** A second server keeps the old local API (which can start headless downloads with only an optional key) away from the
network. HTTPS on a LAN needs a self-signed certificate that phones warn about, and creating one needs `keytool`/BouncyCastle in the
packaged runtime; the 256-bit token plus LAN-only addresses is enough for a home network. Reusing the silent add gives phone links
the same type detection (HTTP, HLS/DASH, yt-dlp, magnet) as the clipboard.
**Costs:** on an untrusted Wi-Fi someone who can read the traffic can read the token (HTTP); a phone keeps the token until
"New token" is pressed; Windows asks once to allow the app on the network (private networks only); the page polls every 1.5 s
while it is open.

## D-037 — Our own build: name "MyIDM", data in `.myidm`, updater off, extension shipped unpacked · 2026-12-09
**Decision:** The release build is called **MyIDM** everywhere the build decides the name: `getAppName()`/`getPrettifiedAppName()`
in `buildSrc` (exe `MyIDM.exe`, `MyIDMCli.exe`, `MyIDMNativeMessagingHost.exe`, install folder `%LOCALAPPDATA%\MyIDM`, Start menu,
uninstall entry, Run key, window titles), its own Windows upgrade UUID, vendor/publisher "MyIDM", About/website/source links to our
fork, and "Based on AB Download Manager" in the About page. The Gradle project name, the Kotlin packages and the native messaging
host name `com.abdownloadmanager` stay as upstream (the extension and upstream merges depend on them).
Data lives in `%USERPROFILE%\.myidm`. When that folder is missing at start, `.abdm` is copied into it once (to a temporary folder,
then renamed; lock/port files, logs, native-messaging manifests and update downloads are left out), and the old folder is never
touched. The built-in updater is off: "Check for update" is disabled and no request goes to GitHub (`UpdatesOff.kt`; upstream's
checker stays in `Di.kt` unused). Release builds put the built Chrome/Edge extension (renamed "MyIDM Browser Integration", same id)
in `<install>\extension\chrome` with a README, and the installer adds a "Browser Extension Folder" Start-menu shortcut.
**Reason:** With upstream's name, UUID and data folder our installer would install over an official AB (and vice versa), and the
upstream updater would replace our build with upstream AB without our features. A copy instead of a move keeps an official AB
working with its data. Chrome/Edge refuse self-signed `.crx` files from outside the store, so "Load unpacked" from a fixed folder is
the only way without a store account; the install folder survives upgrades, so a reload picks up the new extension.
**Costs:** official AB and MyIDM can't run at the same time (both want port 15151 and the same native messaging host name; the last
one started owns the browser). After the first copy the two data folders go their own ways. New versions are installed by hand.
The extension must be loaded by hand once (developer mode).

## D-038 — MyIDM logo, a separate `myidm` repo for releases + website on Vercel · 2026-12-09
**Decision:** MyIDM has its own logo: three download streams that merge into one arrow landing in a tray (multi-connection →
one file), emerald `#10B981` → sky `#0EA5E9`. Sources in `assets/myidm` (`myidm-logo.svg` tile, `myidm-mark.svg` bare mark,
rendered PNGs); exe/installer icons, NSIS images, phone page and extension icons are made from them; the in-app icon is a Compose
vector of the same drawing (`MyIdmAppIcon.kt`, swapped in `MyIcons.appIcon`; upstream's `AppIcon.kt` untouched).
Releases (installer, portable zip, `SHA256SUMS.txt`) are published in a separate public repo **`kanharaghuwanshi/myidm`**, which also
holds the static install website (`website/`), deployed by a Git-connected Vercel project to https://myidm.vercel.app. The source tag
(`v1.11.3-myidm.1`) stays in this repo. Version scheme `v<upstream base>-myidm.<n>` (RELEASE.md).
**Reason:** The fork repo is mainly upstream's code and history; a short repo named after the product gives users one place for
downloads and the website, and keeps release binaries out of the source repo. A static site needs no build and no secrets.
**Costs:** two places to update per release (tag here, release + website there); website download links name the version and must be
changed each release; the installer is still not code-signed.

## D-039 — MyIDM for Android: upstream's Android app with our id, signed APK outside the stores · 2026-12-09
**Decision:** The Android app is upstream's `android/app` with MyIDM branding: application id **`com.myidm.android`** (set in
`android/app/build.gradle.kts`; Kotlin namespace and the desktop/native-messaging package name stay `com.abdownloadmanager`), name
"MyIDM", launcher/round/notification icons from the MyIDM mark, built-in updater off (`android/.../util/UpdatesOff.kt`). It gets
every engine change in common code (retry policy, mirrors, HLS/DASH) but no desktop-only feature (yt-dlp, aria2, FFmpeg, 7-Zip,
extension, phone page, automatic checksum check). The APK is signed by upstream's `SignApkTask` with our own keystore kept outside
the repos in `%USERPROFILE%\.myidm-signing` (`myidm-release.jks` + `signing.properties`, read into `ABDM_KEYSTORE_*` environment
variables at build time); certificate SHA-256 `4B:7F:5A:78:…:51:99:A4` is published on the website. Distributed as one universal
APK in the `myidm` releases (not Google Play). Android SDK in `C:\Users\Admin\Android\Sdk` (platform 37.0, build-tools 36.1.0),
`local.properties` → `sdk.dir`.
**Reason:** Upstream's id would make the APK an "update" of the official AB app with another signature (install fails) and mix the
two; our own id installs side by side. Reusing upstream's app keeps the fork easy to sync. A store listing needs an account,
review and a privacy form; a signed APK from our releases works today.
**Costs:** losing the keystore means users must uninstall to update; Play Protect may warn about an unknown APK; Android build not
tested on a device in the session that made it (no phone/emulator on this PC).

## D-040 — Download buttons on page items; the app decides about its window · 2026-12-10
**Decision:** The extension's content script (`src/pagebuttons/PageButtons.ts`) puts a small button (closed shadow DOM, custom
tag `myidm-page-button`) on thumbnail links to video pages, on big `<video>` players and after links to the registered file types,
only while the extension option `pageDownloadButtons` is on (default off; the extension already has access to all sites, so no extra
browser permission is asked). It rescans throttled (600 ms) on DOM changes and reads the link at click time, because sites like
YouTube reuse thumbnail elements. Video pages are sent as `ytdlp` items (YouTube links trimmed to the video, no playlist), plain
`http(s)` videos and file links as `http` items with cookies. The request carries `options.fromPageButton`. The app keeps the
"show the Add Download window for page buttons" choice in `config/options/pageButtonOptions.json` (`PageButtonOptionsStorage`):
when it is off the item is imported silently and started; when on, the window opens with a checkbox to turn it off. The same switch
is in Settings > Browser Integration.
**Reason:** the user wanted the choice inside the download window; the window lives in the app, so the app owns the setting and
the extension only marks where the request came from. A separate options file keeps upstream's settings model untouched.
**Costs:** sites that change their markup may lose the buttons; on YouTube a `<video>` gets a button only in the player of a video
page; buttons are always visible (semi-transparent), which some pages may find busy.

## D-041 — Windows fade in through native opacity; a taken port is a message, not a crash · 2026-12-12
**Decision:** `CustomWindow` uses Compose's `SwingWindow` (v2) instead of `Window` to prepare the native window before it is shown:
themed background and opacity 0, then a 160 ms fade to opaque (`SmoothWindowOpening.kt`). Only on Windows and only while the window
is undecorated (our builds run on the Oracle JDK; with the JetBrains Runtime windows are decorated and open as before). Ktor servers
(phone page and browser integration) are started in a scope of their own with an exception handler, because a taken port makes
Ktor both throw from `start` and fail a root coroutine, which the app showed as a crash window.
**Reason:** every window popped in abruptly after the ~0.25 s it takes to create; one shared place fixes all of them.
**Costs:** creating the window still takes that time (Compose/Direct3D), the fade only hides the pop; closing is not animated.

## D-042 — Flat settings look after shadcn/ui, behind one composition local · 2026-12-12
**Decision:** Settings and the queue config page use a flat layout (sidebar with search, titled sections without cards, description
under the title, thin lines, filled borderless controls). shadcn/ui itself is React/Tailwind and can't run in Compose, so only its
design rules were reimplemented. `LocalCompactControls` (shared, default false) switches `Switch`, `MyTextField`, `ActionButton`,
`RenderSpinner`, `RenderConfigurableGroup` and the desktop `ConfigTemplate`; colors come from the active theme.
**Reason:** one switch keeps Android, other windows and upstream's layout unchanged and the fork easy to sync.
**Costs:** `SettingsPage.kt` and the section list in `DesktopSettingsComponent.kt` differ from upstream; section titles are English only.

## D-043 — Floating progress widget drawn with Java2D · 2026-12-12
**Decision:** `desktop/.../progresswidget`: a small always-on-top window while something downloads, five templates (bar, pill, ring,
speedometer, speed graph), opacity, position remembered, options in `config/options/progressWidget.json`, on by default. It is a
plain Swing window painted with Java2D, not a Compose window. It exists only while something downloads (plus 4 s for the result),
is drawn once per second (the speedometer's needle moves for about 0.3 s) and is hidden while a full screen app is in front
(`SHQueryUserNotificationState`).
**Reason:** the user wanted it only if it stays light. A Compose window would bring its own GPU surface. Measured with a steady
download and the main window minimized: 0.1-0.3 ms per draw; whole process on average 6.1 % of one core without, 7.3 % (bar) and
6.9 % (speedometer) with the widget; memory difference (about 10 MB or less) within the noise.
**Controls (same day):** every template has a pause/resume button and an arrow that opens a list over or under the widget: per file
pause/resume, reconnect (pause + resume, only when the server can continue), cancel (second click within 4 s, deletes the partial
file) and details (server, average/peak speed, connections, folder). "Server speed" is what was measured while downloading; what the
server could give at most isn't known. Pausing a download that can't be resumed also needs a second click. Items paused from the
widget, and failed ones, stay in it until it is hidden.
**Costs:** its look is drawn by hand and doesn't follow changes of the Compose controls; texts are English only.

## D-044 — "Download first": an ordered priority list that shares by connections · 2026-12-12
**Decision:** `DownloadPriorityManager` (engine, `priority` package) keeps an ordered list (`config/options/priorityList.json`). The
first one that downloads gets `DownloadShare.Boosted` (twice the default connections, 16 to 32; a count the user set for that
download is kept), all other downloads `DownloadShare.Background` (2 connections at first). It starts at once, beyond the limit of
concurrent downloads, and nothing is paused for it. When it finishes or fails, the next one of the list starts; after a pause by the
user nothing is started. `PriorityBalancer` raises the others one connection at a time as long as the first one keeps 95 % of its
best speed, otherwise it halves them and waits a minute. The share is a runtime value in `DownloadJob`, never saved, so the user's
thread and speed settings are untouched.
**Reason:** the user chose "the others go on slowly". On a full line connections get about equal parts, and unlike speed limits they
leave nothing unused when the server of the first one is the slow part.
**Limits:** yt-dlp reads its connections only when it starts; torrents behind a priority download get a speed limit instead; a
download that starts retrying while boosted loses the extra connections; total speed doesn't rise.

## D-045 — One flat design for the whole desktop app; shadcn/ui in the extension · 2026-12-12
**Decision:** `LocalCompactControls` (D-042) is now on for the whole desktop app. It is provided once, together with
`MyColors.flat` (gradients become one solid accent) and `FlatIndication` (quiet hover/press tint instead of the ripple), in
`PlatformThemeDefinitions.desktop.kt`. New building blocks are in `shared/ui/widget/compact/FlatControls.kt` (buttons, badge,
progress, card, tabs). Android doesn't provide any of it and keeps its look. Popups are moved into the window instead of being cut.
**Priority list:** one composable, `PriorityDownloadList`, shows all unfinished downloads in the progress popup and in the Priority
List window. Dropping a row calls `DownloadPriorityManager.insertBefore(id, before)`: an id, not an index, because the list can
change while the user drags and the popup doesn't show the current download.
**Floating widget (replaces the separate list of D-043):** the window always has the size of the opened card; opening only draws.
Resizing a transparent window while it grows upwards flickers, and what isn't drawn lets clicks through.
**Extension:** real shadcn/ui components (Radix, Tailwind 3 tokens, light and dark by the browser's setting); daisyUI is removed.
The media list on pages moved into a shadow root, and names from the page are now set as text, not as HTML.
**Costs:** more upstream files differ (all dialogs, the progress page), new texts are English only, and the opened widget's window
needs about 1 MB more memory.

## D-046 — Windows 11 draws the window frame · 2026-12-12
**Decision:** our undecorated windows get rounded corners, border color and shadow from DWM (`RoundedWindowFrame.kt`, two
`DwmSetWindowAttribute` calls through JNA). Without Windows 11 the square border drawn in Compose stays.
**White line:** at 125 % a window whose height isn't a whole number of pixels gets a drawing surface up to 2 px larger than itself;
the strip left at the top showed AWT's light gray. All AWT components below a window now have the theme's background.

## D-047 — Our own signed auto-updater (Windows) · 2026-12-13
**Decision:** MyIDM updates itself from the GitHub releases of `kanharaghuwanshi/myidm`. Upstream's updater stays off (D-037): it checks
no hash or signature, puts the installer into the user's download list and has no way back.
**Metadata:** one release asset `update.json` (payload + Ed25519 signature), read from `releases/latest/download/update.json`: no API, no
rate limit, no server. The public key is in `Updates.kt`, the private key only in `%USERPROFILE%\.myidm-signing\update-ed25519.key`.
The signed payload holds size and SHA-256 of the installer, so a package that matches was published by us. Older versions are refused.
**Core:** `shared/updater/src/desktopMain/.../selfupdate`: `UpdateService` is the only owner of the state (check once a day, download with
Range and retries, popup, skip, remind after 24 h); window, badge and Settings > Updates (`desktop/update`) only show it.
**Install:** only after a click and a second hash check. A PowerShell helper, started through WMI so it outlives the app, copies the old
app, runs the NSIS installer silently, and waits until the new version itself reports that it started; otherwise it puts the copy back.
A RunOnce entry does the same after a shutdown in the middle. User data is never touched. The app closes only once the helper runs.
**Not chosen:** Authenticode (paid certificate; SmartScreen can still warn for installers downloaded in a browser), Sparkle/Velopack
(would replace our installer), delta updates, beta channel, GitHub Actions (release keys stay on this PC).
**Costs:** whoever has the private key can update every installation; losing it means one manual installation for all users. Versions
up to `1.11.3-myidm.5` have no updater. The portable zip and Android only get a link / nothing. The browser keeps the old unpacked
extension until it is reloaded.
