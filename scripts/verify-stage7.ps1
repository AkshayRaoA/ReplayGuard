[CmdletBinding()]
param([ValidateRange(100, 10000)][int]$BenchmarkRequests = 1000)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Push-Location $root
try {
    python .\scripts\evaluate.py --benchmark-requests $BenchmarkRequests
    if ($LASTEXITCODE -ne 0) {
        throw 'Stage 7 evaluation did not pass its quality checks. Review the printed case results.'
    }
    $tracker = Join-Path $root 'docs/development-tracker.md'
    $before = [IO.File]::ReadAllText($tracker)
    $after = $before.Replace('| Pending Stage 7 run | Run scripts/verify-stage7.ps1 |',
        '| Controlled mutation cases, clean controls and measured replay benchmarks passed; see docs/evaluation-results.md | Record Stage 7 Git commit |')
    if ($after -ne $before) {
        [IO.File]::WriteAllText($tracker, $after, [Text.UTF8Encoding]::new($false))
    }
    Write-Host 'STAGE7_BUILD=PASS'
} finally {
    Pop-Location
}
