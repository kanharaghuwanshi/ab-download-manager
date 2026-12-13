# Release checklist (MyIDM, Windows)

Our build is **MyIDM** (D-037): own name, install folder, data folder `%USERPROFILE%\.myidm`, own auto-updater (D-047).
A release = the NSIS installer + the portable zip, both with the unpacked browser extension inside.

## 1. Before building
- [ ] On `main`, clean tree, the phase merged; `git log --oneline -5` looks right.
- [ ] Engine tests green: `.\gradlew.bat :downloader:core:desktopTest` (check that torrent/HLS tests ran, not skipped).
- [ ] Phone page tests: `.\gradlew.bat :integration:remote:test`.
- [ ] Extension repo on `main`, built: `npm ci; npm run build:chrome` in `ab-download-manager-browser-integration`
      (the release build copies `dist/chrome`; another folder: `-Pmyidm.extensionDir=<path to dist/chrome>`).

## 2. Version
The version comes from git (`build.gradle.kts`, git-version plugin): a checked-out tag `vX.Y.Z[-pre]` gives `X.Y.Z[-pre]`,
a branch gives `1.0.0-<branch>-snapshot`. Upstream's tags (`v1.11.3`, …) are fetched too, so our tags use a pre-release
suffix: **`v<upstream base>-myidm.<n>`**, e.g. `v1.11.3-myidm.1`. The Windows file version only has `X.Y.Z`.
- [ ] `git tag v1.11.3-myidm.N` (local), `git checkout v1.11.3-myidm.N` for the build, back to `main` afterwards.
- [ ] Pushing the tag (`git push origin v1.11.3-myidm.N`) only when the release is published.

## 3. Build
```powershell
$env:JAVA_HOME="C:\Program Files\Java\jdk-25.0.4.1"
$env:SKIP_ANDROID_BUILD="true"; .\gradlew.bat createReleaseFolderForCi
```
Output in `build\ci-release\binaries`: `MyIDM_<version>_windows_x64.exe` (installer), `MyIDM_<version>_windows_x64.zip`
(portable), each with a `.md5`. The log must say `MyIDM: browser extension copied to ...`.
- [ ] The zip contains `MyIDM.exe`, `MyIDMCli.exe`, `MyIDMNativeMessagingHost.exe`, `extension\chrome\manifest.json`,
      `extension\README.txt`.

### Android APK (built by the same command unless `SKIP_ANDROID_BUILD=true`)
Needs the Android SDK (`local.properties`: `sdk.dir=C:/Users/Admin/Android/Sdk`) and the signing values in the environment:
```bash
export ANDROID_HOME="C:/Users/Admin/Android/Sdk"   # the signing task needs it, local.properties is not enough
set -a; . <(grep -E '^ABDM_' ~/.myidm-signing/signing.properties | tr -d ''); set +a
./gradlew.bat createReleaseFolderForCi
```
Output: `MyIDM_<version>_android_universal.apk`. Check: `apksigner verify --print-certs <apk>` shows `CN=MyIDM` with the
fingerprint from D-039, and `aapt2 dump badging <apk>` shows `com.myidm.android`. Never commit or print `signing.properties`.

### Extension zip
In the extension repo: `npm run build:chrome; npm run package:zips` → `dist/packages/*-chrome.zip` (release asset) and
`*-store.zip` (for store uploads, see `store/STORE-LISTING.md`).

## 4. Test the installer (short)
- [ ] **Run the installer from Explorer** (double-click, or `explorer.exe "<installer path>"`). Started from a shell inside the
      Claude app it is redirected into the app's MSIX folder (`%LOCALAPPDATA%\Packages\Claude_*\LocalCache\Local\MyIDM`).
      SmartScreen warns once (not signed).
- [ ] Close any running MyIDM / AB (`Get-Process MyIDM, ABDownloadManager -ErrorAction SilentlyContinue`).
- [ ] Back up `%USERPROFILE%\.myidm` (and `.abdm`).
- [ ] Install over the previous version: the old version's files are replaced, the downloads list and settings stay.
- [ ] First install on a PC with only `.abdm`: `.myidm` is created with the old list (`.myidm\system\migrated-from-abdm.txt`).
- [ ] `curl.exe -X POST http://127.0.0.1:15151/ping` → `pong`; About shows "MyIDM", the version, "Based on AB Download Manager";
      Help > Check for update opens the Updates window.
- [ ] Native messaging: `HKCU\Software\Google\Chrome\NativeMessagingHosts\com.abdownloadmanager` points to
      `.myidm\config\native_messaging\chrome\com.abdownloadmanager.json`, whose `path` is the installed `MyIDMNativeMessagingHost.exe`.
- [ ] Extension: Start menu > MyIDM > Browser Extension Folder; load `chrome` unpacked (or reload it); one real browser download
      goes to MyIDM and its hash matches. Automatic: in the extension repo's `e2e`,
      `node nm-check.mjs --browser chrome --extension "$env:LOCALAPPDATA\MyIDM\extension\chrome"` and
      `node real-e2e.mjs --browser chrome --extension "$env:LOCALAPPDATA\MyIDM\extension\chrome" --url <file> --sha256 <hex>`.
- [ ] One real download through `/add` or the add dialog completes (hash checked).
- [ ] Uninstall (keep user data): install folder, Start menu, desktop shortcut and uninstall entry gone, `.myidm` kept.

## 5. Publish (only when the user says so)
- [ ] Push `main` and the tag of this repo (and the extension repo's `main`). Pushing and publishing are outward actions: ask first.
- [ ] Releases live in the separate public repo **`kanharaghuwanshi/myidm`** (local clone `MyIDM\myidm`, D-038), with `gh`
      (`C:\Program Files\GitHub CLI\gh.exe`, logged in through the browser):
      `.\scripts\myidm\release.ps1 -Version X.Y.Z-myidm.N -Notes notes.md -Extra <extension zip>` checks the files and makes
      `SHA256SUMS.txt` and the signed `update.json`; look at it, then run it again with `-Publish`. It uploads to a draft and makes it
      public at the end. **Every release needs `update.json`**, and "latest" must be a Windows release: installed apps read
      `releases/latest/download/update.json` once a day. The notes (Markdown) are shown in the app.
- [ ] Never change a published installer: its hash is signed. Publish a new version instead. A bad release: mark the previous one as
      latest (`gh release edit <tag> --latest`); apps that already updated stay, the others are not offered it.
- [ ] Back up `%USERPROFILE%\.myidm-signing` offline. Without `update-ed25519.key` installed apps can't be updated any more.
- [ ] Website: update `myidm/site/release.json` (version, file names, sizes, SHA-256), add the release to
      `site/pages/changelog.html`, run `python site/build.py` (all download links point
      to the release by version), commit and push `myidm` `main`: Vercel project `myidm` (team `kanha-030c`, Git-connected, root
      `website`, Vercel Authentication off) deploys it to https://myidm.vercel.app by itself.
- [ ] Add a `docs/PROGRESS.md` entry with the version and what was tested.

## Notes
- MyIDM and an official AB can't run at the same time (port 15151, same native messaging host name; the last one started owns the
  browser). They install side by side.
- The installer runs per user (no admin), into `%LOCALAPPDATA%\MyIDM`. "Remove User Data" in the uninstaller deletes `.myidm`.
- Not signed: Windows SmartScreen may warn on the first run of the installer ("More info" > "Run anyway").
