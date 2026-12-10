$script:AndroidProject = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../../android')).ProviderPath

function Invoke-NoopGradle {
    param(
        [string[]]$GradleArguments,
        [string]$JdkHome = $env:JAVA_HOME,
        [switch]$AfterBranchSwitch
    )

    if (-not $JdkHome) {
        throw 'Set JAVA_HOME to a JDK 17 installation or pass -JdkHome.'
    }
    $jdk = (Resolve-Path -LiteralPath $JdkHome).ProviderPath
    $java = Join-Path $jdk 'bin/java.exe'
    if (-not (Test-Path -LiteralPath (Join-Path $jdk 'bin/javac.exe') -PathType Leaf)) {
        throw "Expected a JDK at '$jdk'."
    }
    $version = & $java --version
    if ($LASTEXITCODE -ne 0 -or ($version | Select-Object -First 1) -notmatch '^(openjdk|java) 17(?:[.\s+-]|$)') {
        throw "Expected JDK 17 at '$jdk'."
    }

    $arguments = @("-Dorg.gradle.java.home=$jdk") + $GradleArguments
    if ($AfterBranchSwitch) {
        $arguments += '--no-build-cache', '--rerun-tasks'
    }

    $previousJavaHome = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Process')
    Push-Location -LiteralPath $script:AndroidProject
    try {
        $env:JAVA_HOME = $jdk
        & .\gradlew.bat @arguments
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle failed with exit code $LASTEXITCODE."
        }
    } finally {
        [Environment]::SetEnvironmentVariable('JAVA_HOME', $previousJavaHome, 'Process')
        Pop-Location
    }
}

function Find-NoopAdb {
    param([string]$SdkHome)

    if ($SdkHome) {
        $adb = Join-Path $SdkHome 'platform-tools/adb.exe'
        return (Resolve-Path -LiteralPath $adb).ProviderPath
    }

    $defaultSdk = if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, $defaultSdk)) {
        if ($sdk) {
            $adb = Join-Path $sdk 'platform-tools/adb.exe'
            if (Test-Path -LiteralPath $adb -PathType Leaf) {
                return (Resolve-Path -LiteralPath $adb).ProviderPath
            }
        }
    }
    $adbOnPath = Get-Command adb.exe -CommandType Application -ErrorAction SilentlyContinue
    if ($adbOnPath) {
        return ($adbOnPath | Select-Object -First 1).Source
    }
    throw 'ADB was not found. Install SDK Platform-Tools and set ANDROID_HOME or pass -SdkHome.'
}

function Get-NoopEmulator {
    param(
        [string]$Adb,
        [string]$Serial,
        [switch]$RequireOnlyDevice
    )

    $devices = @(& $Adb devices)
    if ($LASTEXITCODE -ne 0) {
        throw "adb devices failed with exit code $LASTEXITCODE."
    }
    $online = @($devices | ForEach-Object {
        if ($_ -match '^([^\s]+)\s+device\s*$') { $Matches[1] }
    })
    if ($RequireOnlyDevice -and $online.Count -ne 1) {
        throw 'Connected Gradle tests require one online device. Leave only the validation emulator connected.'
    }
    $emulators = @($online | Where-Object { $_ -match '^emulator-\d+$' })
    if ($Serial) {
        $emulators = @($emulators | Where-Object { $_ -eq $Serial })
    }
    if ($emulators.Count -ne 1) {
        throw 'Start a local emulator. If several are online, select one with -Serial.'
    }
    return $emulators[0]
}
