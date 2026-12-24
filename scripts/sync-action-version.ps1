# Sets action.yml inputs.aiv-version default to the reactor version from pom.xml.
$ErrorActionPreference = 'Stop'
$Root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Push-Location $Root
try {
    # Quote -D args so PowerShell does not split on '=' / '.'
    $ver = (& mvn -q "-DforceStdout" "help:evaluate" "-Dexpression=project.version" "-f" "pom.xml" | Select-Object -Last 1).Trim()
} finally {
    Pop-Location
}
if (-not $ver -or $ver -match '[<>\s]' -or $ver -notmatch '^[0-9]') {
    throw "Could not read a clean project.version from Maven (got: '$ver')"
}
if ($ver.EndsWith('-SNAPSHOT')) {
    throw "pom.xml is $ver, which is not on Maven Central. action.yml, the triage preset and the Dockerfile stay on the last release."
}
$path = Join-Path $Root 'action.yml'
$text = [System.IO.File]::ReadAllText($path)
$pattern = "(?ms)(^\s+aiv-version:\s*\r?\n\s+description:.*?\r?\n\s+required:.*?\r?\n\s+default: ')([^']*)(')"
if (-not [regex]::IsMatch($text, $pattern)) { throw 'Could not find aiv-version default block in action.yml' }
$newText = [regex]::Replace($text, $pattern, "`${1}$ver`${3}")
if ($newText -ne $text) {
    [System.IO.File]::WriteAllText($path, $newText)
}
Write-Host "action.yml: inputs.aiv-version default set to $ver"

$triage = Join-Path $Root 'presets/triage/aiv-triage-schedule.yml'
$t = [System.IO.File]::ReadAllText($triage)
$tPattern = '(?m)(^\s+AIV_VERSION: ")([^"]*)(")'
if (-not [regex]::IsMatch($t, $tPattern)) { throw 'Could not find AIV_VERSION in presets/triage/aiv-triage-schedule.yml' }
$tNew = [regex]::Replace($t, $tPattern, "`${1}$ver`${3}")
if ($tNew -ne $t) {
    [System.IO.File]::WriteAllText($triage, $tNew)
}
Write-Host "presets/triage/aiv-triage-schedule.yml: AIV_VERSION set to $ver"

$docker = Join-Path $Root 'Dockerfile'
$dText = [System.IO.File]::ReadAllText($docker)
$dPattern = '(?m)^(ARG AIV_VERSION=)(\S*)'
if (-not [regex]::IsMatch($dText, $dPattern)) { throw 'Could not find ARG AIV_VERSION in Dockerfile' }
$dNew = [regex]::Replace($dText, $dPattern, "`${1}$ver")
if ($dNew -ne $dText) {
    [System.IO.File]::WriteAllText($docker, $dNew)
}
Write-Host "Dockerfile: AIV_VERSION set to $ver"
