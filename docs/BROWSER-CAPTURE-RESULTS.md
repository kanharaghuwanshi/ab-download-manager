# Browser capture results (Phase 3)

Measured on 2026-12-01 with `ab-download-manager-browser-integration/e2e` (see its README): Chrome 159.0.8154.34
and Edge 158.0.4370.45 on Windows 11, throwaway profiles, extension loaded from `dist/chrome`, local test page
with 19 download cases, mock app on 127.0.0.1:15151.

Verdicts: **OK** = sent to the app and the browser kept no copy · **BROWSER (expected)** = POST/blob/data, which
the app cannot fetch, stay in the browser · **MISSED** = browser downloaded it, app never got it ·
**LOST** = nobody downloaded it · **FALLBACK OK** = app down/refused and the browser downloaded it itself ·
**OPENED IN TAB** = app down and the browser showed the file (video) in the tab.

> **Correction (2026-12-02):** the `large-mp4` row below was reported as OK, but the tab also opened the video
> (double traffic): really 15 OK + 1 double. Addressed in Phase 4, see `docs/PROGRESS.md`.

## Summary

| Run | Before Phase 3 (upstream extension) | After Phase 3 |
|---|---|---|
| App accepts (Chrome) | 12 OK, 2 MISSED (`.xyz`, no-name octet-stream), 2 browser (POST, data) — 17 cases then | 16 OK, 3 browser (POST, blob, data) — 19 cases |
| App accepts (Edge) | same as Chrome | 16 OK, 3 browser |
| App **refuses** /add (Chrome) | every captured case **LOST** (file vanished) | 18 FALLBACK OK, 1 OPENED IN TAB |
| App **not running** (Chrome) | every captured case **LOST** | 18 FALLBACK OK, 1 OPENED IN TAB |
| No extension (control) | 15 MISSED, 3 browser, 1 LOST (mp4 plays in tab) | — |

No case left a partial `.crdownload` file behind after the extension took over.

Real end-to-end (packaged app + extension + real internet files, silent add/start):

| Browser | File | Size | Result |
|---|---|---|---|
| Chrome | Debian `netboot/mini.iso` (deb.debian.org) | 64 MB | Completed in 32 s, SHA-256 = official, browser copy cancelled |
| Edge | Debian 13.8 netinst ISO (cdimage.debian.org, 302 to a mirror) | 758 MB | Completed in 486 s, SHA-256 = official, browser copy cancelled |

Native messaging (packaged app registered, extension id `aodbldaikfcepegiaknmifjeflkemjbo`): ping succeeds from
Chrome and Edge.

## Details after Phase 3 (app accepts)

### chrome

| Case | What | Verdict | Sent to app | Browser's own download | Headers ok | Leftover tabs | Files left by browser |
|---|---|---|---|---|---|---|---|
| plain | Plain link to .zip | OK | yes | canceled | - | 0 | - |
| redirect | Link that 302-redirects to the file | OK | yes | canceled | - | 0 | - |
| disposition | No extension in URL, name from Content-Disposition | OK | yes | canceled | - | 0 | - |
| a-download | <a download> attribute | OK | yes | canceled | - | 0 | - |
| js-location | JS sets location.href | OK | yes | canceled | - | 0 | - |
| js-click | JS creates <a download> and clicks it | OK | yes | canceled | - | 0 | - |
| new-tab | target=_blank link (new tab) | OK | yes | canceled | - | 0 | - |
| iframe | Download started inside an iframe | OK | yes | canceled | - | 0 | - |
| post-form | POST form that returns an attachment | BROWSER (expected) | no | completed | - | 0 | post.zip |
| blob | blob: URL (generated in page) | BROWSER (expected) | no | completed | - | 0 | blob.zip |
| data | data: URL | BROWSER (expected) | no | completed | - | 0 | data.zip |
| cookie | Cookie-protected file (needs session cookie) | OK | yes | canceled | yes | 0 | - |
| referer | Referer-protected file | OK | yes | canceled | yes | 0 | - |
| unregistered | Unregistered extension (.xyz) | OK | yes | canceled | - | 0 | - |
| octet-noext | application/octet-stream, no name anywhere | OK | yes | canceled | - | 0 | - |
| cross-origin | Cross-origin link (localhost vs 127.0.0.1) | OK | yes | canceled | - | 0 | - |
| tiny | Tiny file (1 KB) that finishes instantly | OK | yes | canceled | - | 0 | - |
| cross-redirect | Redirect to another origin (like GitHub -> CDN) | OK | yes | canceled | - | 0 | - |
| large-mp4 | Video file link (.mp4) | OK | yes | none | - | 0 | - |

### edge

| Case | What | Verdict | Sent to app | Browser's own download | Headers ok | Leftover tabs | Files left by browser |
|---|---|---|---|---|---|---|---|
| plain | Plain link to .zip | OK | yes | canceled | - | 0 | - |
| redirect | Link that 302-redirects to the file | OK | yes | canceled | - | 0 | - |
| disposition | No extension in URL, name from Content-Disposition | OK | yes | canceled | - | 0 | - |
| a-download | <a download> attribute | OK | yes | canceled | - | 0 | - |
| js-location | JS sets location.href | OK | yes | canceled | - | 0 | - |
| js-click | JS creates <a download> and clicks it | OK | yes | canceled | - | 0 | - |
| new-tab | target=_blank link (new tab) | OK | yes | canceled | - | 0 | - |
| iframe | Download started inside an iframe | OK | yes | canceled | - | 0 | - |
| post-form | POST form that returns an attachment | BROWSER (expected) | no | completed | - | 0 | post.zip |
| blob | blob: URL (generated in page) | BROWSER (expected) | no | completed | - | 0 | blob.zip |
| data | data: URL | BROWSER (expected) | no | completed | - | 0 | data.zip |
| cookie | Cookie-protected file (needs session cookie) | OK | yes | canceled | yes | 0 | - |
| referer | Referer-protected file | OK | yes | canceled | yes | 0 | - |
| unregistered | Unregistered extension (.xyz) | OK | yes | canceled | - | 0 | - |
| octet-noext | application/octet-stream, no name anywhere | OK | yes | canceled | - | 0 | - |
| cross-origin | Cross-origin link (localhost vs 127.0.0.1) | OK | yes | canceled | - | 0 | - |
| tiny | Tiny file (1 KB) that finishes instantly | OK | yes | canceled | - | 0 | - |
| cross-redirect | Redirect to another origin (like GitHub -> CDN) | OK | yes | canceled | - | 0 | - |
| large-mp4 | Video file link (.mp4) | OK | yes | none | - | 0 | - |

## Details after Phase 3 (app not running, Chrome)

| Case | What | Verdict | Sent to app | Browser's own download | Headers ok | Leftover tabs | Files left by browser |
|---|---|---|---|---|---|---|---|
| plain | Plain link to .zip | FALLBACK OK | no | completed | - | 0 | plain.zip |
| redirect | Link that 302-redirects to the file | FALLBACK OK | no | completed | - | 0 | redirected.zip |
| disposition | No extension in URL, name from Content-Disposition | FALLBACK OK | no | completed | - | 0 | report.pdf |
| a-download | <a download> attribute | FALLBACK OK | no | completed | - | 0 | attr.zip |
| js-location | JS sets location.href | FALLBACK OK | no | completed | - | 0 | jsloc.zip |
| js-click | JS creates <a download> and clicks it | FALLBACK OK | no | completed | - | 0 | jsclick.zip |
| new-tab | target=_blank link (new tab) | FALLBACK OK | no | completed | - | 0 | newtab.zip |
| iframe | Download started inside an iframe | FALLBACK OK | no | completed | - | 0 | iframe.zip |
| post-form | POST form that returns an attachment | FALLBACK OK | no | completed | - | 0 | post.zip |
| blob | blob: URL (generated in page) | FALLBACK OK | no | completed | - | 0 | blob.zip |
| data | data: URL | FALLBACK OK | no | completed | - | 0 | data.zip |
| cookie | Cookie-protected file (needs session cookie) | FALLBACK OK | no | completed | - | 0 | cookie.zip |
| referer | Referer-protected file | FALLBACK OK | no | completed | - | 0 | ref.zip |
| unregistered | Unregistered extension (.xyz) | FALLBACK OK | no | completed | - | 0 | data.xyz |
| octet-noext | application/octet-stream, no name anywhere | FALLBACK OK | no | completed | - | 0 | 123456 |
| cross-origin | Cross-origin link (localhost vs 127.0.0.1) | FALLBACK OK | no | completed | - | 0 | cross.zip |
| tiny | Tiny file (1 KB) that finishes instantly | FALLBACK OK | no | completed | - | 0 | tiny.zip |
| cross-redirect | Redirect to another origin (like GitHub -> CDN) | FALLBACK OK | no | completed | - | 0 | cdn.zip |
| large-mp4 | Video file link (.mp4) | OPENED IN TAB | no | none | - | 0 | - |

## Phase 4 re-run (2026-12-02, Chrome 159 only, 20 cases, extension at `phase-4/hls-grabber`)

A slow 6 MB case and a "slow app" mode (answers after 2 s) were added. They showed two bugs of the Phase 3 version:
running downloads stayed **paused** when the app was down, and a slow app caused **two copies**. After the fixes:

| App | Result |
|---|---|
| accepts | 17 OK (mp4 no longer also opens in the tab), 3 stay in the browser (POST, blob, data) |
| accepts after 2 s | 2 OK, 15 OK where the small file had already completed in the browser and its copy was removed, 3 browser |
| refuses | 19 downloaded by the browser, 1 (mp4) opened in the tab |
| not running | 19 downloaded by the browser, 1 (mp4) opened in the tab |

Edge could not be started by automation in this session (it exits at once with code 0, also without the extension,
while the user's Edge runs in the background), so Edge is **not** re-tested.
