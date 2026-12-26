param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('T1')][string]$Phase = 'T1'
)

$ErrorActionPreference = 'Stop'
# answer: HTTP status or result of each request. tx: C commit, R rollback, - no transaction. messages: STOMP messages
# sent by each request. T1 only moves classes, so every value must be identical in both stages.
$scenarios = [ordered]@{
    'import-success'  = @{ result = 'days=mapped order=kept text=copied source=unchanged messages=none'; answer = '201|201|OK'; tx = 'C|C|C'; messages = '0|0|0' }
    'import-refused'  = @{ result = 'draft=hidden=deleted=missing=short rows=unchanged retry=ok'; answer = '400|400|400|400|400|201'; tx = 'R|R|R|R|R|C'; messages = '0|0|0|0|0|0' }
    'token'           = @{ result = 'repeat=same-plan form=shared other-user=other-course=refused'; answer = '201|201|400|400|OK|400'; tx = 'C|-|-|-|-|-'; messages = '0|0|0|0|0|0' }
    'double-submit'   = @{ result = 'second=waited plans=1'; answer = '201|201'; tx = 'C|-'; messages = '0|0' }
    'rollback'        = @{ result = 'steps=6 rows=unchanged retry=same-token'; answer = '500|500|500|500|500|500|201'; tx = 'R|R|R|R|R|R|C'; messages = '0|0|0|0|0|0|0' }
    'consistent-read' = @{ result = 'edited-meanwhile=old-version next=new-version'; answer = '201|201'; tx = 'C|C'; messages = '0|0' }
    'same-version'    = @{ result = 'first=saved second=conflict waits=1'; answer = 'OK|CONFLICT'; tx = 'C|R'; messages = '1|0' }
    'access'          = @{
        result = 'stranger=left=removed=refused owner=moved session=closed'; tx = 'R|R|C|R|C|R|C|C|R|R|R|C|R|C|R'
        answer = '404|404|OK|404|OK|404|OK|OK|404|INVALID:membership|404|OK|404|OK|INVALID:invitation'
        messages = '0|0|1|0|3|0|1|1|0|0|0|1|0|0|0'
    }
    'after-commit'    = @{ result = 'message=after-commit rollback=silent completed=read-only'; answer = 'OK|SQL1644|SQL1644|SQL1644|OK|404'; tx = 'C|R|R|R|C|R'; messages = '1|0|0|0|1|0' }
    # Existing behaviour that is left for Phase 09. It only has to be the same in both stages.
    'known-risks'     = @{ result = 'observed=5' }
}
$observations = 'hidden-destination copied=name,short-description$', 'finalize-edit late=\S+ early=OK edit-in-final=\d+$',
    'join-capacity late=\S+ early=OK active=\d+$', 'join-disabled late=\S+ early=OK active=\d+$',
    'removed-write late=\S+ early=OK items=\d+$', 'add-order late=\S+ early=OK duplicate-orders=\d+$'

function Read-T1Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^T1_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'T1_RESULT *')
    if ($engine.Count -ne 1 -or
        @($lines -ceq "T1_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only").Count -ne 1 -or
        @($lines -ceq 'T1_CONSTRAINTS fk=38 check=22 unique=23 triggers=8').Count -ne 1 -or
        @($lines -ceq "T1_RUN COMPLETE $($scenarios.Count)").Count -ne 1 -or $results.Count -ne $scenarios.Count -or
        @($lines -clike 'T1_RUN FAILED *').Count -or @($lines -clike 'T1_FAILED *').Count) {
        throw "$Stage incomplete or failed"
    }
    $waits = @($lines -clike 'T1_LOCK_WAIT *')
    if ($waits.Count -ne 1 -or $waits[0] -cne 'T1_LOCK_WAIT travel_plans.PRIMARY owner=first') { throw "$Stage unexpected lock wait" }
    $observed = @($lines -clike 'T1_OBSERVED *')
    if ($observed.Count -ne $observations.Count) { throw "$Stage missing observations" }
    for ($index = 0; $index -lt $observations.Count; $index++) {
        if ($observed[$index] -cnotmatch "^T1_OBSERVED $($observations[$index])") { throw "$Stage unexpected observation: $($observed[$index])" }
    }

    $cases = @{}
    foreach ($name in $scenarios.Keys) {
        $scenario = $scenarios[$name]
        $prefix = '^' + [regex]::Escape("T1_RESULT $name integrity=OK $($scenario.result) ")
        $match = @($results | ForEach-Object {
            [regex]::Match($_, $prefix + '(answer=(\S+) tx=(\S+) messages=(\S+) order=(\S+) data=[0-9a-f]{64} sql=[0-9a-f]{64} reply=[0-9a-f]{64} sent=[0-9a-f]{64})$')
        } | Where-Object { $_.Success })
        if ($match.Count -ne 1) { throw "$Stage unexpected result for $name" }
        $group = $match[0].Groups
        # A missing request must not pass as an equal, shorter trace.
        $requests = $group[2].Value.Split('|').Count
        foreach ($index in 3, 4, 5) {
            if ($group[$index].Value.Split('|').Count -ne $requests) { throw "$Stage unexpected request count for $name" }
        }
        if ($scenario.answer -and ($group[2].Value -cne $scenario.answer -or $group[3].Value -cne $scenario.tx -or
            $group[4].Value -cne $scenario.messages)) { throw "$Stage unexpected answer for $name" }
        $cases[$name] = $group[1].Value
    }
    [pscustomobject]@{ Engine = $engine[0]; Observed = $observed; Cases = $cases }
}

try {
    $baseline = Read-T1Results 'baseline'
    $candidate = Read-T1Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    if (($baseline.Observed -join "`n") -cne ($candidate.Observed -join "`n")) { throw 'Observations differ' }
    $changed = @($scenarios.Keys | Where-Object { $baseline.Cases[$_] -cne $candidate.Cases[$_] })
    if ($changed.Count) { throw "Answers, data, SQL or messages changed: $($changed -join ',')" }

    $candidate.Observed
    "T1_COMPARE MATCH $($scenarios.Count)"
    'T1_VERDICT PASS'
    exit 0
} catch {
    "T1_COMPARE FAILED $($_.Exception.Message)"
    'T1_VERDICT FAIL'
    exit 1
}
