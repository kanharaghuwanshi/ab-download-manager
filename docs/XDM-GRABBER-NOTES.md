# XDM video grabber — how it works (idea notes only)

> **Licence rule:** XDM is GPL-3.0; this repo is Apache-2.0. These notes describe *ideas and behaviour* in our
> own words. No XDM code, comments or file structure may be copied into AB or the extension. When building
> Phase 4, design from these notes and from the public specs (RFC 8216 for HLS, ISO/IEC 23009-1 for DASH),
> not by reading XDM files side by side.

Source read: `MyIDM/xdm-reference` (master, Kotlin rewrite, extension v3.6). Relevant parts:

| Area | XDM location (for orientation only) |
|---|---|
| Browser side | `browser-extension/chrome-extension/` (`request-watcher.js`, `hls-hook.js`, `hls-relay.js`, `app.js`, `connector.js`) |
| Capture logic (app) | `xdm-capture/` (`CaptureHandler`, `MediaFilter`, `VideoHelper`, `SplitTrackDetector`, `SubtitleDetector`, `StreamChoices`, `StreamSize`, `CapturedVideoTracker`, `BatchVideoGrouper`) |
| Manifest parsing | `xdm-core/.../streaming/manifest/hls/HlsParser`, `.../dash/MpdParser`, `RepresentationParser`, `TemplateParser` |
| Downloading | `xdm-core/.../streaming/downloader/` (`StreamingDownloaderTask`, `hls/HlsDownloaderTask`, `hls/HlsKeyStore`, `dash/DashDownloaderTask`, `PlaylistFolder`) |
| Merging | `xdm-core/.../media/muxer/` (`TransmuxingMuxer` pure-Kotlin TS/fMP4/WebM → MP4/MKV, `TsMerge`, `TrackMerge`; legacy `FFmpegMuxer`) |
| Link refresh | `xdm-manager/.../LinkRefresher` |

## 1. Pipeline overview

```
page plays video
  └─ browser fetches manifest / media / segments
       ├─ webRequest listeners in extension see URL + request headers + response headers (never the body)
       ├─ page-world hook copies HLS playlist *text* the player received (fetch/XHR) → relayed to background
       └─ extension posts a "/media" message to the app (127.0.0.1) for every response that looks like media
app: filter → classify (subtitle | split-track | DASH | HLS | plain file) → fetch/parse manifest
  → build "choices" (format × audio, size estimate) → tracker keeps a per-tab video list
user picks a video (popup or app list) → download task (HLS / DASH / HTTP)
  → segments downloaded in parallel with retry → decrypt (AES-128) → mux into one file (or fallback)
```

## 2. Browser side

**Two listeners, one cache.** `onSendHeaders` stores every request (keyed by requestId, carrying the original
URL across redirects). `onHeadersReceived` pairs it with the response. A response is sent to the app as
*media* only if: method GET, status 2xx, host not blocked, and either the path ends with a configured media
extension (mp4, m3u8, mpd, webm, m4a, ts…), matches a configured URL regex, or the Content-Type contains one
of `audio/`, `video/`, `mpeg`, `dash`. The app pushes these lists to the extension on connect (`/sync`), so
detection rules live in the app, not hard-coded in the extension.

**Download takeover** uses `chrome.downloads.onDeterminingFilename`, not `onCreated`. That event fires after
Chrome has decided the final filename but before the file is written; the extension looks up the cached
request for that URL (headers, cookies, referer), decides by extension/size, then cancels + erases the browser
download and posts `/download` to the app. A short-lived (60 s, max 200) "observed downloads" cache makes the
match reliable even for `<a download>` and script-started downloads (resource type `other`).

**Playlist body capture.** Some CDNs sign a manifest URL for one request, so re-fetching it from the app fails
(403) and the app never sees the variants. XDM injects a script in the page's own JS world at
`document_start` that wraps `fetch` (reads a *clone* of the response) and `XMLHttpRequest` (reads text after
`load`). Only 2xx responses that look like HLS (`.m3u8` in path or `mpegurl` type) and whose text starts with
`#EXTM3U`, capped at 256 KB, are passed via a DOM CustomEvent to a content script, then to the background. The
background holds the HLS response up to ~1.5 s waiting for its text, then sends both together. Requests from
Web Workers are not visible; then the app fetches the playlist itself.

**Header hygiene.** Before replaying a request the app drops headers that would break or confuse it:
`Host`, `Range`, `Cookie` (sent separately), `Accept-Encoding`, `Content-*`, `Connection`, `TE`, `Upgrade`,
`Expect`, and every `If-*` (would cause 304) and `Proxy-*` header. Cookies are passed separately and never logged.

**Per-tab lifecycle.** Tab navigation to a different document clears that tab's video list; tab title updates
rename captured videos after the page title. Badge on the toolbar icon shows the count per tab.

**Policy.** XDM refuses to capture anything from YouTube (blocked-sites list). It has no DRM handling: encrypted
EME streams simply fail.

## 3. App-side classification (`processMediaMessage` idea)

Order matters:

1. **Subtitle** (`text/vtt`, `srt`, `ttml`, `dfxp` types or extensions) → separate subtitle entry, attached to
   the tab's videos later; content is checked to be a real subtitle, not an HLS subtitle segment.
2. **Split tracks** — sites like Facebook/Instagram/bilibili stream one video-only and one audio-only fMP4 file
   with byte-range requests and no manifest. Site rules recognise the CDN URL pattern; the first request for a
   file claims it, later range requests are dropped. Each file's head is probed once (parse `moov`/`sidx` for
   track type, codec, resolution, duration, size). Best video + best audio per asset are offered as one DASH-like
   item; a better track found later replaces the entry.
3. **No Content-Type** → accept only if the extension is a known media extension and the size is above a
   minimum (unless a `<video>` element itself loaded it).
4. **DASH** (type contains `dash` or URL has `.mpd`) / **HLS** (type contains `mpegurl` or URL has `m3u8`) →
   de-duplicate ("manifest fetched moments ago for this tab") → parse on a background executor.
5. **Plain HTTP video/audio** → excluded if it looks like a fragment (`.m4s`, HDS), a tiny file, or the app's own
   port; otherwise listed as a normal file download.

## 4. HLS handling

- Distinguish master vs media playlist. Tags understood: `EXT-X-STREAM-INF`, `EXT-X-MEDIA` (audio/subtitle
  groups), `EXTINF`, `EXT-X-BYTERANGE`, `EXT-X-KEY`, `EXT-X-MAP`, `EXT-X-DISCONTINUITY(-SEQUENCE)`,
  `EXT-X-MEDIA-SEQUENCE`, `EXT-X-ENDLIST`, `EXT-X-PLAYLIST-TYPE`, `EXT-X-I-FRAMES-ONLY` (ignored).
- Relative URIs resolved against the playlist URL; if a segment is on the same origin and has no query, the
  playlist's query string (signature/token) is re-applied.
- **Master**: one entry per variant (resolution, bandwidth, codecs) paired with its audio group. Sizes are unknown
  until the variant playlists load; the player loads one or two variants right after the master, and those
  responses are used to fill in duration and size for every entry (estimate = bandwidth × duration, refined by
  real byte-ranges when present).
- **Byte-range single file**: if all segments are ranges of one file, it is offered as a plain HTTP download
  (multi-connection, resumable) instead of a segment job — no muxing needed.
- **AES-128**: key fetched once (refuse if the response is much larger than 16 bytes), stored in a separate
  owner-only `<id>.keys` file (not in the frequently rewritten state file), so a paused download can still decrypt
  after the key URL expires; deleted when all segments are decrypted. IV = explicit IV or media sequence number.
  SAMPLE-AES / EME DRM is not supported (and is out of scope for us).
- Live playlists (no `ENDLIST`) are treated as recordings with a refresh loop (separate "recording" feature).

## 5. DASH handling

- Secure XML parsing (no external entities). `xlink:href` remote Periods/AdaptationSets are fetched and inlined,
  with recursion depth limits; unresolved ones are dropped.
- Segment addressing supported: `SegmentBase` (single file + `sidx` / index range), `SegmentList`,
  `SegmentTemplate` with `$Number$` / `$Time$` / `$RepresentationID$` / `$Bandwidth$` and `%0Nd` padding,
  `SegmentTimeline` (`S@t,d,r`). Missing durations inferred from period/presentation duration.
- Hard caps on segment count and padding width so a hostile manifest can't exhaust memory.
- Every (video representation, audio representation) pair is produced; `StreamChoices` groups them into distinct
  formats ("1080p VP9"), each with its own list of audio tracks, best first. Subtitle representations are listed too.

## 6. Download & merge

- A streaming task = list of chunks (segments, plus init segments). Chunks are downloaded concurrently with a
  connection-slot limit, per-chunk retry, and progress per chunk; state is saved periodically for resume.
- An expired-link 403 on a link that worked before is reported as "link expired" (→ link refresh), otherwise as failure.
- Manifest text captured from the browser is used instead of a re-fetch when the link is single-use.
- **Assembly** order of preference:
  1. Pure-Kotlin **transmux** (TS, fMP4/CMAF, WebM/MKV, packed audio → progressive MP4 or MKV), video+audio merged.
  2. `TsMerge`: interleave two TS renditions into one TS without understanding codecs (PID remap, merged PMT).
  3. Fallback **playlist folder**: decrypted segments + generated local `.m3u8` playable in VLC/mpv/ffmpeg.
  Older versions used FFmpeg for this step; the new code no longer calls it.
- Subtitles saved next to the video (UTF-8 with BOM for Windows players).

## 7. Link refresh (for Phase 7)

When an HTTP download's link expires, XDM asks the *source link* (the URL the browser was redirected from, kept
with its cookies) for a fresh signed URL. Refresh only after progress was made since the last refresh and not more
often than a minimum interval, to avoid loops. Kept in memory only.

## 8. What AB already has vs. what to build (input to Phase 4)

| Capability | AB today | Plan |
|---|---|---|
| m3u8 detection in browser | URL pattern `*.m3u8` only | Add Content-Type (`mpegurl`) detection; add `.mpd` / `dash+xml` |
| Playlist body capture | No | Page-world fetch/XHR hook (our own implementation) for single-use manifests |
| Download takeover | `downloads.onCreated` + webRequest | Evaluate `onDeterminingFilename` (Phase 3) |
| HLS master playlists / quality pick | No (media playlist only) | Parse master in app, quality+audio dialog |
| fMP4 / `EXT-X-MAP` segments | No (`.ts` only) | Support init segment + fMP4 |
| AES-128 | No | Implement (not DRM). Keys in separate file. |
| Separate audio rendition | No | Download both, merge |
| DASH | No | New `DashDownloader` (SegmentBase/List/Template/Timeline) |
| Merge / remux | Raw TS concat | **FFmpeg** (free, external) for merge/remux — see DECISIONS.md D-006 |
| Split-track sites (FB/IG) | No | Later; yt-dlp (Phase 5) covers most of these sites |
| Subtitles | No | Detect & save alongside |
| YouTube | — | Not via grabber; via yt-dlp in Phase 5 |
| DRM (Widevine/FairPlay/PlayReady) | — | **Never.** Detect and show "DRM-protected, not supported". |
