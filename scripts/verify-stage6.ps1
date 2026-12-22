$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Push-Location $root
try {
    python .\scripts\verify_stage6.py
    if ($LASTEXITCODE -ne 0) { throw 'Stage 6 local automation failed. See the first error above.' }
    $tracker = Join-Path $root 'docs/development-tracker.md'
    $before = [IO.File]::ReadAllText($tracker)
    $after = $before.Replace('| Pending local Stage 6 verification | Run scripts/verify-stage6.ps1; verify Actions on GitHub |',
        '| Local Compose gate passed for clean and code-mutated versions | Run the GitHub Actions workflow after publishing |')
    if ($after -ne $before) {
        [IO.File]::WriteAllText($tracker, $after, [Text.UTF8Encoding]::new($false))
    }
    Write-Host 'STAGE6_LOCAL_BUILD=PASS'
} finally {
    Pop-Location
}
