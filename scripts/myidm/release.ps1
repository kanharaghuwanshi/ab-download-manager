# MyIDM (D-047): checks the built files of a release, signs update.json and (only with -Publish) puts everything on GitHub.
#   .\scripts\myidm\release.ps1 -Version 1.11.3-myidm.6 -Notes notes.md [-Extra extension.zip] [-Publish]
# The release is created as a draft and made public after all files are uploaded, so the app never sees a half release.
param(
    [Parameter(Mandatory = $true)][ValidatePattern('^\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?$')][string]$Version,
    [Parameter(Mandatory = $true)][string]$Notes,
    [string[]]$Extra = @(),
    [string]$Binaries = "",
    [string]$Key = "$env:USERPROFILE\.myidm-signing\update-ed25519.key",
    [string]$Repo = "kanharaghuwanshi/myidm",
    [switch]$Publish
)
$ErrorActionPreference = "Stop"
function Assert-Exit([string]$what) { if ($LASTEXITCODE -ne 0) { throw "$what failed" } }

$java = if ($env:JAVA_HOME) { "$env:JAVA_HOME\bin\java.exe" } else { "java" }
$tool = "$PSScriptRoot\UpdateManifest.java"
# not as a default above: Windows PowerShell leaves $PSScriptRoot empty there when started with -File
if (-not $Binaries) { $Binaries = "$PSScriptRoot\..\..\build\ci-release\binaries" }
$Binaries = (Resolve-Path -LiteralPath $Binaries).Path
$Notes = (Resolve-Path -LiteralPath $Notes).Path
$tag = "v$Version"
$installer = "$Binaries\MyIDM_${Version}_windows_x64.exe"
$files = @($installer, "$Binaries\MyIDM_${Version}_windows_x64.zip")
$apk = "$Binaries\MyIDM_${Version}_android_universal.apk"
if (Test-Path -LiteralPath $apk) { $files += $apk } else { Write-Warning "No APK in this release" }
$files += $Extra | ForEach-Object { (Resolve-Path -LiteralPath $_).Path }
foreach ($file in $files) { if (-not (Test-Path -LiteralPath $file)) { throw "Missing: $file" } }

$sums = "$Binaries\SHA256SUMS.txt"
$lines = $files | ForEach-Object { "{0}  {1}" -f (Get-FileHash -LiteralPath $_ -Algorithm SHA256).Hash.ToLower(), (Split-Path $_ -Leaf) }
[IO.File]::WriteAllText($sums, ($lines -join "`n") + "`n")

$manifest = "$Binaries\update.json"
$page = "https://github.com/$Repo/releases"
& $java $tool sign $Key $Version (Get-Date -Format "yyyy-MM-dd") $Notes "$page/tag/$tag" "$page/download/$tag" $installer $manifest
Assert-Exit "Signing"
# with the public key the app was built with, not one derived from the private key
$source = Get-Content -Raw "$PSScriptRoot\..\..\desktop\app\src\main\kotlin\com\abdownloadmanager\desktop\update\Updates.kt"
$publicKey = [regex]::Match($source, 'PUBLIC_KEY = "([^"]+)"').Groups[1].Value
& $java $tool verify $publicKey $manifest | Out-Null
Assert-Exit "Checking update.json with the key of the app"
Write-Host "Ready: $($files.Count) files, SHA256SUMS.txt and a signed update.json in $Binaries"

if (-not $Publish) { Write-Host "Nothing was published (-Publish is missing)."; return }
gh release create $tag --repo $Repo --target main --title "MyIDM $Version" --notes-file $Notes --draft @files $sums $manifest
Assert-Exit "Creating the draft"
gh release edit $tag --repo $Repo --draft=false --latest
Assert-Exit "Publishing"
Write-Host "Published: $page/tag/$tag"
