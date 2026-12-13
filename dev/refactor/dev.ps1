
#requires -Version 5.1
param(
    [Parameter(Mandatory, Position=0)]
    [ValidateSet('Prepare','Config','Up','Verify','Stop')]
    [string]$Action,
    [string]$SchemaDump,
    [ValidatePattern('^dev-[0-9]{8}t[0-9]{6}z-[a-f0-9]{8}$')]
    [string]$Replica
)

$ErrorActionPreference = 'Stop'
$repo = (Get-Item (Join-Path $PSScriptRoot '..\..')).FullName
$baseStore = Join-Path $env:LOCALAPPDATA 'TripBora-refactor'
$store = $baseStore
$valuesFile = Join-Path $baseStore '.env.refactor.local'
$project = 'tripbora-refactor'
$volume = 'tripbora_refactor_mysql92_data'

if ($Replica) {
    if ($Action -eq 'Prepare' -or $SchemaDump) {
        throw 'Stage the existing DEV data with replica.ps1 first.'
    }
    $store = Join-Path (Join-Path $baseStore 'replicas') $Replica
    $volume = 'tripbora_refactor_mysql92_' + $Replica
}

$schemaFile = Join-Path $store 'schema.sql'
$stores = @('uploads','diary-private','cover-library-private')
$initialHash = 'B31D1AC5B58CB98F52E9CC812D8FF7152A2073AD69CAA355F4B3215D6317052C'

$compose = @(
    'compose',
    '--project-directory',$repo,
    '--env-file',$valuesFile,
    '-f',(Join-Path $repo 'compose.refactor.yaml'),
    '-p',$project
)

$utf8 = New-Object System.Text.UTF8Encoding($false)

function Assert-PrivatePath([string]$Path) {
    if (
        (Test-Path -LiteralPath $Path) -and
        ((Get-Item -Force -LiteralPath $Path).Attributes -band [IO.FileAttributes]::ReparsePoint)
    ) {
        throw "Junction or symlink is not a DEV storage path: $Path"
    }
}

# Publish only complete new files. Reruns keep credentials and file content intact.
function Write-NewFile([string]$Path, [string]$Content) {
    $temporary = Join-Path $store ([guid]::NewGuid().ToString('N') + '.tmp')
    try {
        [IO.File]::WriteAllText($temporary, $Content, $utf8)
        [IO.File]::Move($temporary, $Path)
    } finally {
        if ([IO.File]::Exists($temporary)) {
            [IO.File]::Delete($temporary)
        }
    }
}

function New-Key {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $rng.GetBytes($bytes)
    } finally {
        $rng.Dispose()
    }
    [Convert]::ToBase64String($bytes)
}

function Test-SchemaFile {
    $expectedHash = $initialHash

    if ($Replica) {
        $checksum = Join-Path $store 'schema.sanitized.sha256'
        Assert-PrivatePath $checksum
        $expectedHash = (Get-Content -LiteralPath $checksum -Raw).Trim()
    }

    if (
        !(Test-Path -LiteralPath $schemaFile -PathType Leaf) -or
        (Get-FileHash -LiteralPath $schemaFile).Hash -cne $expectedHash
    ) {
        throw 'The DEV SQL initializer is missing or differs from its recorded checksum.'
    }
}

function Initialize-Storage {
    [void][IO.Directory]::CreateDirectory($store)

    foreach ($name in $stores) {
        $path = Join-Path $store $name

        if (
            !(Test-Path -LiteralPath $valuesFile) -and
            (Test-Path -LiteralPath $path) -and
            (Get-ChildItem -LiteralPath $path -Force | Select-Object -First 1)
        ) {
            throw 'Existing files without matching DEV configuration. Check the dedicated DEV directory.'
        }

        [void][IO.Directory]::CreateDirectory($path)
    }

    if (!(Test-Path -LiteralPath $schemaFile)) {
        if (!$SchemaDump) {
            $SchemaDump = Join-Path (Split-Path $repo -Parent) 'TripBora\docs\db\tripbora_schema_latest.sql'
        }

        # Only the documented 2026-10-14 MySQL 9.2 Windows DEV --no-data source is accepted.
        $expected = '35CEE48555CE048FE4ACCF6BFBC43CCBBF5BEE0CAE7E6C50892DCD2E7A14AE33'

        if (
            !(Test-Path -LiteralPath $SchemaDump -PathType Leaf) -or
            (Get-FileHash -LiteralPath $SchemaDump).Hash -ne $expected
        ) {
            throw 'Verified Windows DEV schema-only input required. Supply its path with -SchemaDump.'
        }

        $dump = [IO.File]::ReadAllText(
            (Resolve-Path -LiteralPath $SchemaDump).Path
        ).Replace([string][char]13,'')

        $tables = [regex]::Matches(
            $dump,
            '(?ms)^CREATE TABLE \x60([a-z0-9_]+)\x60 \(\n.*?^\) ENGINE=InnoDB[^\n]*?;$'
        )

        $ddl = @(foreach ($table in $tables) {
            if ($table.Groups[1].Value -eq 'diary_elements_backup_before_a5') {
                continue
            }

            # Strip damaged dump comments and instance-specific sequence counters.
            $definition = $table.Value -creplace "(?m)[ \t]+COMMENT[ =]+'[^\n]*?([,;]?)$", '$1'
            $definition -creplace '(?m)(^\) ENGINE=[^\n]*?) AUTO_INCREMENT=[0-9]+', '$1'
        })

        if ($ddl.Count -ne 116) {
            throw 'Unexpected DEV base table count.'
        }

        $lf = [string][char]10

        $sql = 'SET NAMES utf8mb4;' + $lf +
               'SET FOREIGN_KEY_CHECKS=0;' + $lf +
               ($ddl -join ($lf + $lf)) + $lf +
               'SET FOREIGN_KEY_CHECKS=1;' + $lf

        $sha = [Security.Cryptography.SHA256]::Create()

        try {
            $digest = [BitConverter]::ToString(
                $sha.ComputeHash($utf8.GetBytes($sql))
            ).Replace('-','')
        } finally {
            $sha.Dispose()
        }

        if ($digest -ne $initialHash) {
            throw 'Generated DEV schema failed its structural checksum.'
        }

        Write-NewFile $schemaFile $sql
    }

    Test-SchemaFile

    if (!(Test-Path -LiteralPath $valuesFile)) {
        $dir = $store.Replace('\','/')
        $settings = @("TB_REF_DATA='$dir'")

        foreach ($key in 'DB_PASSWORD','ROOT_PASSWORD','EMAIL_HASH_SECRET','IP_HASH_SECRET','INVITE_KEY','OAUTH_SECRET') {
            $settings += "TB_REF_$key=$(New-Key)"
        }

        Write-NewFile $valuesFile (($settings -join [char]10) + [char]10)
    }

    Write-Output 'DEV storage ready. Schema-only base: 116 tables. Dedicated keys retained.'
}

function Invoke-Engine {
    & docker --context desktop-linux @args

    if ($LASTEXITCODE -ne 0) {
        throw "Local Docker Desktop command failed ($($args[0]))."
    }
}

function Invoke-Stack {
    if (!$Replica) {
        Invoke-Engine @compose @args
        return
    }

    $env:TB_REF_DATA = $store.Replace('\','/')
    $env:TB_REF_DB_VOLUME = $volume
    $env:TB_REF_SCHEDULING = 'false'

    try {
        Invoke-Engine @compose @args
    } finally {
        Remove-Item Env:TB_REF_DATA,Env:TB_REF_DB_VOLUME,Env:TB_REF_SCHEDULING -ErrorAction SilentlyContinue
    }
}

function Assert-OwnedResource([string]$Type, [string]$Name) {
    $names = @(Invoke-Engine $Type ls --format '{{.Name}}')

    if ($names -cnotcontains $Name) {
        return $false
    }

    $labels = (
        Invoke-Engine $Type inspect --format '{{json .Labels}}' $Name
    ) | ConvertFrom-Json

    if ($labels.'com.docker.compose.project' -cne $project) {
        throw "Resource belongs to another project: $Name"
    }

    return $true
}

function Get-Container([string]$Service) {
    $id = @(Invoke-Stack ps -q $Service)

    if ($id.Count -ne 1) {
        throw "Expected one running DEV container: $Service"
    }

    $id[0]
}

function Test-Stack {

    # 1. PRIVATE NETWORK: DB and Mailpit isolation
    $internal = Invoke-Engine network inspect --format '{{.Internal}}' tripbora_refactor_private

    $opts = (
        Invoke-Engine network inspect --format '{{json .Options}}' tripbora_refactor_private
    ) | ConvertFrom-Json

    if (
        $internal -ne 'true' -or
        $opts.'com.docker.network.bridge.gateway_mode_ipv4' -ne 'isolated'
    ) {
        throw 'The private bridge must be internal and isolated.'
    }

    # 2. INGRESS NETWORK: external internet access
    $ingressInternal = Invoke-Engine network inspect --format '{{.Internal}}' tripbora_refactor_ingress

    if ($ingressInternal -ne 'false') {
        throw 'The ingress bridge must allow external routing.'
    }

    # 3. CONTAINER NETWORKS AND PORT SECURITY
    foreach ($service in 'app','mysql','mail','gateway') {

        $id = Get-Container $service

        $net = (
            Invoke-Engine inspect --format '{{json .NetworkSettings.Networks}}' $id
        ) | ConvertFrom-Json

        $ports = (
            Invoke-Engine inspect --format '{{json .HostConfig.PortBindings}}' $id
        ) | ConvertFrom-Json

        $expected = @('tripbora_refactor_private')

        # Only Spring App and Gateway may join the external network.
        if (@('app','gateway') -contains $service) {
            $expected += 'tripbora_refactor_ingress'
        }

        if ($service -eq 'gateway') {

            if (@($ports.PSObject.Properties.Name).Count -ne 2) {
                throw 'Unexpected published ports.'
            }

            foreach ($port in '8181','8182') {
                $binding = @($ports."$port/tcp")

                if (
                    $binding.Count -ne 1 -or
                    $binding[0].HostIp -ne '127.0.0.1' -or
                    $binding[0].HostPort -ne $port
                ) {
                    throw "Invalid DEV loopback binding for $port"
                }
            }

        } elseif (
            $ports -and
            @($ports.PSObject.Properties | Where-Object MemberType -eq NoteProperty).Count
        ) {
            throw "Unexpected published port on $service"
        }

        $actualNetworks = @($net.PSObject.Properties.Name | Sort-Object)
        $expectedNetworks = @($expected | Sort-Object)

        if (Compare-Object $actualNetworks $expectedNetworks) {
            throw "Unexpected networks on $service"
        }
    }

    # 4. MYSQL DATA VOLUME
    $dbMounts = (
        Invoke-Engine inspect --format '{{json .Mounts}}' (Get-Container mysql)
    ) | ConvertFrom-Json

    $dbData = @($dbMounts | Where-Object Destination -eq '/var/lib/mysql')

    if (
        $dbData.Count -ne 1 -or
        $dbData[0].Name -cne $volume
    ) {
        throw 'Unexpected MySQL data volume.'
    }

    # 5. APP FILE MOUNTS
    $app = Get-Container app

    $mounts = (
        Invoke-Engine inspect --format '{{json .Mounts}}' $app
    ) | ConvertFrom-Json

    # Convert Docker Desktop VM bind sources back to a Windows drive path.
    $expectedBinds = @{
        '/etc/tripbora/refactor.properties' =
            (Join-Path $PSScriptRoot 'application-refactor.properties')
    }

    foreach ($key in $stores) {
        $expectedBinds["/data/$key"] = Join-Path $store $key
    }

    if ($mounts.Length -ne $expectedBinds.Count) {
        throw 'Unexpected DEV app mounts.'
    }

    foreach ($mount in $mounts) {

        $source = $mount.Source.Replace('\','/') -replace '^/(?:run/desktop/mnt/host|host_mnt|mnt/host)/([a-zA-Z])/', '$1:/'

        if (
            $mount.Type -ne 'bind' -or
            !$expectedBinds.ContainsKey($mount.Destination) -or
            $source -ine $expectedBinds[$mount.Destination].Replace('\','/') -or
            $mount.RW -ne $mount.Destination.StartsWith('/data/')
        ) {
            throw 'Unexpected DEV bind mount.'
        }
    }

    # 6. ACTUAL OUTBOUND INTERNET TEST
    # The App must resolve DNS and establish external HTTPS connections.
    $internetStatus = Invoke-Engine exec $app curl `
        --noproxy '*' `
        --silent `
        --show-error `
        --output /dev/null `
        --write-out '%{http_code}' `
        --connect-timeout 5 `
        --max-time 15 `
        https://www.google.com

    $internetStatus = ($internetStatus | Out-String).Trim()

    if ($internetStatus -ne '200') {
        throw "App external HTTPS check failed (HTTP=$internetStatus)."
    }

    # 7. SPRING AND FLYWAY VALIDATION
    $start = Invoke-Engine inspect --format '{{.State.StartedAt}}' $app

    $log = (
        Invoke-Stack logs --no-color --since $start app | Out-String
    )

    $latest = (
        Get-ChildItem (Join-Path $repo 'src/main/resources/db/migration/V*.sql') |
        Sort-Object Name |
        Select-Object -Last 1
    ).Name

    $version = ($latest -split '__')[0].Substring(1).Replace('_','.')

    $expectedVersion = [regex]::Escape($version) + '(?:\s|$)'

    $current = (
        $log -match ('Current version of schema[^\r\n]*: ' + $expectedVersion) -and
        $log -match 'Schema .* is up to date'
    )

    $applied = $log -match (
        'Successfully applied \d+ migrations?[^\r\n]*now at version v?' +
        $expectedVersion
    )

    if (
        $log -notmatch 'Started TripBoraApplication in' -or
        $log -notmatch 'Successfully validated \d+ migrations?' -or
        !($current -or $applied)
    ) {
        throw 'Spring startup or Flyway validation evidence is incomplete.'
    }

    # 8. LOCAL HTTP AND MAILPIT
    foreach ($url in
        'http://127.0.0.1:8181/',
        'http://127.0.0.1:8181/login',
        'http://127.0.0.1:8181/destinations',
        'http://127.0.0.1:8182/'
    ) {

        for ($attempt = 0; $attempt -lt 15; $attempt++) {

            $status = & curl.exe -q --noproxy '*' -s --max-time 5 `
                -o NUL -w '%{http_code} %{content_type}' $url

            if (
                $LASTEXITCODE -eq 0 -and
                $status -match '^200 text/html'
            ) {
                break
            }

            Start-Sleep -Seconds 1
        }

        if ($attempt -eq 15) {
            throw "DEV HTTP check failed: $url"
        }
    }

    Write-Output "DEV verified: Spring, Flyway $version, external HTTPS, local HTML and Mailpit, DB volume, mounts, networks and ports."
}

# 9. PATH AND STORAGE SAFETY
foreach (
    $path in @(
        $baseStore,
        (Join-Path $baseStore 'replicas'),
        $store,
        $schemaFile,
        $valuesFile
    ) + @($stores | ForEach-Object { Join-Path $store $_ })
) {
    Assert-PrivatePath $path
}

if ($Action -eq 'Prepare') {
    Initialize-Storage
    return
}

if (!(Test-Path -LiteralPath $valuesFile -PathType Leaf)) {
    throw 'Run Prepare first.'
}

Test-SchemaFile

if (@(Get-ChildItem Env:TB_REF_* -ErrorAction SilentlyContinue).Count) {
    throw 'Use a shell without TB_REF_* overrides.'
}

$endpoint = & docker context inspect desktop-linux --format '{{.Endpoints.docker.Host}}'

if (
    $LASTEXITCODE -ne 0 -or
    $endpoint -ine 'npipe:////./pipe/dockerDesktopLinuxEngine'
) {
    throw 'Local Docker Desktop Linux named pipe required.'
}

Invoke-Stack config --quiet

if ($Action -eq 'Config') {
    Invoke-Stack config --services
    return
}

if ((Invoke-Engine info --format '{{.OSType}}') -ne 'linux') {
    throw 'Start Windows Docker Desktop in Linux container mode.'
}

$existingDb = Assert-OwnedResource volume $volume

foreach ($name in 'tripbora_refactor_private','tripbora_refactor_ingress') {
    [void](Assert-OwnedResource network $name)
}

if ($Action -eq 'Stop') {
    Invoke-Stack stop
    return
}

if ($Action -eq 'Verify') {
    Test-Stack
    return
}

# Serialize first-start detection and keep a retry marker until baseline mode is off.
$lock = [IO.File]::Open(
    (Join-Path $baseStore 'up.lock'),
    'OpenOrCreate',
    'ReadWrite',
    'None'
)

try {

    $activeMysql = @(Invoke-Stack ps -q mysql)

    if ($activeMysql.Count -gt 0) {

        $activeMount = (
            Invoke-Engine inspect --format '{{json .Mounts}}' $activeMysql[0] |
            ConvertFrom-Json
        ) | Where-Object Destination -eq '/var/lib/mysql'

        if ($activeMount.Name -cne $volume) {
            throw 'Stop the current refactor stack before switching its DEV replica.'
        }
    }

    $existingDb = Assert-OwnedResource volume $volume

    $pending = Join-Path $store 'first-start.pending'

    Invoke-Stack build app

    if (!$Replica -and !$existingDb -and ![IO.File]::Exists($pending)) {
        Write-NewFile $pending 'refactor'
    }

    if (!$Replica -and [IO.File]::Exists($pending)) {

        $env:TB_REF_FIRST_START = 'true'

        try {
            Invoke-Stack up -d --no-build --wait --wait-timeout 300 mysql mail app
        } finally {
            Remove-Item Env:TB_REF_FIRST_START -ErrorAction SilentlyContinue
        }

        # Recreate only this DEV app with the ordinary fail-closed Flyway setting.
        Invoke-Stack up -d --no-build --wait --wait-timeout 180 --no-deps app

        [IO.File]::Delete($pending)
    }

    Invoke-Stack up -d --no-build --wait --wait-timeout 300

    Test-Stack

} finally {
    $lock.Dispose()
}
