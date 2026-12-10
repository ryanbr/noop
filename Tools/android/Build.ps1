[CmdletBinding()]
param(
    [ValidateSet('Full', 'Demo', 'Both')]
    [string]$Flavor = 'Full',
    [string]$JdkHome = $env:JAVA_HOME,
    [switch]$AfterBranchSwitch
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Common.ps1"

$flavors = switch ($Flavor) {
    'Both' { 'Full', 'Demo' }
    'Full' { 'Full' }
    'Demo' { 'Demo' }
}
$tasks = @($flavors | ForEach-Object { ":app:assemble${_}Debug" })
Invoke-NoopGradle -GradleArguments $tasks -JdkHome $JdkHome -AfterBranchSwitch:$AfterBranchSwitch
