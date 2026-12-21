# Score the last 6 months of apache/airflow pull requests with the Iceberg benchmark scripts.
# Usage (from the repository root):
#   git clone --bare https://github.com/apache/airflow.git benchmarks/airflow-6mo/repo.git
#   ./benchmarks/airflow-6mo/run.ps1 [fetch|score|report|dashboard]
param([string]$Step = "all")

$scripts = Join-Path $PSScriptRoot "..\iceberg-1yr"
$env:AIV_BENCH_DIR = $PSScriptRoot
$env:AIV_BENCH_REPO = "apache/airflow"
$env:AIV_BENCH_SINCE = "2026-06-19T00:00:00Z"
$env:AIV_BENCH_PROJECT = "Apache Airflow"
$env:AIV_BENCH_PERIOD = "6-Month"
$env:AIV_BENCH_PAGES_SLUG = "airflow-proof"
$env:AIV_DASH_PORT = "8766"

if ($Step -in @("all", "fetch")) { python (Join-Path $scripts "fetch_iceberg_1yr.py") }
if ($Step -in @("all", "score")) { python (Join-Path $scripts "score_iceberg_1yr.py") }
if ($Step -in @("all", "report")) { python (Join-Path $scripts "make_report.py") }
if ($Step -eq "dashboard") { python (Join-Path $scripts "dashboard.py") }
# Score while a fetch is still running: re-run the resumable scorer until the fetch has exited
# and every stored PR has a row.
if ($Step -eq "score-follow") {
    while ($true) {
        python (Join-Path $scripts "score_iceberg_1yr.py")
        $fetching = Get-CimInstance Win32_Process -Filter "Name='python.exe'" |
            Where-Object { $_.CommandLine -match "fetch_iceberg_1yr" }
        $stored = (Get-ChildItem (Join-Path $PSScriptRoot "prs") -Filter *.json).Count
        $rowsFile = Join-Path $PSScriptRoot "results\rows.jsonl"
        $scored = if (Test-Path $rowsFile) { (Get-Content $rowsFile | Measure-Object -Line).Lines } else { 0 }
        if (-not $fetching -and $scored -ge $stored) { break }
        Start-Sleep -Seconds 120
    }
}
