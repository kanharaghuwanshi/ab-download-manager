# CLAUDE.md — MyIDM (AB Download Manager fork)

## Goal
A personal Windows 11 download manager that matches or beats IDM, built on AB Download Manager:
segmented multi-connection downloads with crash-safe resume; Chrome/Edge integration that catches every
download; video grabber with HLS/DASH; queue, scheduler, speed limiter, categories, auto-shutdown; and beyond
IDM: yt-dlp, torrent + magnet, refresh expired links, mirrors, checksum verify, post-download actions
(extract, FFmpeg convert), LAN web UI for phone control.

## Workspace
All under `C:\Users\Admin\OneDrive\Desktop\Coding\Coding Projects\Web-dev Projects\Projects\MyIDM\`:

| Folder | Role |
|---|---|
| `ab-download-manager` | **Main app (this repo)**. origin = `kanharaghuwanshi/ab-download-manager`, upstream = `amir1376/ab-download-manager` (upstream's branch is `master`). Our default branch: `main`. Remotes use HTTPS. |
| `ab-download-manager-browser-integration` | Browser extension (Vite/React/TS, Chrome MV3 + Firefox). origin = `kanharaghuwanshi/ab-download-manager-browser-integration`, upstream = `amir1376/ab-download-manager-browser-integration`. Default branch `main`. HTTPS. |
| `xdm-reference` | XDM source — **read-only reference** for the video grabber. |
| `myidm` | **Releases + website** (D-038). origin = `kanharaghuwanshi/myidm` (public). GitHub releases (installer, zip, APK, extension zip, SHA256SUMS) and the static site: edit `site/` (layout, pages, `release.json`), run `python site/build.py` → `website/`, push; Vercel deploys https://myidm.vercel.app. `gh` CLI is installed and logged in. |

Docs: `docs/ROADMAP.md` (phases + feature gap), `docs/PROGRESS.md` (session log), `docs/RELEASE.md`, `docs/ARCHITECTURE.md`
(modules, engine, data, end-to-end flow), `docs/XDM-GRABBER-NOTES.md`, `docs/DECISIONS.md`.

## Rules
1. **XDM licence rule:** XDM is GPL-3.0, AB is Apache-2.0. Read XDM only to understand ideas (mainly the
   video/stream grabber). **Never copy XDM code, comments or structure.** Reimplement ideas in AB's style
   from `docs/XDM-GRABBER-NOTES.md` and public specs. Don't keep XDM files open side by side while writing code.
2. **No DRM bypassing.** Detect DRM and report "not supported". (HLS AES-128 with a served key is fine.)
3. **Free tools only.** External tools (FFmpeg, yt-dlp, 7-Zip, aria2c…) run as separate processes (D-006, D-008).
4. **Keep the fork sync-able:** small, separated changes; prefer new files/packages and existing registration
   points (`DownloaderRegistry`, `DownloaderInUiRegistry`, `di/Di.kt`, completion-action providers) over editing
   big upstream files. Don't reformat upstream code. Don't edit upstream `.gitignore` for local junk
   (use `.git/info/exclude`).
5. **Language:** reply to the user in Hinglish; code, comments, commit messages and docs in English.
6. **Secrets:** never write passphrases/tokens/keys into the repo, docs or memory. Remotes are HTTPS and
   authenticate through Git Credential Manager; never type credentials. If a push asks for login, the user does it.
7. Platform is Windows 11. Shell commands for the user: PowerShell. Paths contain spaces — always quote them.
8. Record any non-obvious choice in `docs/DECISIONS.md`.

## Build & run (Windows)
Prereqs: JDK 25 (`JAVA_HOME` → `C:\Program Files\Java\jdk-25.0.4.1`; JetBrains Runtime 25 also works), Git,
NSIS 3 in `C:\Program Files (x86)\NSIS` for the installer (`winget install NSIS.NSIS`, installed in Phase 11).
Node.js 24 + npm for the extension. Gradle comes from the wrapper (9.8.0). No Android SDK needed for desktop tasks.

From `ab-download-manager/`:

```powershell
.\gradlew.bat :desktop:app:classes            # compile check (first run downloads deps, several minutes)
.\gradlew.bat :desktop:app:run                # run the desktop app from source
.\gradlew.bat :downloader:core:desktopTest    # engine tests (~2 min, add --rerun to force a re-run)
.\gradlew.bat :desktop:app:createDistributable   # portable app folder in desktop/app/build/...
$env:SKIP_ANDROID_BUILD="true"; .\gradlew.bat createReleaseFolderForCi   # installer + zip -> build/ci-release/binaries (docs/RELEASE.md)
```

Notes:
- Our build is **MyIDM** (D-037): `MyIDM.exe`, `MyIDMCli.exe`, `MyIDMNativeMessagingHost.exe`, installed per user in
  `%LOCALAPPDATA%\MyIDM` with the unpacked extension in `extension\chrome`. Dev runs and the installed app use
  `%USERPROFILE%\.myidm` (the first start copies an old `.abdm` once and leaves `.abdm` alone). Don't run two at once
  (lock `config/app.lock`, port 15151). Back up `.myidm` before risky engine work. Upstream's updater is off; ours is `shared/updater/.../selfupdate` +
  `desktop/update` (D-047, tests: `:shared:updater:desktopTest`). Never lose, print or commit `.myidm-signing\update-ed25519.key`.
- Android (D-039): SDK in `C:\Users\Admin\Android\Sdk` (`local.properties` → `sdk.dir=C:/Users/Admin/Android/Sdk`, not committed).
  `.\gradlew.bat :android:app:assembleRelease`; the signed APK comes from `createReleaseFolderForCi` with the `ABDM_KEYSTORE_*` values
  of `%USERPROFILE%\.myidm-signing\signing.properties` in the environment (RELEASE.md). Never print, commit or copy that file or the
  keystore into a repo. App id `com.myidm.android`. No phone/emulator on this PC: APKs are checked with apksigner/aapt2 only.
- **Start installers and the installed app through Explorer** (`explorer.exe "<path>"`), not straight from the shell: the
  shell runs inside the Claude app's MSIX package, so an installer started from it lands in
  `%LOCALAPPDATA%\Packages\Claude_*\LocalCache\Local\MyIDM`, which Chrome and the user never see (found in Phase 11).
- Smoke test while running: `curl.exe -X POST http://127.0.0.1:15151/ping` → `pong`;
  `curl.exe http://127.0.0.1:15151/queues` → JSON list.
- The VS Code Java extension creates `*/bin/` folders; they are excluded locally via `.git/info/exclude`.
- Engine tests live in `downloader/core/src/desktopTest` (local `TestHttpServer`, `EngineFixture`, hard-kill
  `CrashHarness`). Every engine change must keep them green; add a test for every engine bug fixed.
- Opt-in real-internet test (downloads a real file, kills the engine 3 times, verifies hash):
  ```powershell
  $env:ABDM_REAL_URL="https://cdimage.debian.org/debian-cd/current/amd64/iso-cd/debian-13.8.0-amd64-netinst.iso"; .\gradlew.bat :downloader:core:desktopTest --tests "*RealDownloadKillTest*" --rerun
  ```
  Optional env: `ABDM_REAL_SHA256`, `ABDM_REAL_CONNECTIONS`, `ABDM_REAL_DIR`, `ABDM_REAL_KEEP`, `ABDM_TEST_USER_AGENT`.
  Avoid proof.ovh.net (blocks the IP after heavy multi-connection use).
- HLS tests generate their streams with FFmpeg and are **skipped** without `ffmpeg`/`ffprobe` on the PATH; check that they
  really ran.
- Phone / LAN page (Phase 10, D-036): `.\gradlew.bat :integration:remote:test` (auth, LAN-only, actions; ~1 min). To look at the
  page without the app: `$env:ABDM_REMOTE_DEMO_SECONDS="600"; .\gradlew.bat :integration:remote:test --tests "*RemotePageDemo*" --rerun`,
  then open `http://127.0.0.1:15153/#t=demo-token-for-the-ui-check-0000` (fake data). In the app: Settings > Phone Access; port 15152.
  After editing the page, reload it for real: a link that differs only after `#` does not reload.
- Test with files that are still running when something happens, not only tiny ones, and read failed/unexpected rows
  before committing (both were missed in Phase 3).

Extension (from `ab-download-manager-browser-integration/`):

```powershell
npm ci
npm run build:chrome      # output: dist/chrome  -> chrome://extensions or edge://extensions, "Load unpacked"
npm run watch:chrome      # rebuild on change during development
cd e2e; npm ci; node run.mjs   # capture matrix in throwaway Chrome/Edge profiles (close the app first: needs port 15151)
```
Media detection: `node media-e2e.mjs` (mock app), `--real-app` with the packaged app, `--case hls,dash,once,blob,referer`,
`--stream <public m3u8/mpd> --pick 180p`.
`node ytdlp-e2e.mjs` (mock app), `--real-app` (local page, real yt-dlp; needs a clean `.myidm`). Real yt-dlp test in the engine:
`ABDM_YTDLP_URL` (uses traffic, see `RealYtDlpTest`). Keep test rounds short: key tests and one end-to-end run per phase.
See `e2e/README.md` for `--app-mode slow|reject|down`, `--no-extension`, `nm-check.mjs`, `real-e2e.mjs`.

Load our extension in your own Chrome/Edge (one time, by hand):
1. `npm run build:chrome` in the extension repo.
2. Open `chrome://extensions` (or `edge://extensions`), turn on **Developer mode**, click **Load unpacked**, pick
   `ab-download-manager-browser-integration\dist\chrome`. The id must be `aodbldaikfcepegiaknmifjeflkemjbo`.
3. Remove/disable the store "AB Download Manager Browser Integration" extension so only one captures downloads.
4. After every rebuild press the reload icon on the extension card.
Native messaging only works with the packaged/installed app (`:desktop:app:createDistributable`, run the exe once):
dev runs (`:desktop:app:run`) skip registering it.

## Session protocol
**START**
1. Read `CLAUDE.md`, `docs/ROADMAP.md`, the last 3 entries of `docs/PROGRESS.md`.
2. Run `git log --oneline -15` (and `git status`) in this repo (and in the extension repo if the phase touches it).
3. Summarise the current state to the user (in Hinglish) **before** starting work: current phase, what's done,
   what's pending, known bugs, what this session will do.

**WORK**
- One phase per session, on branch `phase-N/<name>` (e.g. `phase-2/engine-hardening`) created from `main`.
- Keep changes small and separated so the fork stays easy to sync with upstream AB.
- Commit in logical steps with clear English messages.

**END**
1. Test what was built (build + run + the phase's own checks); report results honestly, including failures.
2. Update `docs/ROADMAP.md` status markers (and the feature-gap table if it changed).
3. Add a `docs/PROGRESS.md` entry: date, phase, done, pending, known bugs/issues, what the next session should start with.
4. Update `docs/ARCHITECTURE.md` / `docs/DECISIONS.md` if needed.
5. Commit. Merge to `main` when the phase (or a stable slice of it) is done and tested, then `git push origin main`
   (HTTPS via Git Credential Manager; no passphrase needed).

**If the session is about to run out of context, do the END steps early.**
