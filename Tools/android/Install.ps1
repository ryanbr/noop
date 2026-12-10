[CmdletBinding()]
param(
    [ValidateSet('Full', 'Demo')]
    [string]$Flavor = 'Demo',
    [string]$Serial,
    [string]$SdkHome
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Common.ps1"

$variant = $Flavor.ToLowerInvariant()
$apk = Join-Path $script:AndroidProject "app/build/outputs/apk/$variant/debug/app-$variant-debug.apk"
if (-not (Test-Path -LiteralPath $apk -PathType Leaf)) {
    throw "APK missing at '$apk'. Run Build.ps1 -Flavor $Flavor first."
}
$adb = Find-NoopAdb -SdkHome $SdkHome
$emulator = Get-NoopEmulator -Adb $adb -Serial $Serial
& $adb -s $emulator install -r $apk
if ($LASTEXITCODE -ne 0) {
    throw "APK installation on $emulator failed with exit code $LASTEXITCODE."
}
