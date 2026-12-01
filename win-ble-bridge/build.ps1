param(
    [string]$Configuration = "Release"
)

$ErrorActionPreference = "Stop"

$BridgeRoot = $PSScriptRoot
$SrcDir = Join-Path $BridgeRoot "src"
$BinDir = Join-Path $BridgeRoot "bin"
$OutExe = Join-Path $BinDir "win-ble-bridge.exe"

$FrameworkDir = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319"
$CscExe = Join-Path $FrameworkDir "csc.exe"
$WinMetadataDir = "C:\Windows\System32\WinMetadata"

if (-not (Test-Path $CscExe)) {
    throw "csc.exe not found at $CscExe"
}

$winmds = @(
    (Join-Path $WinMetadataDir "Windows.Foundation.winmd"),
    (Join-Path $WinMetadataDir "Windows.Devices.winmd"),
    (Join-Path $WinMetadataDir "Windows.Storage.winmd")
)
foreach ($w in $winmds) {
    if (-not (Test-Path $w)) {
        throw "Required WinRT metadata file not found: $w"
    }
}

$refs = @(
    (Join-Path $FrameworkDir "System.Runtime.dll"),
    (Join-Path $FrameworkDir "System.Threading.Tasks.dll"),
    (Join-Path $FrameworkDir "System.Collections.dll"),
    (Join-Path $FrameworkDir "System.ObjectModel.dll"),
    (Join-Path $FrameworkDir "System.Runtime.InteropServices.WindowsRuntime.dll"),
    (Join-Path $FrameworkDir "System.Web.Extensions.dll")
)

if (-not (Test-Path $BinDir)) {
    New-Item -ItemType Directory -Path $BinDir -Force | Out-Null
}

$sources = Get-ChildItem -Path $SrcDir -Filter "*.cs" | Sort-Object Name | ForEach-Object { $_.FullName }
if (-not $sources -or $sources.Count -eq 0) {
    throw "No C# source files found under $SrcDir"
}

$cscArgs = New-Object System.Collections.Generic.List[string]
$cscArgs.Add("/nologo")
if ($Configuration -ieq "Debug") {
    $cscArgs.Add("/debug+")
} else {
    $cscArgs.Add("/optimize+")
}
$cscArgs.Add("/target:exe")
$cscArgs.Add("/platform:x64")
$cscArgs.Add("/utf8output")
$cscArgs.Add("/out:$OutExe")
foreach ($r in $refs) {
    $cscArgs.Add("/r:$r")
}
foreach ($w in $winmds) {
    $cscArgs.Add("/r:$w")
}
foreach ($s in $sources) {
    $cscArgs.Add($s)
}

Write-Output "Compiling win-ble-bridge.exe ($Configuration)..."
& $CscExe @cscArgs
if ($LASTEXITCODE -ne 0) {
    throw "csc.exe failed with exit code $LASTEXITCODE"
}

$sizeKb = [math]::Round((Get-Item $OutExe).Length / 1024.0, 1)
Write-Output "Built: $OutExe ($sizeKb KB)"
exit 0
