param(
    [string]$InstallDir = "D:\SyncLyric",
    [switch]$Build,
    [switch]$Launch,
    [string]$JavaHome = ""
)

$ErrorActionPreference = "Stop"

function Set-AppShortcut {
    param(
        [Parameter(Mandatory = $true)][object]$Shell,
        [Parameter(Mandatory = $true)][string]$ShortcutPath,
        [Parameter(Mandatory = $true)][string]$TargetPath,
        [Parameter(Mandatory = $true)][string]$WorkingDirectory,
        [Parameter(Mandatory = $true)][string]$Description
    )

    $parentDir = Split-Path -Path $ShortcutPath -Parent
    if (-not (Test-Path $parentDir)) {
        New-Item -ItemType Directory -Path $parentDir -Force | Out-Null
    }

    $shortcut = $Shell.CreateShortcut($ShortcutPath)
    $shortcut.TargetPath = $TargetPath
    $shortcut.WorkingDirectory = $WorkingDirectory
    $shortcut.IconLocation = "$TargetPath,0"
    $shortcut.Description = $Description
    $shortcut.Save()
}

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$DistDir = Join-Path $RepoRoot "desktopApp\build\compose\binaries\main-release\app\SyncLyric"

$rawFullInstallDir = [System.IO.Path]::GetFullPath($InstallDir)
$InstallDirPath = $rawFullInstallDir.TrimEnd('\', '/')
$driveRootPath = [System.IO.Path]::GetPathRoot($rawFullInstallDir).TrimEnd('\', '/')
$normalizedRepoRoot = [System.IO.Path]::GetFullPath($RepoRoot).TrimEnd('\', '/')
$DistDirPath = [System.IO.Path]::GetFullPath($DistDir).TrimEnd('\', '/')

if (
    [string]::IsNullOrWhiteSpace($InstallDirPath) -or
    ($InstallDirPath -ieq $driveRootPath) -or
    ($InstallDirPath -ieq $normalizedRepoRoot) -or
    ($InstallDirPath -ieq $DistDirPath)
) {
    throw "Unsafe InstallDir '$InstallDir'. Refusing to mirror into drive root, repo root, or build output directory."
}

$distExe = Join-Path $DistDirPath "SyncLyric.exe"
if ($Build -or -not (Test-Path $distExe)) {
    if (-not [string]::IsNullOrWhiteSpace($JavaHome)) {
        $env:JAVA_HOME = $JavaHome
    } elseif ([string]::IsNullOrWhiteSpace($env:JAVA_HOME) -or ($env:JAVA_HOME -notmatch 'jdk-21')) {
        $jdk21 = Get-ChildItem -Path "D:\Program Files\Java" -Directory -Filter "jdk-21*" -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending |
            Select-Object -First 1
        if ($null -ne $jdk21) {
            $env:JAVA_HOME = $jdk21.FullName
        }
    }

    Write-Output "Building ProGuard release distributable (JAVA_HOME=$env:JAVA_HOME)..."
    Push-Location $RepoRoot
    try {
        & (Join-Path $RepoRoot "gradlew.bat") ":desktopApp:createReleaseDistributable" "--no-daemon"
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle build failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
}

if (-not (Test-Path $distExe)) {
    throw "Release distributable not found at: $distExe"
}

$running = @(Get-Process -Name "SyncLyric", "win-ble-bridge" -ErrorAction SilentlyContinue)
if ($running.Count -gt 0) {
    Write-Output "Stopping running SyncLyric / win-ble-bridge process(es)..."
    $running | Stop-Process -Force
    Start-Sleep -Milliseconds 500
}

if (-not (Test-Path $InstallDirPath)) {
    New-Item -ItemType Directory -Path $InstallDirPath -Force | Out-Null
}

Write-Output "Syncing files to $InstallDirPath..."
& robocopy $DistDirPath $InstallDirPath /MIR /R:3 /W:1 /NFL /NDL /NJH /NJS /NP
$robocopyExit = $LASTEXITCODE
$global:LASTEXITCODE = 0
if ($robocopyExit -ge 8) {
    throw "robocopy failed with exit code $robocopyExit"
}

$exePath = Join-Path $InstallDirPath "SyncLyric.exe"
$wshShell = New-Object -ComObject WScript.Shell

$desktopShortcutPath = Join-Path ([Environment]::GetFolderPath("Desktop")) "SyncLyric.lnk"
Set-AppShortcut `
    -Shell $wshShell `
    -ShortcutPath $desktopShortcutPath `
    -TargetPath $exePath `
    -WorkingDirectory $InstallDirPath `
    -Description "SyncLyric Desktop"

$startMenuShortcutPath = Join-Path ([Environment]::GetFolderPath("Programs")) "SyncLyric\SyncLyric.lnk"
Set-AppShortcut `
    -Shell $wshShell `
    -ShortcutPath $startMenuShortcutPath `
    -TargetPath $exePath `
    -WorkingDirectory $InstallDirPath `
    -Description "SyncLyric Desktop"

$uninstallRegPath = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\SyncLyric"
if (-not (Test-Path $uninstallRegPath)) {
    New-Item -Path $uninstallRegPath -Force | Out-Null
}
Set-ItemProperty -Path $uninstallRegPath -Name "DisplayName" -Value "SyncLyric"
Set-ItemProperty -Path $uninstallRegPath -Name "Publisher" -Value "SyncLyric"
Set-ItemProperty -Path $uninstallRegPath -Name "InstallLocation" -Value $InstallDirPath
Set-ItemProperty -Path $uninstallRegPath -Name "DisplayIcon" -Value $exePath
Set-ItemProperty -Path $uninstallRegPath -Name "NoModify" -Value 1 -Type DWord
Set-ItemProperty -Path $uninstallRegPath -Name "NoRepair" -Value 1 -Type DWord

if ($Launch) {
    Start-Process -FilePath $exePath -WorkingDirectory $InstallDirPath
}

Write-Output "Installed SyncLyric to: $InstallDirPath"
Write-Output "Executable: $exePath"
Write-Output "Desktop shortcut: $desktopShortcutPath"
Write-Output "Start Menu shortcut: $startMenuShortcutPath"
exit 0
