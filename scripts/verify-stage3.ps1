$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$project = 'rgtest' + [Guid]::NewGuid().ToString('N')
$config = @('compose', '-p', $project, '-f', 'compose.stage3.yaml')
$previousPassword = $env:RG_DB_PASSWORD
$env:RG_DB_PASSWORD = [Guid]::NewGuid().ToString('N')
Push-Location $root
try {
    docker volume create replayguard-maven-cache | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Could not prepare the shared Maven cache.' }
    docker @config up -d --wait --wait-timeout 90 db
    if ($LASTEXITCODE -ne 0) { throw 'The isolated PostgreSQL test database did not become ready.' }
    docker @config run --rm --no-deps verify
    if ($LASTEXITCODE -ne 0) { throw 'The Stage 3 build failed. See the first Maven error above.' }
    $report = 'replayguard/target/surefire-reports/TEST-io.replayguard.engine.RecordingPostgresTest.xml'
    [xml]$result = Get-Content -LiteralPath $report -Raw
    $suite = $result.testsuite
    if ([int]$suite.tests -lt 1 -or [int]$suite.skipped -ne 0 -or
        [int]$suite.errors -ne 0 -or [int]$suite.failures -ne 0) {
        throw 'The PostgreSQL HTTP integration suite did not pass in full.'
    }
} finally {
    try {
        docker @config down
        if ($LASTEXITCODE -ne 0) { Write-Warning "Cleanup failed. Disposable Compose project: $project" }
    } finally {
        $env:RG_DB_PASSWORD = $previousPassword
        Pop-Location
    }
}
$tracker = Join-Path $root 'docs/development-tracker.md'
$before = [IO.File]::ReadAllText($tracker)
$after = $before.Replace('| Pending Stage 3 build | Run scripts/verify-stage3.ps1 |',
    '| Java 21 build, forwarding, redaction, timeout and persistence tests passed | Record the Stage 3 Git commit |')
if ($after -ne $before) {
    [IO.File]::WriteAllText($tracker, $after, [Text.UTF8Encoding]::new($false))
}
Write-Host 'STAGE3_BUILD=PASS'
