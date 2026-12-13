# MyIDM (D-047): installs an update that the app has already verified, and puts the old version back if it does not start.
# Started by UpdateInstallation.kt, or by Windows (RunOnce, -Recover) when the PC was shut down in the middle.
param(
    [int]$AppPid = 0,
    [string]$Installer = "",
    [Parameter(Mandatory = $true)][string]$InstallDir,
    [Parameter(Mandatory = $true)][string]$MainExe,
    [Parameter(Mandatory = $true)][string]$WorkDir,
    [Parameter(Mandatory = $true)][string]$Target,
    [int]$StartTimeoutSeconds = 120,
    [switch]$Recover
)
$ErrorActionPreference = "Stop"
$backup = Join-Path $WorkDir "backup"
$started = Join-Path $WorkDir "started.txt"
$log = Join-Path $WorkDir "helper.log"
$exe = Join-Path $InstallDir $MainExe
$runOnce = "HKCU:\Software\Microsoft\Windows\CurrentVersion\RunOnce"
$runOnceName = "MyIDMUpdateRecovery"

function Write-Log([string]$text) {
    Add-Content -LiteralPath $log -Value ("{0:yyyy-MM-dd HH:mm:ss} {1}" -f (Get-Date), $text) -Encoding UTF8
}
function Write-Result([string]$text) {
    Write-Log "FAILED: $text"
    [IO.File]::WriteAllText((Join-Path $WorkDir "result.txt"), $text)
}
function Stop-InstalledApp {
    $prefix = $InstallDir.TrimEnd("\") + "\"
    for ($i = 0; $i -lt 20; $i++) {
        $running = @(Get-Process | Where-Object { $_.Path -and $_.Path.StartsWith($prefix, "OrdinalIgnoreCase") })
        if ($running.Count -eq 0) { return }
        $running | Stop-Process -Force -ErrorAction SilentlyContinue
        Start-Sleep -Milliseconds 500
    }
}
# only the program itself; a portable data folder next to it is never touched
function Get-AppItems([string]$folder) {
    Get-ChildItem -LiteralPath $folder -Force | Where-Object {
        ($_.PSIsContainer -and $_.Name -in "app", "runtime", "extension") -or
        (-not $_.PSIsContainer -and $_.Extension -in ".exe", ".ico", ".dll")
    }
}
function Start-App {
    if (Test-Path -LiteralPath $exe) { Start-Process -FilePath $exe -WorkingDirectory $InstallDir }
}
function Clear-Recovery {
    Remove-ItemProperty -Path $runOnce -Name $runOnceName -ErrorAction SilentlyContinue
}
function Restore-OldVersion([string]$reason) {
    Write-Log "restoring the old version: $reason"
    for ($i = 1; $i -le 5; $i++) {
        try {
            Stop-InstalledApp
            New-Item -ItemType Directory -Force -Path $InstallDir | Out-Null
            Get-AppItems $InstallDir | ForEach-Object { Remove-Item -LiteralPath $_.FullName -Recurse -Force }
            Get-ChildItem -LiteralPath $backup -Force | ForEach-Object {
                Copy-Item -LiteralPath $_.FullName -Destination $InstallDir -Recurse -Force
            }
            Write-Result "$reason The previous version was restored."
            Clear-Recovery
            Remove-Item -LiteralPath $backup -Recurse -Force -ErrorAction SilentlyContinue
            Start-App
            return
        } catch {
            Write-Log "restore attempt $i failed: $_"
            Start-Sleep -Seconds 2
        }
    }
    # the copy and the RunOnce entry stay, the next sign-in tries again
    Write-Result "$reason The old version could not be restored completely. Install MyIDM again; your downloads are kept."
}

Write-Log "start: target $Target, folder $InstallDir, recover $Recover"
if ($Recover) {
    if ((Test-Path -LiteralPath $started) -and ([IO.File]::ReadAllText($started).Trim() -eq $Target)) {
        Remove-Item -LiteralPath $backup -Recurse -Force -ErrorAction SilentlyContinue
    } elseif (Test-Path -LiteralPath $backup) {
        Restore-OldVersion "The installation was interrupted."
    }
    exit
}

try {
    $app = Get-Process -Id $AppPid -ErrorAction SilentlyContinue
    if ($app -and -not $app.WaitForExit(60000)) {
        Write-Result "MyIDM did not close in time."
        exit 1
    }
    Stop-InstalledApp
    if (Test-Path -LiteralPath $backup) { Remove-Item -LiteralPath $backup -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $backup | Out-Null
    Get-AppItems $InstallDir | ForEach-Object {
        Copy-Item -LiteralPath $_.FullName -Destination $backup -Recurse -Force
    }
    Write-Log "copy of the old version made"
} catch {
    # nothing was changed yet
    Write-Result "The old version could not be saved before the installation: $_"
    Start-App
    exit 1
}

try {
    if (-not (Test-Path $runOnce)) { New-Item -Path $runOnce -Force | Out-Null }
    $command = 'powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File "{0}" -Recover -InstallDir "{1}" -MainExe "{2}" -WorkDir "{3}" -Target "{4}"' -f `
        $PSCommandPath, $InstallDir, $MainExe, $WorkDir, $Target
    Set-ItemProperty -Path $runOnce -Name $runOnceName -Value $command
} catch { Write-Log "no RunOnce entry: $_" }

try {
    # /D must be last and without quotes (NSIS)
    $process = Start-Process -FilePath $Installer -ArgumentList "/S /D=$InstallDir" -PassThru
    $null = $process.Handle # keeps ExitCode readable
    if (-not $process.WaitForExit(300000)) {
        $process.Kill()
        throw "The installer did not finish."
    }
    Write-Log "installer exit code $($process.ExitCode)"
    if ($process.ExitCode -ne 0) { throw "The installer failed (code $($process.ExitCode))." }
    if (-not (Test-Path -LiteralPath $exe)) { throw "The installer did not write the app." }
    # the silent installer starts the app; an exit code says nothing, only a running new version counts
    $deadline = (Get-Date).AddSeconds($StartTimeoutSeconds)
    while ($true) {
        if ((Test-Path -LiteralPath $started) -and ([IO.File]::ReadAllText($started).Trim() -eq $Target)) { break }
        if ((Get-Date) -gt $deadline) { throw "The new version did not start." }
        Start-Sleep -Milliseconds 500
    }
} catch {
    Restore-OldVersion $_.Exception.Message
    exit 1
}
Clear-Recovery
Remove-Item -LiteralPath $backup -Recurse -Force -ErrorAction SilentlyContinue
Remove-Item -LiteralPath $Installer -Force -ErrorAction SilentlyContinue
Write-Log "updated to $Target"
