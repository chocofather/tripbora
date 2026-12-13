#requires -Version 5.1
param(
    [Parameter(Mandatory, Position=0)]
    [ValidateSet('Audit','Stage')]
    [string]$Action,
    [switch]$ReviewedDevOnly,
    [switch]$NoSourceWriters,
    [ValidateRange(1,2147483647)]
    [int]$ExpectedUsers
)
$ErrorActionPreference = 'Stop'
$source = 'tripbora-dev-mysql'
$sourceDb = 'mydb'
$sourceVolume = 'tripbora_dev_mysql92_data'
$sourceApp = 'tripbora-dev-app'
$store = Join-Path $env:LOCALAPPDATA 'TripBora-refactor'
$repos = Join-Path $store 'replicas'
$directories = @('uploads','diary-private','cover-library-private')
$repo = (Get-Item (Join-Path $PSScriptRoot '..\..')).FullName

function Invoke-LocalDocker {
    & docker --context desktop-linux @args
    if ($LASTEXITCODE -ne 0) { throw "Local Docker command failed ($($args[0]))." }
}

function Invoke-Database([string]$Container, [string]$Sql) {
    $encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($Sql))
    $client = 'export MYSQL_PWD=$MYSQL_ROOT_PASSWORD; printf %s $1 | base64 -d | mysql --protocol=socket --user=root --batch --skip-column-names --database=mydb'
    $result = & docker --context desktop-linux exec $Container sh -c $client local-dev $encoded 2>$null
    if ($LASTEXITCODE -ne 0) { throw 'Local DEV database command failed. Check its schema and socket access.' }
    $result
}

function Read-Source([string]$Sql) { Invoke-Database $source $Sql }

function Get-SourceCheckpoint {
    if ((Invoke-LocalDocker inspect --format '{{.State.Running}}' $sourceApp) -ne 'false' -or
        @(Get-NetTCPConnection -State Listen -LocalPort 8081 -ErrorAction SilentlyContinue).Count) {
        throw 'The legacy app or another process is listening. Stage only during a quiet DEV window.'
    }
    $binlog = @(Read-Source 'SHOW BINARY LOG STATUS;')
    if ($binlog.Count -ne 1) { throw 'Source binlog position unavailable. A common DB/file point could not be checked.' }
    ($binlog[0] -split "`t")[0..1] -join ':'
}

function Assert-Directory([string]$Path) {
    $directory = Get-Item -LiteralPath $Path -Force
    if (!$directory.PSIsContainer -or ($directory.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Expected a local directory without junctions or symbolic links.'
    }
}

function Get-FileManifest([string]$Root) {
    Assert-Directory $Root
    $paths = New-Object 'System.Collections.Generic.Stack[string]'
    $paths.Push($Root)
    while ($paths.Count) {
        foreach ($entry in Get-ChildItem -LiteralPath $paths.Pop() -Force) {
            if ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Linked source or staged file detected.' }
            if ($entry.PSIsContainer) { $paths.Push($entry.FullName); continue }
            if ($entry.Name -match '^(?:\.env(?:[.-]|$)|docker-prod\.env$)|\.(?:key|pem|p12|pfx|kdbx|sql|dump)(?:\.gz)?$') {
                throw 'A configuration, key or database file was found inside an upload store.'
            }
            $relative = $entry.FullName.Substring($Root.Length + 1)
            "$relative`t$($entry.Length)`t$((Get-FileHash -LiteralPath $entry.FullName -Algorithm SHA256).Hash)"
        }
    }
}

function Assert-SameFiles($A, $B) {
    if ($A.Count -ne $B.Count -or ($A.Count -and (Compare-Object $A $B -CaseSensitive))) {
        throw 'Source files changed or the staged files failed verification.'
    }
}

function Start-DockerExec([string]$Arguments, [switch]$StreamInput) {
    $start = New-Object Diagnostics.ProcessStartInfo
    $start.FileName = (Get-Command docker.exe).Source
    $start.Arguments = '--context desktop-linux exec ' + $Arguments
    $start.UseShellExecute = $false
    $start.RedirectStandardInput = $StreamInput.IsPresent
    $start.RedirectStandardOutput = $true
    $start.RedirectStandardError = $true
    [Diagnostics.Process]::Start($start)
}

function Start-Dump([string]$Container, [string[]]$ExcludedTables) {
    $ignored = ($ExcludedTables | ForEach-Object { "--ignore-table=$sourceDb.$_" }) -join ' '
    $dump = 'export MYSQL_PWD=$MYSQL_ROOT_PASSWORD; exec mysqldump --protocol=socket --user=root --single-transaction --quick --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF --column-statistics=0 --skip-triggers --skip-add-drop-table --default-character-set=utf8mb4 --hex-blob --skip-dump-date ' + "$ignored $sourceDb"
    Start-DockerExec "$Container sh -c `"$dump`""
}

function Read-DumpToReplica([string]$Container, [string[]]$ExcludedTables) {
    # Stream raw bytes between sockets so the original tokens never enter a Windows dump file.
    $import = Start-DockerExec "-i $Container mysql --protocol=socket --user=root --binary-mode --default-character-set=utf8mb4 --database=mydb" -StreamInput
    try {
        $importOut = $import.StandardOutput.ReadToEndAsync()
        $importErr = $import.StandardError.ReadToEndAsync()
        $dump = Start-Dump $source $ExcludedTables
        try {
            $dumpErr = $dump.StandardError.ReadToEndAsync()
            try { $dump.StandardOutput.BaseStream.CopyTo($import.StandardInput.BaseStream) }
            finally { $import.StandardInput.Close() }
            $dump.WaitForExit()
            $import.WaitForExit()
            [void]$dumpErr.GetAwaiter().GetResult()
            [void]$importOut.GetAwaiter().GetResult()
            [void]$importErr.GetAwaiter().GetResult()
            if ($dump.ExitCode -ne 0 -or $import.ExitCode -ne 0) { throw 'The isolated DEV copy could not be loaded.' }
        } finally { $dump.Dispose() }
    } finally { $import.Dispose() }
}

function Export-Replica([string]$Container, [string]$Path) {
    $proc = Start-Dump $Container @()
    try {
        $stderr = $proc.StandardError.ReadToEndAsync()
        $stream = [IO.File]::Open($Path,[IO.FileMode]::CreateNew)
        try { $proc.StandardOutput.BaseStream.CopyTo($stream) } finally { $stream.Dispose() }
        $proc.WaitForExit()
        [void]$stderr.GetAwaiter().GetResult()
        if ($proc.ExitCode -ne 0 -or (Get-Item -LiteralPath $Path).Length -eq 0) {
            throw 'Sanitized DEV export failed.'
        }
    } finally { $proc.Dispose() }
}

function Disable-ReplicaCredentials([string]$Container, [string[]]$SessionTables) {
    if ($Container -cnotmatch '^[a-f0-9]{64}$' -or
        (Invoke-LocalDocker inspect --format '{{.HostConfig.NetworkMode}}' $Container) -cne 'none') {
        throw 'Credential cleanup requires the isolated replica container.'
    }
    $tmpfs = Invoke-LocalDocker inspect --format '{{json .HostConfig.Tmpfs}}' $Container | ConvertFrom-Json
    if ($tmpfs.PSObject.Properties.Name -cnotcontains '/var/lib/mysql') {
        throw 'Credential cleanup requires a temporary MySQL data directory.'
    }
    $sanitize = @'
START TRANSACTION;
UPDATE users SET verification_token = NULL, verification_token_exp = NULL,
    reset_token = NULL, reset_token_exp = NULL, updated_at = updated_at
    WHERE verification_token IS NOT NULL OR verification_token_exp IS NOT NULL
       OR reset_token IS NOT NULL OR reset_token_exp IS NOT NULL;
UPDATE account_recovery_tokens SET token_hash = SHA2(RANDOM_BYTES(32), 256),
    used_at = COALESCE(used_at, UTC_TIMESTAMP(6));
UPDATE user_appeals SET token_hash = NULL, token_exp = NULL, updated_at = updated_at
    WHERE token_hash IS NOT NULL OR token_exp IS NOT NULL;
UPDATE travel_plan_invitations SET token_hash = SHA2(RANDOM_BYTES(32), 256), token_encrypted = NULL,
    invalidated_at = CASE WHEN status = 'ACTIVE' THEN COALESCE(invalidated_at, CURRENT_TIMESTAMP) ELSE invalidated_at END,
    status = CASE WHEN status = 'ACTIVE' THEN 'DISABLED' ELSE status END, updated_at = updated_at;
'@
    # Clear children before parents. The names come from the fixed allowlist below.
    foreach ($table in $SessionTables) { $sanitize += "`nDELETE FROM ``$table``; " }
    $sanitize += "`nCOMMIT;"
    Invoke-Database $Container $sanitize
    $remaining = @(
        Invoke-Database $Container @'
SELECT (SELECT COUNT(*) FROM users WHERE verification_token IS NOT NULL OR reset_token IS NOT NULL)
    + (SELECT COUNT(*) FROM account_recovery_tokens WHERE used_at IS NULL)
    + (SELECT COUNT(*) FROM user_appeals WHERE token_hash IS NOT NULL)
    + (SELECT COUNT(*) FROM travel_plan_invitations WHERE status = 'ACTIVE' OR token_encrypted IS NOT NULL);
'@
    )
    foreach ($table in $SessionTables) { $remaining += Invoke-Database $Container "SELECT COUNT(*) FROM ``$table``;" }
    if (!$remaining.Count -or ($remaining | Where-Object { $_ -cne '0' })) { throw 'Replica authentication cleanup did not pass.' }
}

$endpoint = & docker context inspect desktop-linux --format '{{.Endpoints.docker.Host}}'
if ($LASTEXITCODE -ne 0 -or $endpoint -ine 'npipe:////./pipe/dockerDesktopLinuxEngine') { throw 'Local Docker Desktop Linux engine required.' }
$mounts = Invoke-LocalDocker inspect --format '{{json .Mounts}}' $source | ConvertFrom-Json
$dbMount = @($mounts | Where-Object Destination -eq '/var/lib/mysql')
if ($dbMount.Count -ne 1 -or $dbMount[0].Type -cne 'volume' -or $dbMount[0].Name -cne $sourceVolume) {
    throw 'Unexpected legacy DEV MySQL volume.'
}
foreach ($name in @($source,$sourceApp)) {
    $labels = Invoke-LocalDocker inspect --format '{{json .Config.Labels}}' $name | ConvertFrom-Json
    if ($labels.'com.docker.compose.project' -cne 'tripbora-dev') { throw 'Legacy DEV project mismatch.' }
}
$appMounts = Invoke-LocalDocker inspect --format '{{json .Mounts}}' $sourceApp | ConvertFrom-Json
$roots = @{}
foreach ($directory in $directories) {
    $mount = @($appMounts | Where-Object Destination -eq "/data/$directory")
    $expected = [IO.Path]::GetFullPath((Join-Path $env:USERPROFILE "tripbora-$directory"))
    if ($mount.Count -ne 1 -or $mount[0].Type -cne 'bind' -or
        [IO.Path]::GetFullPath($mount[0].Source.Replace('/','\')) -ine $expected) {
        throw 'Legacy DEV file mount differs from the inspected Windows path.'
    }
    Assert-Directory $expected
    $roots[$directory] = $expected
}

if ($Action -eq 'Stage') {
    if (!$ReviewedDevOnly -or !$NoSourceWriters -or !$ExpectedUsers) {
        throw 'Stage requires reviewed DEV data, the expected test account count, and a quiet source.'
    }
    $checkpoint = Get-SourceCheckpoint
}
$history = Read-Source "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'mydb' AND table_name = 'flyway_schema_history';"
if ($history -ne '1') { throw 'The source DB has no Flyway history table.' }
$flyway = @(Read-Source @'
SELECT CONCAT('flyway_latest=', COALESCE((SELECT version FROM flyway_schema_history
    WHERE success = 1 AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1), 'none'));
SELECT CONCAT('flyway_history=', COUNT(*), ' flyway_failed=', COALESCE(SUM(NOT success),0)) FROM flyway_schema_history;
'@)
$flyway
$dataSummary = @'
START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY;
SELECT CONCAT('destinations=', COUNT(*), ' public_destinations=', COALESCE(SUM(is_public=1),0)) FROM destinations;
SELECT CONCAT('destination_images=', COUNT(*)) FROM destination_images;
SELECT CONCAT('courses=', COUNT(*)) FROM courses;
SELECT CONCAT('travel_info=', COUNT(*)) FROM travel_info;
SELECT CONCAT('events=', COUNT(*)) FROM events;
SELECT CONCAT('diaries=', COUNT(*)) FROM diaries;
SELECT CONCAT('private_cover_designs=', COUNT(*)) FROM diary_cover_designs;
SELECT CONCAT('inquiries=', (SELECT COUNT(*) FROM inquiries), ' travel_plans=', (SELECT COUNT(*) FROM travel_plans),
    ' chat_messages=', (SELECT COUNT(*) FROM travel_plan_chat_messages), ' review_photos=', (SELECT COUNT(*) FROM destination_comment_images));
SELECT CONCAT('users=', COUNT(*), ' identity_fields=', COALESCE(SUM(user_email IS NOT NULL OR user_phone IS NOT NULL
    OR user_birth IS NOT NULL OR full_name IS NOT NULL OR profile_image IS NOT NULL),0),
    ' password_hashes=', COALESCE(SUM(user_password IS NOT NULL),0),
    ' soft_deleted=', COALESCE(SUM(deleted_at IS NOT NULL),0),
    ' withdrawal_pending=', COALESCE(SUM(status = 'WITHDRAWAL_PENDING'),0)) FROM users;
SELECT CONCAT('plan_members=', (SELECT COUNT(*) FROM travel_plan_members), ' diary_pages=', (SELECT COUNT(*) FROM diary_pages),
    ' reviews=', (SELECT COUNT(*) FROM destination_comments), ' social_links=', (SELECT COUNT(*) FROM social_accounts));
SELECT CONCAT('invite_history=', (SELECT COUNT(*) FROM travel_plan_invitations),
    ' recovery_history=', (SELECT COUNT(*) FROM account_recovery_tokens), ' appeals=', (SELECT COUNT(*) FROM user_appeals));
COMMIT;
'@
$sourceData = @(Read-Source $dataSummary)
$sourceData
$audit = @(Read-Source @'
SELECT CONCAT('verification_or_reset=', COUNT(*)) FROM users WHERE verification_token IS NOT NULL OR reset_token IS NOT NULL;
SELECT CONCAT('unclassified_password_storage=', COUNT(*)) FROM users WHERE user_password IS NOT NULL
  AND (LENGTH(user_password) <> 60 OR LEFT(user_password,4) NOT IN ('$2a$','$2b$','$2y$'));
SELECT CONCAT('recovery_records=', (SELECT COUNT(*) FROM account_recovery_tokens),
    ' appeal_tokens=', (SELECT COUNT(*) FROM user_appeals WHERE token_hash IS NOT NULL),
    ' active_or_encrypted_invites=', (SELECT COUNT(*) FROM travel_plan_invitations WHERE status='ACTIVE' OR token_encrypted IS NOT NULL));
SELECT CONCAT('non_innodb=', COUNT(*)) FROM information_schema.tables
    WHERE table_schema = 'mydb' AND (engine IS NULL OR engine <> 'InnoDB');
SELECT CONCAT('schema_executables=', (SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema='mydb')
    + (SELECT COUNT(*) FROM information_schema.events WHERE event_schema='mydb')
    + (SELECT COUNT(*) FROM information_schema.routines WHERE routine_schema='mydb'));
SELECT CONCAT('unclassified_credential_columns=', COUNT(*))
FROM information_schema.columns
WHERE table_schema='mydb' AND LOWER(column_name) REGEXP '(token|secret|password|credential|api_?key|session_id)'
  AND LOWER(table_name) NOT IN ('oauth2_authorized_client','oauth2_authorization','spring_session','spring_session_attributes','persistent_logins')
  AND LOWER(table_name) NOT REGEXP '(^|_)(backup|bak|tmp)(_|$)'
  AND NOT (
    (table_name='users' AND column_name IN ('user_password','verification_token','verification_token_exp','reset_token','reset_token_exp'))
    OR (table_name='account_recovery_tokens' AND column_name='token_hash')
    OR (table_name='user_appeals' AND column_name IN ('token_hash','token_exp'))
    OR (table_name='travel_plan_invitations' AND column_name IN ('token_hash','token_encrypted'))
    OR (table_name IN ('content_translation_cache','shared_translation_cache') AND column_name='lease_token')
    OR (table_name='destination_comment_images' AND column_name='analysis_token')
  );
SELECT CONCAT('unclassified_credential_tables=', COUNT(*)) FROM information_schema.tables
WHERE table_schema='mydb' AND LOWER(table_name) REGEXP '(oauth|session|credential|token|remember_?me)'
  AND LOWER(table_name) NOT IN ('oauth2_authorized_client','oauth2_authorization','oauth2_authorization_consent',
    'spring_session','spring_session_attributes','persistent_logins','account_recovery_tokens')
  AND LOWER(table_name) NOT REGEXP '(^|_)(backup|bak|tmp)(_|$)';
SELECT CONCAT('business_refs_to_session_tables=', COUNT(*)) FROM information_schema.key_column_usage
WHERE table_schema='mydb' AND referenced_table_schema='mydb'
  AND LOWER(referenced_table_name) IN ('oauth2_authorized_client','oauth2_authorization','spring_session','spring_session_attributes','persistent_logins')
  AND LOWER(table_name) NOT IN ('oauth2_authorized_client','oauth2_authorization','spring_session','spring_session_attributes','persistent_logins');
'@)
$audit
$sessionOrder = @('spring_session_attributes','spring_session','persistent_logins','oauth2_authorization','oauth2_authorized_client')
$storedTables = @(Read-Source "SELECT table_name FROM information_schema.tables WHERE table_schema='mydb';")
$sessionTables = @(foreach ($table in $sessionOrder) {
    $storedTables | Where-Object { $_ -ieq $table }
})
foreach ($table in $sessionTables) {
    $count = Read-Source ('SELECT COUNT(*) FROM ' + $table + ';')
    Write-Output "$table=$count"
}
if ($Action -eq 'Audit') { return }

$version = ($flyway[0] -split '=', 2)[1]
$knownVersions = @('20261014.0') + @(Get-ChildItem -LiteralPath (Join-Path $repo 'src/main/resources/db/migration') -Filter 'V*.sql' |
    ForEach-Object { ($_.Name -split '__')[0].Substring(1).Replace('_','.') })
if ($audit -cnotcontains 'unclassified_credential_columns=0' -or $audit -cnotcontains 'unclassified_credential_tables=0' -or
    $audit -cnotcontains 'unclassified_password_storage=0' -or $audit -cnotcontains 'business_refs_to_session_tables=0' -or
    $audit -cnotcontains 'non_innodb=0' -or
    $audit -cnotcontains 'schema_executables=0' -or $knownVersions -cnotcontains $version -or
    (($flyway -join ' ') -notmatch ' flyway_failed=0$')) {
    throw 'Source needs a restricted export or Flyway review before staging.'
}
if (@($sourceData | Where-Object { $_ -match "^users=$ExpectedUsers " }).Count -ne 1) {
    throw 'The source account count differs from the reviewed test-account count.'
}
$excluded = @(Read-Source @'
SELECT table_name FROM information_schema.tables WHERE table_schema='mydb'
    AND LOWER(table_name) REGEXP '(^|_)(backup|bak|tmp)(_|$)' ORDER BY table_name;
'@)
if ($excluded | Where-Object { $_ -cnotmatch '^[a-z0-9_]+$' }) { throw 'Unexpected nonportable backup table name.' }
Assert-Directory $store
[void][IO.Directory]::CreateDirectory($repos)
Assert-Directory $repos
$stamp = [DateTime]::UtcNow.ToString('yyyyMMdd\tHHmmss\z')
$id = "dev-$stamp-" + [guid]::NewGuid().ToString('N').Substring(0,8)
$target = Join-Path $repos $id
New-Item -ItemType Directory -Path $target | Out-Null
$ready = $false
try {
    $before = @{}
    foreach ($directory in $directories) { $before[$directory] = @(Get-FileManifest $roots[$directory]) }
    if ((Get-SourceCheckpoint) -cne $checkpoint) { throw 'The source DB changed before export.' }
    $dumpFile = Join-Path $target 'schema.sql'
    $image = Invoke-LocalDocker inspect --format '{{.Image}}' $source
    if ($image -cnotmatch '^sha256:[a-f0-9]{64}$') { throw 'Unexpected source MySQL image ID.' }
    $scratchArgs = @('run','--pull','never','--rm','-d','--network','none','--log-driver','none',
        '--tmpfs','/var/lib/mysql','-e','MYSQL_ALLOW_EMPTY_PASSWORD=1','-e','MYSQL_DATABASE=mydb',$image,
        '--skip-networking','--skip-log-bin','--event-scheduler=OFF','--general-log=OFF','--slow-query-log=OFF')
    $scratch = Invoke-LocalDocker @scratchArgs
    try {
        for ($attempt=0; $attempt -lt 120; $attempt++) {
            & docker --context desktop-linux exec $scratch sh -c 'test $(cat /proc/1/comm) = mysqld && mysqladmin --protocol=socket --user=root --silent ping' *> $null
            if ($LASTEXITCODE -eq 0) { break }
            Start-Sleep -Seconds 1
        }
        if ($attempt -eq 120) { throw 'Isolated MySQL did not become ready.' }
        Read-DumpToReplica $scratch $excluded
        if ((Get-SourceCheckpoint) -cne $checkpoint) { throw 'The source DB changed during export.' }
        Disable-ReplicaCredentials $scratch $sessionTables
        $replicaData = @(Invoke-Database $scratch $dataSummary)
        if ($sourceData.Count -ne $replicaData.Count -or (Compare-Object $sourceData $replicaData -CaseSensitive)) {
            throw 'Replica account states or business data counts differ from the source.'
        }
        Export-Replica $scratch $dumpFile
    } finally {
        Invoke-LocalDocker stop $scratch | Out-Null
    }
    foreach ($directory in $directories) {
        $destination = Join-Path $target $directory
        New-Item -ItemType Directory -Path $destination | Out-Null
        # /SL and /SJ copy links themselves instead of following them. Manifest checks reject any link.
        & robocopy.exe $roots[$directory] $destination /E /XJ /SL /SJ /COPY:DAT /R:0 /W:0 /NFL /NDL /NJS /NJH /NP *> $null
        if ($LASTEXITCODE -ge 8) { throw 'DEV file copy failed.' }
        Assert-SameFiles $before[$directory] @(Get-FileManifest $destination)
    }
    foreach ($directory in $directories) {
        Assert-SameFiles $before[$directory] @(Get-FileManifest $roots[$directory])
    }
    if ((Get-SourceCheckpoint) -cne $checkpoint) { throw 'The source DB changed during staging.' }
    (Get-FileHash -LiteralPath $dumpFile -Algorithm SHA256).Hash |
        Set-Content -LiteralPath (Join-Path $target 'schema.sanitized.sha256') -Encoding ascii
    $ready = $true
} finally {
    if (!$ready) {
        # Only discard the new, unpublished directory allocated by this invocation.
        $actual = (Resolve-Path -LiteralPath $target).Path
        if ([IO.Path]::GetDirectoryName($actual) -ieq (Resolve-Path -LiteralPath $repos).Path -and
            [IO.Path]::GetFileName($actual) -ceq $id) {
            Assert-Directory $actual
            [IO.Directory]::Delete($actual, $true)
        }
    }
}
Write-Output "REPLICA_READY=$id"
