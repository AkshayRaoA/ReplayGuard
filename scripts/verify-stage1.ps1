[CmdletBinding()]
param([switch]$UseDockerMaven)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Push-Location $root
try {
    $engine = docker info --format '{{.OSType}}'
    if ($LASTEXITCODE -ne 0 -or "$engine".Trim() -ne 'linux') {
        throw 'Start Docker Desktop and select Linux containers, then retry.'
    }
    docker compose version
    if ($LASTEXITCODE -ne 0) { throw 'Install or enable Docker Compose before continuing.' }

    $maven = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if ($UseDockerMaven -or -not $maven) {
        # The named volume caches Maven dependencies between runs.
        docker run --rm --mount "type=bind,source=$root,target=/work" `
            --mount "type=volume,source=replayguard-maven-cache,target=/root/.m2" `
            --workdir /work maven:3.9.11-eclipse-temurin-21 mvn --batch-mode clean verify
    } else {
        $mavenInfo = & $maven.Source --version
        if ($LASTEXITCODE -ne 0) { throw 'Maven failed to start. Check JAVA_HOME or use -UseDockerMaven.' }
        $mavenInfo | Out-Host
        if (($mavenInfo -join "`n") -notmatch 'Java version: 21(?:[.,\s]|$)') {
            throw 'Select JDK 21 for Maven (JAVA_HOME) or rerun with -UseDockerMaven.'
        }
        & $maven.Source --batch-mode clean verify
    }
    if ($LASTEXITCODE -ne 0) { throw 'Maven verification failed. See the first failing module above.' }

    foreach ($module in 'shop-api', 'replayguard') {
        $jar = Join-Path $root "$module/target/$module-0.1.0-SNAPSHOT.jar"
        if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) { throw "Missing JAR for $module." }
        $reports = @(Get-ChildItem "$module/target/surefire-reports/TEST-*.xml" -ErrorAction Stop)
        $passed = 0
        foreach ($report in $reports) {
            [xml]$xml = Get-Content -LiteralPath $report.FullName -Raw
            $suite = $xml.testsuite
            $passed += [int]$suite.tests - [int]$suite.skipped - [int]$suite.failures - [int]$suite.errors
        }
        if ($passed -lt 1) { throw "No passing tests in $module." }
    }
    $tracker = Join-Path $root 'docs/development-tracker.md'
    $current = [IO.File]::ReadAllText($tracker)
    $updated = $current.Replace('| Pending local run | Run the Windows environment check and the Stage 1 build, then commit |',
        '| Linux Docker engine, Compose, both HTTP startup tests and executable JAR builds passed | Record the Stage 1 Git commit |')
    if ($current -ne $updated) {
        [IO.File]::WriteAllText($tracker, $updated, [Text.UTF8Encoding]::new($false))
    }
    Write-Host 'STAGE1_BUILD=PASS'
} finally {
    Pop-Location
}
