param(
    [Parameter(Mandatory = $true)][string]$BaselineBundle,
    [Parameter(Mandatory = $true)][string]$P3Bundle
)

$ErrorActionPreference = 'Stop'
$p3Context = 'desktop-linux'
$p3RunId = ([guid]::NewGuid().ToString('N')).Substring(0, 12)
$p3Network = "tripbora-p3-$p3RunId"
$p3Fixture = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot 'fixture.sql')).Path
$p3Results = Join-Path (Get-Location).Path "build/phase06-p3-dev/results/$p3RunId"
$p3Bundles = @{
    baseline = (Resolve-Path -LiteralPath $BaselineBundle).Path
    candidate = (Resolve-Path -LiteralPath $P3Bundle).Path
}

function Invoke-P3Docker {
    & docker --context $p3Context @args
    if ($LASTEXITCODE -ne 0) {
        throw "P3 Docker command failed (exit $LASTEXITCODE)."
    }
}

function Remove-P3Container([string]$Name) {
    $labels = Invoke-P3Docker inspect --format '{{json .Config.Labels}}' $Name | ConvertFrom-Json
    if ($labels.'tripbora.p3.run' -cne $p3RunId) {
        throw "P3 cleanup refused for a container with a different run label: $Name"
    }
    Invoke-P3Docker rm --force --volumes $Name | Out-Null
}

function Test-P3Network([string]$Name) {
    $net = Invoke-P3Docker network inspect --format '{{.Internal}}|{{.Driver}}' $p3Network
    $networkLabels = Invoke-P3Docker network inspect --format '{{json .Labels}}' $p3Network | ConvertFrom-Json
    if ($net -cne 'true|bridge' -or $networkLabels.'tripbora.p3.run' -cne $p3RunId) {
        throw 'P3 internal network check failed.'
    }
    $container = Invoke-P3Docker inspect --format '{{.HostConfig.NetworkMode}}|{{json .HostConfig.PortBindings}}' $Name
    $containerLabels = Invoke-P3Docker inspect --format '{{json .Config.Labels}}' $Name | ConvertFrom-Json
    if ($container -cnotin @("$p3Network|{}", "$p3Network|null") -or $containerLabels.'tripbora.p3.run' -cne $p3RunId) {
        throw 'P3 network or port publishing check failed.'
    }
}

function Read-P3Mounts([string]$Name) {
    $mounts = Invoke-P3Docker inspect --format '{{json .Mounts}}' $Name | ConvertFrom-Json
    foreach ($mount in $mounts) {
        "$($mount.Type)|$($mount.Destination)|$($mount.RW)"
    }
}

function Test-P3DatabaseIsolation([string]$Name) {
    Test-P3Network $Name
    $mounts = @(Read-P3Mounts $Name)
    if ($mounts -cnotcontains 'bind|/docker-entrypoint-initdb.d/10-p3-fixture.sql|False') {
        throw 'P3 fixture mount is missing.'
    }
    foreach ($mount in $mounts) {
        if ($mount -cnotin @('bind|/docker-entrypoint-initdb.d/10-p3-fixture.sql|False', 'tmpfs|/var/lib/mysql|True')) {
            throw 'P3 unexpected database mount.'
        }
    }
    $tmpfs = Invoke-P3Docker inspect --format '{{json .HostConfig.Tmpfs}}' $Name | ConvertFrom-Json
    if ($tmpfs.PSObject.Properties.Name -cnotcontains '/var/lib/mysql') { throw 'P3 database data path must be tmpfs.' }
}

$endpoint = Invoke-P3Docker context inspect $p3Context --format '{{.Endpoints.docker.Host}}'
if ($endpoint -cne 'npipe:////./pipe/dockerDesktopLinuxEngine') {
    throw 'P3 requires the local Windows Docker Desktop Linux engine.'
}
Invoke-P3Docker image inspect mysql:9.2.0 eclipse-temurin:17-jre --format '{{.Id}}' | Out-Null
foreach ($stage in 'baseline', 'candidate') {
    if (!(Test-Path -LiteralPath (Join-Path $p3Bundles[$stage] 'runner/P3Verification.class') -PathType Leaf)) {
        throw "P3 bundle not built: $stage"
    }
}
if ($p3Bundles.baseline -eq $p3Bundles.candidate) { throw 'P3 requires two separate bundles.' }
New-Item -ItemType Directory -Path $p3Results | Out-Null

try {
    Invoke-P3Docker network create --internal --driver bridge --label "tripbora.p3.run=$p3RunId" $p3Network | Out-Null
    foreach ($stage in 'baseline', 'candidate') {
        $db = "$p3Network-$stage-db"
        $runner = "$p3Network-$stage-runner"
        $env:MYSQL_ROOT_PASSWORD = [guid]::NewGuid().ToString('N')
        $env:MYSQL_PASSWORD = [guid]::NewGuid().ToString('N')
        $env:P3_TEST_PASSWORD = $env:MYSQL_PASSWORD
        try {
            Invoke-P3Docker create --pull never --name $db --label "tripbora.p3.run=$p3RunId" `
                --network $p3Network --network-alias p3-mysql --tmpfs /var/lib/mysql `
                --mount "type=bind,source=$p3Fixture,target=/docker-entrypoint-initdb.d/10-p3-fixture.sql,readonly" `
                --env MYSQL_ROOT_PASSWORD --env MYSQL_PASSWORD --env MYSQL_DATABASE=tripbora_p3_fixture `
                --env MYSQL_USER=tripbora_p3_runner mysql:9.2.0 --event-scheduler=OFF | Out-Null
            Test-P3DatabaseIsolation $db
            "P3_ISOLATED $stage local-engine internal-network no-ports tmpfs seed-only" |
                Set-Content -LiteralPath (Join-Path $p3Results "$stage.log") -Encoding UTF8
            Invoke-P3Docker start $db | Out-Null
            $ready = $false
            for ($attempt = 0; $attempt -lt 90; $attempt++) {
                & docker --context $p3Context exec $db sh -c 'mysqladmin --protocol=TCP --host=127.0.0.1 --silent ping >/dev/null 2>&1'
                if ($LASTEXITCODE -eq 0) { $ready = $true; break }
                Start-Sleep -Seconds 1
            }
            if (!$ready) { throw "P3 MySQL fixture initialization timed out: $db" }
            Invoke-P3Docker create --pull never --name $runner --label "tripbora.p3.run=$p3RunId" `
                --network $p3Network --read-only --tmpfs /tmp --env P3_TEST_PASSWORD `
                --mount "type=bind,source=$($p3Bundles[$stage]),target=/verification,readonly" `
                eclipse-temurin:17-jre java -cp '/verification/runner:/verification/app:/verification/lib/*' P3Verification |
                Out-Null
            Test-P3Network $runner
            $runnerMounts = @(Read-P3Mounts $runner)
            if ($runnerMounts -cnotcontains 'bind|/verification|False' -or
                @($runnerMounts | Where-Object { $_ -cnotin @('bind|/verification|False', 'tmpfs|/tmp|True') }).Count) {
                throw 'P3 unexpected runner mount.'
            }
            Invoke-P3Docker start --attach $runner | ForEach-Object {
                Add-Content -LiteralPath (Join-Path $p3Results "$stage.log") -Encoding UTF8 -Value $_
                $_
            }
            if ((Invoke-P3Docker inspect --format '{{.State.ExitCode}}' $runner) -ne '0') {
                throw "P3 runner failed: $stage"
            }
        } finally {
            $remaining = @(Invoke-P3Docker ps --all --filter "label=tripbora.p3.run=$p3RunId" --format '{{.Names}}')
            foreach ($name in @($runner, $db)) {
                if ($remaining -ccontains $name) { Remove-P3Container $name }
            }
        }
    }
    $baseline = Get-Content -LiteralPath (Join-Path $p3Results 'baseline.log') | Where-Object { $_ -match '^P3_(OK|PASS) ' }
    $candidate = Get-Content -LiteralPath (Join-Path $p3Results 'candidate.log') | Where-Object { $_ -match '^P3_(OK|PASS) ' }
    if ($baseline.Count -ne 33 -or $candidate.Count -ne 33 -or (Compare-Object $baseline $candidate)) {
        throw 'P3 baseline and candidate results differ.'
    }
    "P3_COMPARE PASS 32 scenarios in each build. Results: $p3Results"
} finally {
    Remove-Item Env:MYSQL_ROOT_PASSWORD, Env:MYSQL_PASSWORD, Env:P3_TEST_PASSWORD -ErrorAction SilentlyContinue
    $net = @(Invoke-P3Docker network ls --filter "label=tripbora.p3.run=$p3RunId" --format '{{.Name}}')
    if ($net -ccontains $p3Network) { Invoke-P3Docker network rm $p3Network | Out-Null }
}
