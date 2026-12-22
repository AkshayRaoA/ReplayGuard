$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$project = 'rgtest' + [Guid]::NewGuid().ToString('N')
$config = @('compose', '-p', $project, '-f', 'compose.stage4.yaml')
$previousShop = $env:SHOP_DB_PASSWORD
$previousRg = $env:RG_DB_PASSWORD
$env:SHOP_DB_PASSWORD = [Guid]::NewGuid().ToString('N')
$env:RG_DB_PASSWORD = [Guid]::NewGuid().ToString('N')
Push-Location $root
try {
    docker volume create replayguard-maven-cache | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Could not prepare the shared Maven cache.' }

    # Stage 2 already verified the shop. Package it once for both test targets.
    docker @config run --rm --no-deps build-shop
    if ($LASTEXITCODE -ne 0) { throw 'Shop packaging failed.' }
    docker @config up -d --wait --wait-timeout 90 baseline-db candidate-db rg-db
    if ($LASTEXITCODE -ne 0) { throw 'The isolated PostgreSQL databases did not become ready.' }
    docker @config up -d --no-deps baseline candidate
    if ($LASTEXITCODE -ne 0) { throw 'The two shop instances could not start.' }
    docker @config run --rm --no-deps verify
    if ($LASTEXITCODE -ne 0) {
        docker @config logs --tail 30 baseline candidate
        throw 'Stage 5 verification failed. See the first Maven error above.'
    }
    foreach ($test in 'ReplayShopTest', 'RecordingPostgresTest', 'SemanticComparatorTest') {
        $report = "replayguard/target/surefire-reports/TEST-io.replayguard.engine.$test.xml"
        [xml]$result = Get-Content -LiteralPath $report -Raw
        $suite = $result.testsuite
        if ([int]$suite.tests -lt 1 -or [int]$suite.skipped -ne 0 -or
            [int]$suite.errors -ne 0 -or [int]$suite.failures -ne 0) {
            throw "The integration suite $test did not pass."
        }
    }
} finally {
    try {
        docker @config down
        if ($LASTEXITCODE -ne 0) { Write-Warning "Cleanup failed. Disposable Compose project: $project" }
    } finally {
        $env:SHOP_DB_PASSWORD = $previousShop
        $env:RG_DB_PASSWORD = $previousRg
        Pop-Location
    }
}
$tracker = Join-Path $root 'docs/development-tracker.md'
$before = [IO.File]::ReadAllText($tracker)
$after = $before.Replace('| Pending Stage 5 build | Run scripts/verify-stage5.ps1 |',
    '| Semantic comparison, JSON and Markdown reports, and real-shop regression tests passed | Record the Stage 5 Git commit |')
if ($after -ne $before) {
    [IO.File]::WriteAllText($tracker, $after, [Text.UTF8Encoding]::new($false))
}
Write-Host 'STAGE5_BUILD=PASS'
