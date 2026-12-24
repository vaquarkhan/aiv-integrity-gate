# Run the AIV Iceberg demo on Windows PowerShell.
#   .\run-demo.ps1              # uses the jar built at aiv-cli/target
#   .\run-demo.ps1 -Jar C:\path\to\aiv-cli.jar
param([string]$Jar = $env:AIV_JAR)

if (-not $Jar) {
  $version = ([xml](Get-Content (Join-Path $PSScriptRoot "..\..\pom.xml"))).project.version
  $Jar = Resolve-Path (Join-Path $PSScriptRoot "..\..\aiv-cli\target\aiv-cli-$version.jar") -ErrorAction SilentlyContinue
}
if (-not $Jar -or -not (Test-Path $Jar)) {
  Write-Error "AIV jar not found. Build it first: mvn -pl aiv-cli -am package -DskipTests, or pass -Jar <path>."
  exit 1
}

# Simulate the pull-request title the GitHub Action would supply.
$env:AIV_PR_TITLE = "fix stuff"

java -jar $Jar `
  --workspace $PSScriptRoot `
  --diff-json (Join-Path $PSScriptRoot "sample-change.diff.json") `
  --output-json (Join-Path $PSScriptRoot "demo-report.json")

Write-Host ""
Write-Host "Full machine-readable evidence written to demo-report.json"
