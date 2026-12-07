param(
    [Parameter(Mandatory = $true)][string]$DistDir,
    [Parameter(Mandatory = $true)][string]$OutExe,
    [string]$Version = "1.3.0",
    [string]$IconPath = ""
)

$ErrorActionPreference = "Stop"

$InstallerRoot = $PSScriptRoot
$SrcDir = Join-Path $InstallerRoot "src"
$SetupSrc = Join-Path $SrcDir "SetupMain.cs"
$UninstallSrc = Join-Path $SrcDir "UninstallMain.cs"

$FrameworkDir = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319"
$CscExe = Join-Path $FrameworkDir "csc.exe"
if (-not (Test-Path $CscExe)) {
    throw "csc.exe not found at $CscExe"
}

$distFull = (Resolve-Path $DistDir).Path
$distExe = Join-Path $distFull "SyncLyric.exe"
if (-not (Test-Path $distExe)) {
    throw "SyncLyric distributable not found at $distExe"
}

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$tempWork = Join-Path $env:TEMP ("synclyric_setup_build_" + [Guid]::NewGuid().ToString("N"))
$stagingDir = Join-Path $tempWork "staging"
$payloadZip = Join-Path $tempWork "SyncLyricPayload.zip"
$metaCs = Join-Path $tempWork "SetupMetadata.g.cs"

New-Item -ItemType Directory -Path $stagingDir -Force | Out-Null

try {
    Write-Output "Copying distributable from $distFull..."
    & robocopy $distFull $stagingDir /E /R:2 /W:1 /NFL /NDL /NJH /NJS /NP | Out-Null
    $robocopyExit = $LASTEXITCODE
    $global:LASTEXITCODE = 0
    if ($robocopyExit -ge 8) {
        throw "robocopy failed with exit code $robocopyExit"
    }

    $uninstallerExe = Join-Path $stagingDir "Uninstall-SyncLyric.exe"
    $uninstallArgs = New-Object System.Collections.Generic.List[string]
    $uninstallArgs.Add("/nologo")
    $uninstallArgs.Add("/optimize+")
    $uninstallArgs.Add("/codepage:65001")
    $uninstallArgs.Add("/utf8output")
    $uninstallArgs.Add("/target:winexe")
    $uninstallArgs.Add("/platform:x64")
    $uninstallArgs.Add("/out:$uninstallerExe")
    if (-not [string]::IsNullOrWhiteSpace($IconPath) -and (Test-Path $IconPath)) {
        $uninstallArgs.Add("/win32icon:$IconPath")
    }
    $uninstallArgs.Add("/r:$(Join-Path $FrameworkDir 'System.dll')")
    $uninstallArgs.Add("/r:$(Join-Path $FrameworkDir 'System.Drawing.dll')")
    $uninstallArgs.Add("/r:$(Join-Path $FrameworkDir 'System.Windows.Forms.dll')")
    $uninstallArgs.Add($UninstallSrc)

    Write-Output "Compiling Uninstall-SyncLyric.exe..."
    & $CscExe @uninstallArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to compile Uninstall-SyncLyric.exe (exit $LASTEXITCODE)"
    }

    Write-Output "Compressing payload archive..."
    [System.IO.Compression.ZipFile]::CreateFromDirectory(
        $stagingDir,
        $payloadZip,
        [System.IO.Compression.CompressionLevel]::Optimal,
        $false
    )

    $escapedVersion = $Version.Replace("\", "\\").Replace('"', '\"')
    $metaContent = @"
namespace SyncLyric.Setup
{
    internal static class SetupMetadata
    {
        public const string Version = "$escapedVersion";
    }
}
"@
    Set-Content -Path $metaCs -Value $metaContent -Encoding UTF8

    $outParent = Split-Path -Path $OutExe -Parent
    if (-not (Test-Path $outParent)) {
        New-Item -ItemType Directory -Path $outParent -Force | Out-Null
    }
    if (Test-Path $OutExe) {
        Remove-Item -Path $OutExe -Force
    }

    $setupArgs = New-Object System.Collections.Generic.List[string]
    $setupArgs.Add("/nologo")
    $setupArgs.Add("/optimize+")
    $setupArgs.Add("/codepage:65001")
    $setupArgs.Add("/utf8output")
    $setupArgs.Add("/target:winexe")
    $setupArgs.Add("/platform:x64")
    $setupArgs.Add("/out:$OutExe")
    if (-not [string]::IsNullOrWhiteSpace($IconPath) -and (Test-Path $IconPath)) {
        $setupArgs.Add("/win32icon:$IconPath")
    }
    $setupArgs.Add("/resource:$payloadZip,SyncLyricPayload.zip")
    $setupArgs.Add("/r:$(Join-Path $FrameworkDir 'System.dll')")
    $setupArgs.Add("/r:$(Join-Path $FrameworkDir 'System.Core.dll')")
    $setupArgs.Add("/r:$(Join-Path $FrameworkDir 'System.Drawing.dll')")
    $setupArgs.Add("/r:$(Join-Path $FrameworkDir 'System.Windows.Forms.dll')")
    $setupArgs.Add("/r:$(Join-Path $FrameworkDir 'System.IO.Compression.dll')")
    $setupArgs.Add("/r:$(Join-Path $FrameworkDir 'System.IO.Compression.FileSystem.dll')")
    $setupArgs.Add($SetupSrc)
    $setupArgs.Add($metaCs)

    Write-Output "Building standalone installer $OutExe..."
    & $CscExe @setupArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to compile setup exe (exit $LASTEXITCODE)"
    }

    $sizeMb = [math]::Round((Get-Item $OutExe).Length / 1MB, 1)
    Write-Output "Built installer: $OutExe ($sizeMb MB)"
} finally {
    if (Test-Path $tempWork) {
        Remove-Item -Path $tempWork -Recurse -Force -ErrorAction SilentlyContinue
    }
}
