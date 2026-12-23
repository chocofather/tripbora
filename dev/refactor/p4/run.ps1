param(
    [Parameter(Mandatory = $true)][string]$BaselineBundle,
    [Parameter(Mandatory = $true)][string]$P4Bundle,
    [switch]$ExpectSameRemoveFix
)

$ErrorActionPreference = 'Stop'
$p4Context = 'desktop-linux'
$p4RunId = ([guid]::NewGuid().ToString('N')).Substring(0, 12)
$p4Network = "tripbora-p4-$p4RunId"
$p4Fixture = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot 'fixture.sql')).Path
$p4Results = Join-Path (Get-Location).Path "build/phase06-p4-dev/results/$p4RunId"
$p4Bundles = @{
    baseline = (Resolve-Path -LiteralPath $BaselineBundle).Path
    candidate = (Resolve-Path -LiteralPath $P4Bundle).Path
}

function Invoke-P4Docker {
    & docker --context $p4Context @args
    if ($LASTEXITCODE -ne 0) {
        throw "P4 Docker command failed (exit $LASTEXITCODE)."
    }
}

function Remove-P4Container([string]$Name) {
    $labels = Invoke-P4Docker inspect --format '{{json .Config.Labels}}' $Name | ConvertFrom-Json
    if ($labels.'tripbora.p4.run' -cne $p4RunId) {
        throw "P4 cleanup refused for a container with a different run label: $Name"
    }
    Invoke-P4Docker rm --force --volumes $Name | Out-Null
}

function Test-P4Network([string]$Name) {
    $net = Invoke-P4Docker network inspect --format '{{.Internal}}|{{.Driver}}' $p4Network
    $networkLabels = Invoke-P4Docker network inspect --format '{{json .Labels}}' $p4Network | ConvertFrom-Json
    if ($net -cne 'true|bridge' -or $networkLabels.'tripbora.p4.run' -cne $p4RunId) {
        throw 'P4 internal network check failed.'
    }
    $container = Invoke-P4Docker inspect --format '{{.HostConfig.NetworkMode}}|{{json .HostConfig.PortBindings}}' $Name
    $containerLabels = Invoke-P4Docker inspect --format '{{json .Config.Labels}}' $Name | ConvertFrom-Json
    if ($container -cnotin @("$p4Network|{}", "$p4Network|null") -or $containerLabels.'tripbora.p4.run' -cne $p4RunId) {
        throw 'P4 network or port publishing check failed.'
    }
}

function Read-P4Mounts([string]$Name) {
    $mounts = Invoke-P4Docker inspect --format '{{json .Mounts}}' $Name | ConvertFrom-Json
    foreach ($mount in $mounts) {
        "$($mount.Type)|$($mount.Destination)|$($mount.RW)"
    }
}

function Test-P4DatabaseIsolation([string]$Name) {
    Test-P4Network $Name
    $mounts = @(Read-P4Mounts $Name)
    if ($mounts -cnotcontains 'bind|/docker-entrypoint-initdb.d/10-p4-fixture.sql|False') {
        throw 'P4 fixture mount is missing.'
    }
    foreach ($mount in $mounts) {
        if ($mount -cnotin @('bind|/docker-entrypoint-initdb.d/10-p4-fixture.sql|False', 'tmpfs|/var/lib/mysql|True')) {
            throw 'P4 unexpected database mount.'
        }
    }
    $tmpfs = Invoke-P4Docker inspect --format '{{json .HostConfig.Tmpfs}}' $Name | ConvertFrom-Json
    if ($tmpfs.PSObject.Properties.Name -cnotcontains '/var/lib/mysql') { throw 'P4 database data path must be tmpfs.' }
}

$endpoint = Invoke-P4Docker context inspect $p4Context --format '{{.Endpoints.docker.Host}}'
if ($endpoint -cne 'npipe:////./pipe/dockerDesktopLinuxEngine') {
    throw 'P4 requires the local Windows Docker Desktop Linux engine.'
}
Invoke-P4Docker image inspect mysql:9.2.0 eclipse-temurin:17-jre --format '{{.Id}}' | Out-Null
foreach ($stage in 'baseline', 'candidate') {
    if (!(Test-Path -LiteralPath (Join-Path $p4Bundles[$stage] 'runner/P4Verification.class') -PathType Leaf)) {
        throw "P4 bundle not built: $stage"
    }
}
if ($p4Bundles.baseline -eq $p4Bundles.candidate) { throw 'P4 requires two separate bundles.' }
New-Item -ItemType Directory -Path $p4Results | Out-Null

try {
    Invoke-P4Docker network create --internal --driver bridge --label "tripbora.p4.run=$p4RunId" $p4Network | Out-Null
    foreach ($stage in 'baseline', 'candidate') {
        $db = "$p4Network-$stage-db"
        $runner = "$p4Network-$stage-runner"
        $env:MYSQL_ROOT_PASSWORD = [guid]::NewGuid().ToString('N')
        $env:MYSQL_PASSWORD = [guid]::NewGuid().ToString('N')
        $env:P4_TEST_PASSWORD = $env:MYSQL_PASSWORD
        try {
            Invoke-P4Docker create --pull never --name $db --label "tripbora.p4.run=$p4RunId" `
                --network $p4Network --network-alias p4-mysql --tmpfs /var/lib/mysql `
                --mount "type=bind,source=$p4Fixture,target=/docker-entrypoint-initdb.d/10-p4-fixture.sql,readonly" `
                --env MYSQL_ROOT_PASSWORD --env MYSQL_PASSWORD --env MYSQL_DATABASE=tripbora_p4_fixture `
                --env MYSQL_USER=tripbora_p4_runner mysql:9.2.0 --event-scheduler=OFF | Out-Null
            Test-P4DatabaseIsolation $db
            "P4_ISOLATED $stage local-engine internal-network no-ports tmpfs seed-only" |
                Set-Content -LiteralPath (Join-Path $p4Results "$stage.log") -Encoding UTF8
            Invoke-P4Docker start $db | Out-Null
            $ready = $false
            for ($attempt = 0; $attempt -lt 90; $attempt++) {
                & docker --context $p4Context exec $db sh -c 'mysqladmin --protocol=TCP --host=127.0.0.1 --silent ping >/dev/null 2>&1'
                if ($LASTEXITCODE -eq 0) { $ready = $true; break }
                Start-Sleep -Seconds 1
            }
            if (!$ready) { throw "P4 MySQL fixture initialization timed out: $db" }
            $runnerArgs = @($stage)
            if ($ExpectSameRemoveFix -and $stage -eq 'candidate') {
                $runnerArgs += 'same-remove-fixed'
            }
            Invoke-P4Docker create --pull never --name $runner --label "tripbora.p4.run=$p4RunId" `
                --network $p4Network --read-only --tmpfs /tmp --env P4_TEST_PASSWORD `
                --mount "type=bind,source=$($p4Bundles[$stage]),target=/verification,readonly" `
                eclipse-temurin:17-jre java -cp '/verification/runner:/verification/app:/verification/lib/*' P4Verification @runnerArgs |
                Out-Null
            Test-P4Network $runner
            $runnerMounts = @(Read-P4Mounts $runner)
            if ($runnerMounts -cnotcontains 'bind|/verification|False' -or
                @($runnerMounts | Where-Object { $_ -cnotin @('bind|/verification|False', 'tmpfs|/tmp|True') }).Count) {
                throw 'P4 unexpected runner mount.'
            }
            Invoke-P4Docker start --attach $runner | ForEach-Object {
                Add-Content -LiteralPath (Join-Path $p4Results "$stage.log") -Encoding UTF8 -Value $_
                $_
            }
            if ((Invoke-P4Docker inspect --format '{{.State.ExitCode}}' $runner) -ne '0') {
                throw "P4 runner failed: $stage"
            }
        } finally {
            $remaining = @(Invoke-P4Docker ps --all --filter "label=tripbora.p4.run=$p4RunId" --format '{{.Names}}')
            foreach ($name in @($runner, $db)) {
                if ($remaining -ccontains $name) { Remove-P4Container $name }
            }
        }
    }
    & (Join-Path $PSScriptRoot 'compare.ps1') -ResultsDirectory $p4Results -ExpectSameRemoveFix:$ExpectSameRemoveFix | ForEach-Object {
        Add-Content -LiteralPath (Join-Path $p4Results 'compare.log') -Encoding UTF8 -Value $_
        $_
    }
    $p4Verdict = $LASTEXITCODE
    "P4_RESULTS $p4Results"
} finally {
    Remove-Item Env:MYSQL_ROOT_PASSWORD, Env:MYSQL_PASSWORD, Env:P4_TEST_PASSWORD -ErrorAction SilentlyContinue
    $net = @(Invoke-P4Docker network ls --filter "label=tripbora.p4.run=$p4RunId" --format '{{.Name}}')
    if ($net -ccontains $p4Network) { Invoke-P4Docker network rm $p4Network | Out-Null }
}

exit $p4Verdict
