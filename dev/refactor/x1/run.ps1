# 사용자 승인 후 저장소 루트에서 실행한다. 각 검증은 같은 로컬 Docker 격리 조건을 사용한다.
param(
    [string]$BaselineBundle,
    [Alias('X1Bundle')][string]$CandidateBundle,
    [ValidateSet('X1', 'X2', 'P1', 'P2', 'D1', 'X3', 'X4', 'P5', 'I1', 'I2', 'I3', 'I4', 'T1', 'C4')][string]$Phase = 'X1'
)

$ErrorActionPreference = 'Stop'
$Phase = $Phase.ToUpperInvariant()
$phaseFolder = "build/phase06-$($Phase.ToLowerInvariant())"
# P5 재검증은 2026-12-25 실행의 번들과 결과를 보존하기 위해 별도 폴더를 쓴다.
if ($Phase -eq 'P5') { $phaseFolder = 'build/phase06-p5-z1' }
# C4는 Phase 07-4 검증이다. Phase 06의 번들·결과와 섞이지 않게 따로 둔다.
if ($Phase -eq 'C4') { $phaseFolder = 'build/phase07-4-mysql' }
$runLabel = "tripbora.$($Phase.ToLowerInvariant()).run"
$runnerClass = "${Phase}Verification"
$passwordVariable = "${Phase}_TEST_PASSWORD"
if (!$BaselineBundle) { $BaselineBundle = "$phaseFolder/bundles/baseline/bundle" }
if (!$CandidateBundle) { $CandidateBundle = "$phaseFolder/bundles/candidate/bundle" }
$x1Context = 'desktop-linux'
$x1RunId = ([guid]::NewGuid().ToString('N')).Substring(0, 12)
$x1Network = "tripbora-$($Phase.ToLowerInvariant())-$x1RunId"
$fixtureDirectory = $PSScriptRoot
$database = 'tripbora_x1_fixture'
$databaseUser = 'tripbora_x1_runner'
$databaseHost = 'x1-mysql'
if ($Phase -eq 'P1') {
    $fixtureDirectory = Join-Path $PSScriptRoot '../p1'
    $database = 'tripbora_p1_fixture'
    $databaseUser = 'tripbora_p1_runner'
    $databaseHost = 'p1-mysql'
} elseif ($Phase -eq 'P2') {
    $fixtureDirectory = Join-Path $PSScriptRoot '../p2'
    $database = 'tripbora_p2_fixture'
    $databaseUser = 'tripbora_p2_runner'
    $databaseHost = 'p2-mysql'
} elseif ($Phase -eq 'D1') {
    $fixtureDirectory = Join-Path $PSScriptRoot '../d1'
    $database = 'tripbora_d1_fixture'
    $databaseUser = 'tripbora_d1_runner'
    $databaseHost = 'd1-mysql'
} elseif ($Phase -in 'X3', 'X4') {
    # X4는 X3의 합성 데이터와 시나리오를 그대로 이어서 쓴다.
    $fixtureDirectory = Join-Path $PSScriptRoot '../x3'
    $database = 'tripbora_x3_fixture'
    $databaseUser = 'tripbora_x3_runner'
    $databaseHost = 'x3-mysql'
} elseif ($Phase -eq 'P5') {
    $fixtureDirectory = Join-Path $PSScriptRoot '../p5'
    $database = 'tripbora_p5_fixture'
    $databaseUser = 'tripbora_p5_runner'
    $databaseHost = 'p5-mysql'
} elseif ($Phase -eq 'I1') {
    $fixtureDirectory = Join-Path $PSScriptRoot '../i1'
    $database = 'tripbora_i1_fixture'
    $databaseUser = 'tripbora_i1_runner'
    $databaseHost = 'i1-mysql'
} elseif ($Phase -eq 'I2') {
    $fixtureDirectory = Join-Path $PSScriptRoot '../i2'
    $database = 'tripbora_i2_fixture'
    $databaseUser = 'tripbora_i2_runner'
    $databaseHost = 'i2-mysql'
} elseif ($Phase -eq 'I3') {
    $fixtureDirectory = Join-Path $PSScriptRoot '../i3'
    $database = 'tripbora_i3_fixture'
    $databaseUser = 'tripbora_i3_runner'
    $databaseHost = 'i3-mysql'
} elseif ($Phase -eq 'I4') {
    $fixtureDirectory = Join-Path $PSScriptRoot '../i4'
    $database = 'tripbora_i4_fixture'
    $databaseUser = 'tripbora_i4_runner'
    $databaseHost = 'i4-mysql'
} elseif ($Phase -eq 'T1') {
    $fixtureDirectory = Join-Path $PSScriptRoot '../t1'
    $database = 'tripbora_t1_fixture'
    $databaseUser = 'tripbora_t1_runner'
    $databaseHost = 't1-mysql'
} elseif ($Phase -eq 'C4') {
    $fixtureDirectory = Join-Path $PSScriptRoot '../c4'
    $database = 'tripbora_c4_fixture'
    $databaseUser = 'tripbora_c4_runner'
    $databaseHost = 'c4-mysql'
}
$requiredMappers = @{
    P1 = 'UserMapper', 'UserPolicyConsentMapper', 'PolicyMapper'
    P2 = 'UserMapper', 'UserPolicyConsentMapper', 'PolicyMapper', 'DestinationCommentMapper', 'DestinationCommentImageMapper'
    D1 = 'UserMapper', 'DiaryCoverDesignMapper', 'DiaryCoverDesignElementMapper', 'DiaryCoverLibraryItemMapper',
        'DiaryCoverLibraryPhotoAssetMapper', 'DiaryCoverLibraryElementMapper', 'DiaryCoverLibraryReportMapper',
        'DiaryCoverLibraryModerationActionMapper'
    X3 = 'UserMapper', 'AccountPurgeMapper', 'SocialAccountMapper', 'AccountRecoveryTokenMapper',
        'DestinationCommentImageMapper', 'CommentLikeMapper', 'PostCommentMapper', 'CourseCommentMapper', 'BookmarkMapper',
        'DiaryMapper', 'DiaryCoverDesignMapper', 'GoogleTranslationDailyUsageMapper'
    P5 = 'BookmarkMapper', 'MyPageBookmarkMapper', 'TravelInfoMapper', 'FestivalInfoMapper', 'InfoCategoryMapper'
    I1 = 'DestinationMapper', 'CountryCategoryMapper'
    I2 = 'DestinationMapper', 'DestinationTranslationSourceMapper', 'AttractionInfoMapper', 'CountryCategoryMapper'
    I3 = 'TravelInfoMapper', 'FestivalInfoMapper', 'InfoCategoryMapper'
    I4 = 'DestinationJsonUpdateMapper', 'DestinationFieldProtectionMapper', 'DestinationMapper',
        'DestinationTranslationSourceMapper', 'CountryCategoryMapper', 'CategoryMapper', 'AmenityMapper'
    T1 = 'CourseMapper', 'CourseStructureMapper', 'TravelPlanMapper', 'TravelPlanItemMapper', 'TravelPlanAlternativeMapper',
        'TravelPlanInvitationMapper', 'TravelPlanFinalMapper', 'TravelPlanPollMapper'
    C4 = 'DestinationMapper', 'DestinationTranslationSourceMapper', 'AmenityMapper', 'AttractionInfoMapper',
        'AccommodationInfoMapper', 'RestaurantInfoMapper', 'ActivityInfoMapper', 'ShopInfoMapper'
}
$requiredMappers.X4 = $requiredMappers.X3
$x1Fixture = (Resolve-Path -LiteralPath (Join-Path $fixtureDirectory 'fixture.sql.in')).Path
$x1Results = Join-Path (Get-Location).Path "$phaseFolder/results/$x1RunId"
$x1Bundles = @{
    baseline = (Resolve-Path -LiteralPath $BaselineBundle).Path
    candidate = (Resolve-Path -LiteralPath $CandidateBundle).Path
}

function Invoke-X1Docker {
    & docker --context $x1Context @args
    if ($LASTEXITCODE -ne 0) {
        throw "X1 Docker command failed (exit $LASTEXITCODE)."
    }
}

function Remove-X1Container([string]$Name) {
    $labels = Invoke-X1Docker inspect --format '{{json .Config.Labels}}' $Name | ConvertFrom-Json
    if ($labels.$runLabel -cne $x1RunId) {
        throw "X1 cleanup refused for a container with a different run label: $Name"
    }
    Invoke-X1Docker rm --force --volumes $Name | Out-Null
}

function Test-X1Network([string]$Name) {
    $net = Invoke-X1Docker network inspect --format '{{.Internal}}|{{.Driver}}' $x1Network
    $networkLabels = Invoke-X1Docker network inspect --format '{{json .Labels}}' $x1Network | ConvertFrom-Json
    if ($net -cne 'true|bridge' -or $networkLabels.$runLabel -cne $x1RunId) {
        throw 'X1 internal network check failed.'
    }
    $container = Invoke-X1Docker inspect --format '{{.HostConfig.NetworkMode}}|{{json .HostConfig.PortBindings}}' $Name
    $containerLabels = Invoke-X1Docker inspect --format '{{json .Config.Labels}}' $Name | ConvertFrom-Json
    if ($container -cnotin @("$x1Network|{}", "$x1Network|null") -or $containerLabels.$runLabel -cne $x1RunId) {
        throw 'X1 network or port publishing check failed.'
    }
}

function Read-X1Mounts([string]$Name) {
    $mounts = Invoke-X1Docker inspect --format '{{json .Mounts}}' $Name | ConvertFrom-Json
    foreach ($mount in $mounts) {
        "$($mount.Type)|$($mount.Destination)|$($mount.RW)"
    }
}

function Test-X1DatabaseIsolation([string]$Name) {
    Test-X1Network $Name
    $mounts = @(Read-X1Mounts $Name)
    if ($mounts -cnotcontains 'bind|/docker-entrypoint-initdb.d/10-x1-fixture.sql|False') {
        throw 'X1 fixture mount is missing.'
    }
    foreach ($mount in $mounts) {
        if ($mount -cnotin @('bind|/docker-entrypoint-initdb.d/10-x1-fixture.sql|False', 'tmpfs|/var/lib/mysql|True')) {
            throw 'X1 unexpected database mount.'
        }
    }
    $tmpfs = Invoke-X1Docker inspect --format '{{json .HostConfig.Tmpfs}}' $Name | ConvertFrom-Json
    if ($tmpfs.PSObject.Properties.Name -cnotcontains '/var/lib/mysql') { throw 'X1 database data path must be tmpfs.' }
}

$endpoint = Invoke-X1Docker context inspect $x1Context --format '{{.Endpoints.docker.Host}}'
if ($endpoint -cne 'npipe:////./pipe/dockerDesktopLinuxEngine') {
    throw 'X1 requires the local Windows Docker Desktop Linux engine.'
}
Invoke-X1Docker image inspect mysql:9.2.0 eclipse-temurin:17-jre --format '{{.Id}}' | Out-Null
foreach ($stage in 'baseline', 'candidate') {
    if (!(Test-Path -LiteralPath (Join-Path $x1Bundles[$stage] "runner/$runnerClass.class") -PathType Leaf)) {
        throw "X1 bundle not built: $stage"
    }
    if ($requiredMappers.ContainsKey($Phase)) {
        foreach ($mapper in $requiredMappers[$Phase]) {
            if (!(Test-Path -LiteralPath (Join-Path $x1Bundles[$stage] "app/mapper/$mapper.xml") -PathType Leaf)) {
                throw "$Phase bundle missing $mapper.xml in $stage"
            }
        }
        if (!(Get-ChildItem -LiteralPath (Join-Path $x1Bundles[$stage] 'lib') -Filter 'mysql-connector-j-*.jar' -File)) {
            throw "$Phase bundle missing the MySQL driver in $stage"
        }
    }
}
if ($x1Bundles.baseline -eq $x1Bundles.candidate) { throw 'X1 requires two separate bundles.' }
New-Item -ItemType Directory -Path $x1Results | Out-Null

$previousEnvironment = @{}
foreach ($key in 'MYSQL_ROOT_PASSWORD', 'MYSQL_PASSWORD', $passwordVariable) {
    $previousEnvironment[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
}
try {
    Invoke-X1Docker network create --internal --driver bridge --label "$runLabel=$x1RunId" $x1Network | Out-Null
    foreach ($stage in 'baseline', 'candidate') {
        $db = "$x1Network-$stage-db"
        $runner = "$x1Network-$stage-runner"
        $env:MYSQL_ROOT_PASSWORD = [guid]::NewGuid().ToString('N')
        $env:MYSQL_PASSWORD = [guid]::NewGuid().ToString('N')
        [Environment]::SetEnvironmentVariable($passwordVariable, $env:MYSQL_PASSWORD, 'Process')
        try {
            Invoke-X1Docker create --pull never --name $db --label "$runLabel=$x1RunId" `
                --network $x1Network --network-alias $databaseHost --tmpfs /var/lib/mysql `
                --mount "type=bind,source=$x1Fixture,target=/docker-entrypoint-initdb.d/10-x1-fixture.sql,readonly" `
                --env MYSQL_ROOT_PASSWORD --env MYSQL_PASSWORD --env "MYSQL_DATABASE=$database" `
                --env "MYSQL_USER=$databaseUser" mysql:9.2.0 --event-scheduler=OFF | Out-Null
            Test-X1DatabaseIsolation $db
            "${Phase}_ISOLATED $stage local-engine internal-network no-ports tmpfs seed-only" |
                Set-Content -LiteralPath (Join-Path $x1Results "$stage.log") -Encoding UTF8
            Invoke-X1Docker start $db | Out-Null
            $ready = $false
            for ($attempt = 0; $attempt -lt 90; $attempt++) {
                & docker --context $x1Context exec $db sh -c 'mysqladmin --protocol=TCP --host=127.0.0.1 --silent ping >/dev/null 2>&1'
                if ($LASTEXITCODE -eq 0) { $ready = $true; break }
                Start-Sleep -Seconds 1
            }
            if (!$ready) { throw "X1 MySQL fixture initialization timed out: $db" }
            Invoke-X1Docker create --pull never --name $runner --label "$runLabel=$x1RunId" `
                --network $x1Network --read-only --user 1000:1000 --tmpfs '/tmp:rw,nosuid,nodev,mode=1777' --env $passwordVariable `
                --mount "type=bind,source=$($x1Bundles[$stage]),target=/verification,readonly" `
                eclipse-temurin:17-jre java -cp '/verification/runner:/verification/app:/verification/lib/*' $runnerClass $stage |
                Out-Null
            Test-X1Network $runner
            $runnerMounts = @(Read-X1Mounts $runner)
            if ($runnerMounts -cnotcontains 'bind|/verification|False' -or
                @($runnerMounts | Where-Object { $_ -cnotin @('bind|/verification|False', 'tmpfs|/tmp|True') }).Count) {
                throw 'X1 unexpected runner mount.'
            }
            # 기준선이 정합성 검사에서 실패해도 적용본까지 실행한 뒤 비교 단계에서 실패로 판정한다.
            & docker --context $x1Context start --attach $runner | ForEach-Object {
                Add-Content -LiteralPath (Join-Path $x1Results "$stage.log") -Encoding UTF8 -Value $_
                $_
            }
            $startExit = $LASTEXITCODE
            $runnerStatus = Invoke-X1Docker inspect --format '{{.State.Status}}|{{.State.ExitCode}}' $runner
            if ($startExit -ne 0 -or $runnerStatus -cne 'exited|0') {
                "${Phase}_RUN FAILED $stage" | Add-Content -LiteralPath (Join-Path $x1Results "$stage.log") -Encoding UTF8
            }
        } finally {
            $remaining = @(Invoke-X1Docker ps --all --filter "label=$runLabel=$x1RunId" --format '{{.Names}}')
            foreach ($name in @($runner, $db)) {
                if ($remaining -ccontains $name) { Remove-X1Container $name }
            }
        }
    }
    & (Join-Path $fixtureDirectory 'compare.ps1') -ResultsDirectory $x1Results -Phase $Phase | ForEach-Object {
        Add-Content -LiteralPath (Join-Path $x1Results 'compare.log') -Encoding UTF8 -Value $_
        $_
    }
    $x1Verdict = $LASTEXITCODE
    "${Phase}_RESULTS $x1Results"
} finally {
    foreach ($key in $previousEnvironment.Keys) {
        [Environment]::SetEnvironmentVariable($key, $previousEnvironment[$key], 'Process')
    }
    $net = @(Invoke-X1Docker network ls --filter "label=$runLabel=$x1RunId" --format '{{.Name}}')
    if ($net -ccontains $x1Network) { Invoke-X1Docker network rm $x1Network | Out-Null }
}

$containers = @(Invoke-X1Docker ps --all --filter "label=$runLabel=$x1RunId" --format '{{.Names}}')
$networks = @(Invoke-X1Docker network ls --filter "label=$runLabel=$x1RunId" --format '{{.Name}}')
if ($containers.Count -or $networks.Count) { throw 'X1 temporary Docker resources remain.' }
"${Phase}_CLEANUP containers=0 networks=0" | Tee-Object -FilePath (Join-Path $x1Results 'cleanup.log')
exit $x1Verdict
