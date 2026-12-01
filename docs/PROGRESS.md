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
