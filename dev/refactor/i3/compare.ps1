param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('I3')][string]$Phase = 'I3'
)

$ErrorActionPreference = 'Stop'
# result: expected outcome per stage. tx: C commit, R rollback, - no transaction, one entry per request.
# moved: provider registrations whose category and duplicate lookups must leave the save transaction (rr -> auto).
# Everything that is not listed as moved must be identical in both stages.
$scenarios = [ordered]@{
    'manual-register'   = @{ result = 'form=saved rest=201 images=0'; tx = 'C|C'; moved = 0 }
    'provider-register' = @{ result = 'form=saved rest=201 bulk=saved images=licensed'; tx = 'C|C|C'; moved = 3 }
    'photo-warning'     = @{ result = 'unusable=skipped warning=kept'; tx = 'C|C'; moved = 2 }
    'reject'            = @{ result = 'rows=unchanged files=unchanged'; tx = 'R|R,C|R|R|R|-'; candidateTx = '-|C|-|-|-|-'; moved = 5 }
    'provider-rollback' = @{ result = 'steps=7 rows=unchanged files=cleaned retry=ok'; tx = 'R|R|R|R|R|R|R|C'; moved = 8 }
    'bulk-partial'      = @{ result = 'failed=rolled-back others=kept retry=missing-only'; tx = 'C,R,C|C'; moved = 4 }
    'manual-rollback'   = @{ result = 'steps=2 rows=unchanged retry=ok'; tx = 'R|R|C'; moved = 0 }
    'changed-meanwhile' = @{ result = 'occurrence=unique-key category=foreign-key files=cleaned'; tx = 'R|R'; moved = 2 }
    'same-year-race'    = @{ result = 'first=saved second=refused files=cleaned waits=2'; tx = 'C|R|C|R'; moved = 4 }
    'other-year-race'   = @{ result = 'both=saved waits=0'; tx = 'C|C'; moved = 2 }
    'edit-delete'       = @{ result = 'edit=saved detail=read failed-delete=kept delete=files-after-commit'; tx = 'C|C|C|R|C'; moved = 0 }
    'single-connection' = @{
        result = 'download=connection-held other=waited'; candidateResult = 'download=connection-free other=served'
        tx = 'C|C'; moved = 1
    }
    'start-refused'     = @{
        result = 'connection=busy first=saved retry=duplicate'
        candidateResult = 'connection=taken first=refused files=cleaned retry=saved'
        tx = 'C|R'; candidateTx = '-|C'; moved = 2
    }
}
$lookups = 'select:info_categories@rr,select:festival_info@rr'
$movedLookups = 'select:info_categories@auto,select:festival_info@auto'

function Read-I3Results([string]$Stage) {
    $candidate = $Stage -ceq 'candidate'
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^I3_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'I3_RESULT *')
    $isolated = "I3_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq 'I3_CONSTRAINTS fk=9 check=5 unique=9 triggers=7').Count -ne 1 -or
        @($lines -ceq "I3_RUN COMPLETE $($scenarios.Count)").Count -ne 1 -or $results.Count -ne $scenarios.Count -or
        @($lines -clike 'I3_RUN FAILED *').Count -or @($lines -clike 'I3_FAILED *').Count) {
        throw "$Stage incomplete or failed"
    }
    # The two observations behind the race and the connection results must be in the log exactly once per occurrence.
    $waits = @($lines -clike 'I3_LOCK_WAIT *')
    if ($waits.Count -ne 2 -or
        @($waits -cmatch '^I3_LOCK_WAIT festival_info\.uq_festival_info_source_content_year owner=first created-by=\S+$').Count -ne 2) {
        throw "$Stage unexpected lock waits"
    }
    $observed = @($lines -clike 'I3_OBSERVED *')
    $connection = if ($candidate) { 'served' } else { 'waited' }
    if ($observed.Count -ne 1 -or $observed[0] -cne "I3_OBSERVED single-connection other=$connection") {
        throw "$Stage unexpected connection use while downloading"
    }

    $cases = @{}
    foreach ($name in $scenarios.Keys) {
        $scenario = $scenarios[$name]
        $result = if ($candidate -and $scenario.candidateResult) { $scenario.candidateResult } else { $scenario.result }
        $tx = if ($candidate -and $scenario.candidateTx) { $scenario.candidateTx } else { $scenario.tx }
        $pattern = '^' + [regex]::Escape("I3_RESULT $name integrity=OK $result order=") + '(\S+)' +
            [regex]::Escape(" tx=$tx data=") + '([0-9a-f]{64}) sql=([0-9a-f]{64})$'
        $match = @($results | ForEach-Object { [regex]::Match($_, $pattern) } | Where-Object { $_.Success })
        if ($match.Count -ne 1) { throw "$Stage unexpected outcome or transactions for $name" }
        $order = $match[0].Groups[1].Value
        # A missing request must not pass as an equal, shorter trace.
        if ($order.Split('|').Count -ne $tx.Split('|').Count) { throw "$Stage unexpected request count for $name" }
        $cases[$name] = [pscustomobject]@{ Order = $order; Data = $match[0].Groups[2].Value; Sql = $match[0].Groups[3].Value }
    }
    [pscustomobject]@{ Engine = $engine[0]; Cases = $cases }
}

try {
    $baseline = Read-I3Results 'baseline'
    $candidate = Read-I3Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    $changed = @()
    foreach ($name in $scenarios.Keys) {
        $before = $baseline.Cases[$name]; $after = $candidate.Cases[$name]; $moved = $scenarios[$name].moved
        $expectedOrder = $before.Order
        if ($moved) {
            # The change must really be there in the baseline, so an old or a wrong bundle cannot pass as the baseline.
            if ([regex]::Matches($before.Order, [regex]::Escape($lookups)).Count -ne $moved) {
                throw "baseline does not look up inside the transaction in $name"
            }
            $expectedOrder = $before.Order.Replace($lookups, $movedLookups)
        }
        $sameSql = $before.Sql -ceq $after.Sql
        if ($name -ceq 'start-refused') {
            # The baseline saves first and refuses the retry. The candidate cannot start first and saves the retry.
            $requests = $expectedOrder.Split('|')
            if ($requests[1] -cne "$movedLookups=refused-DUPLICATE") { throw 'baseline retry differs in start-refused' }
            $expectedOrder = "$movedLookups=CannotCreateTransactionException|$($requests[0])"
            # Different requests are saved and refused here, so their fingerprints cannot be equal.
            $sameSql = $true
        }
        if ($after.Order -cne $expectedOrder -or $before.Data -cne $after.Data -or !$sameSql) { $changed += $name }
    }
    if ($changed.Count) { throw "Outcome, stored data, SQL or provider requests changed: $($changed -join ',')" }
    "I3_COMPARE MATCH $($scenarios.Count)"
    'I3_EXPECTED lookups=outside-transaction refusals=no-transaction download=no-connection failed-start=files-cleaned'
    'I3_VERDICT PASS'
    exit 0
} catch {
    "I3_COMPARE FAILED $($_.Exception.Message)"
    'I3_VERDICT FAIL'
    exit 1
}
