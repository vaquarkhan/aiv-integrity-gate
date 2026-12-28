# AIV pre-commit / local shift-left runner (Windows PowerShell).
# Default: gate only staged changes (index tree vs HEAD).
$ErrorActionPreference = "Stop"
# Windows PowerShell 5.1 downloads far slower while drawing a progress bar.
$ProgressPreference = "SilentlyContinue"

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$Root = Resolve-Path (Join-Path $ScriptDir "..")
if ($env:AIV_WORKSPACE) {
    Set-Location $env:AIV_WORKSPACE
} else {
    Set-Location (Get-Location)
}

$Version = if ($env:AIV_VERSION) { $env:AIV_VERSION } else { "3.0.7" }
$Jar = $env:AIV_CLI_JAR
$ExpectedSha256 = if ($env:AIV_CLI_JAR_SHA256) { $env:AIV_CLI_JAR_SHA256.Trim().ToLowerInvariant() } else { "" }

function Test-AivSha256([string]$File, [string]$Expected) {
    if ($Expected -notmatch '^[0-9a-f]{64}$') {
        Write-Host "AIV: expected SHA-256 must be 64 hexadecimal characters (got '$Expected')"
        return $false
    }
    $Actual = (Get-FileHash -Algorithm SHA256 -LiteralPath $File).Hash.ToLowerInvariant()
    if ($Actual -ne $Expected) {
        Write-Host "AIV: SHA-256 mismatch for $File (expected $Expected, got $Actual)"
        return $false
    }
    return $true
}
if (-not $Jar) {
    if (Test-Path ".\aiv-cli.jar") {
        $Jar = (Resolve-Path ".\aiv-cli.jar").Path
    } elseif (Test-Path (Join-Path $Root "aiv-cli\target\aiv-cli-$Version.jar")) {
        $Jar = (Join-Path $Root "aiv-cli\target\aiv-cli-$Version.jar")
    } else {
        $Cache = Join-Path $env:LOCALAPPDATA "aiv"
        New-Item -ItemType Directory -Force -Path $Cache | Out-Null
        $Jar = Join-Path $Cache "aiv-cli-$Version.jar"
        if (-not (Test-Path $Jar)) {
            $Url = "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/$Version/aiv-cli-$Version.jar"
            Write-Host "AIV: downloading CLI $Version from Maven Central..."
            $Part = "$Jar.part"
            Invoke-WebRequest -Uri $Url -OutFile $Part -UseBasicParsing
            $DownloadSha256 = $ExpectedSha256
            if (-not $DownloadSha256) {
                $SumFile = "$Jar.sha256.part"
                try {
                    Invoke-WebRequest -Uri "$Url.sha256" -OutFile $SumFile -UseBasicParsing
                    $Sum = (Get-Content -Raw -LiteralPath $SumFile).Trim()
                    $DownloadSha256 = $Sum.Substring(0, [Math]::Min(64, $Sum.Length)).ToLowerInvariant()
                } catch {
                    Remove-Item -Force -ErrorAction SilentlyContinue $Part
                    Write-Host "AIV: could not read $Url.sha256; set AIV_CLI_JAR_SHA256 to the expected digest"
                    exit 1
                } finally {
                    Remove-Item -Force -ErrorAction SilentlyContinue $SumFile
                }
            }
            if (-not (Test-AivSha256 $Part $DownloadSha256)) {
                Remove-Item -Force $Part
                exit 1
            }
            Move-Item -Force $Part $Jar
        } elseif ($ExpectedSha256 -and -not (Test-AivSha256 $Jar $ExpectedSha256)) {
            exit 1
        }
    }
}

if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
    Write-Error "AIV: java not found (need JDK 17+)"
}

$Base = $env:AIV_DIFF_BASE
$Head = $env:AIV_DIFF_HEAD
# pre-push stage: pre-commit passes the pushed range. Gate every commit being pushed, not the index.
if (-not $Base -and -not $Head -and $env:PRE_COMMIT_TO_REF) {
    $Head = $env:PRE_COMMIT_TO_REF
    $Base = $env:PRE_COMMIT_FROM_REF
    if (-not $Base -or $Base -match '^0+$') {
        # New branch: compare with where it forked from the remote default branch.
        $Upstream = (git rev-parse -q --verify origin/HEAD 2>$null)
        if (-not $Upstream) { $Upstream = "HEAD~1" }
        $Base = (git merge-base $Upstream $Head 2>$null)
    }
    if (-not $Base -or $Base.Trim() -eq (git rev-parse $Head).Trim()) {
        Write-Host "AIV: nothing to compare for this push; skipping."
        exit 0
    }
    $Base = $Base.Trim()
}
if (-not $Base -or -not $Head) {
    git rev-parse --is-inside-work-tree 2>$null | Out-Null
    if ($LASTEXITCODE -ne 0) {
        Write-Error "AIV: not a git repo; set AIV_DIFF_BASE and AIV_DIFF_HEAD"
    }
    if ($env:PRE_COMMIT_FROM_REF -and $env:PRE_COMMIT_TO_REF) {
        $Base = $env:PRE_COMMIT_FROM_REF
        $Head = $env:PRE_COMMIT_TO_REF
        if ($Base -match '^0+$') {
            $Upstream = git rev-parse --abbrev-ref origin/HEAD 2>$null
            if (-not $Upstream) {
                $Upstream = "origin/main"
            }
            $Base = (git merge-base $Head $Upstream).Trim()
        }
        git diff --quiet $Base $Head
        if ($LASTEXITCODE -eq 0) {
            Write-Host "AIV: nothing to compare"
            exit 0
        }
    } else {
        git diff --cached --quiet
        if ($LASTEXITCODE -eq 0) {
            Write-Host "AIV: no staged changes; skipping."
            exit 0
        }
        git rev-parse --verify -q HEAD 2>$null | Out-Null
        if ($LASTEXITCODE -eq 0) {
            $Base = "HEAD"
        } else {
            # First commit: compare the index with the empty tree.
            $Base = (git commit-tree 4b825dc642cb6eb9a060e54bf8d69288fbee4904 -m "aiv-pre-commit-empty-base").Trim()
        }
        $Tree = (git write-tree).Trim()
        $Head = (git commit-tree $Tree -p $Base -m "aiv-pre-commit-index").Trim()
    }
}

& java -jar $Jar --quiet --workspace . --diff $Base --head $Head
exit $LASTEXITCODE
