[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [string]$OutputPath,
    [string]$Serial,
    [string]$SdkHome
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Common.ps1"

$adb = Find-NoopAdb -SdkHome $SdkHome
$emulator = Get-NoopEmulator -Adb $adb -Serial $Serial
$path = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputPath)
if ([IO.Path]::GetExtension($path) -ne '.png') {
    throw 'OutputPath must end in .png.'
}
[void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($path))

# Read native stdout as bytes on Windows PowerShell as well as PowerShell 7.
$startInfo = New-Object System.Diagnostics.ProcessStartInfo
$startInfo.FileName = $adb
$startInfo.Arguments = "-s $emulator exec-out screencap -p"
$startInfo.UseShellExecute = $false
$startInfo.RedirectStandardOutput = $true

$output = [IO.File]::Open($path, 'CreateNew', 'ReadWrite')
$captureSucceeded = $false
try {
    $process = [Diagnostics.Process]::Start($startInfo)
    try {
        $process.StandardOutput.BaseStream.CopyTo($output)
        $process.WaitForExit()
        if ($process.ExitCode -ne 0) {
            throw "Screenshot capture on $emulator failed with exit code $($process.ExitCode)."
        }
    } finally {
        $process.Dispose()
    }
    $output.Position = 0
    $pngSignature = [byte[]]::new(8)
    $bytesRead = $output.Read($pngSignature, 0, $pngSignature.Length)
    if ($bytesRead -ne 8 -or [BitConverter]::ToString($pngSignature) -ne '89-50-4E-47-0D-0A-1A-0A') {
        throw "Screenshot capture on $emulator returned invalid PNG data."
    }
    $captureSucceeded = $true
} finally {
    $output.Dispose()
    if (-not $captureSucceeded) {
        Remove-Item -LiteralPath $path
    }
}
Write-Output $path
