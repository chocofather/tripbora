param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('I4')][string]$Phase = 'I4'
)

$ErrorActionPreference = 'Stop'
# answer: status shown to the administrator, one entry per request. tx: C commit, R rollback, ? connection lost,
# - no transaction. The stored data, SQL and every other part of the reply must be identical in both stages.
# candidateAnswer: the only accepted differences. In the lost-* and commit-* scenarios the first half goes through
# HikariCP and the second half connects directly.
$saved = 'UPDATED'
$scenarios = [ordered]@{
    'selected-merge'    = @{ result = 'selected=saved others=kept wikipedia=marked first-protection=kept'; answer = 'UPDATED|UPDATED|UPDATED'; tx = 'C|-|C' }
    'info-types'        = @{ result = 'types=6 info=created original=copied-to-ko'; answer = (@($saved) * 6) -join '|'; tx = 'C|C|C|C|C|C' }
    'relations'         = @{ result = 'add=kept-existing replace=removed-others main=moved'; answer = 'UPDATED|UPDATED'; tx = 'C|C' }
    'region-place'      = @{ result = 'region=moved place-id=saved coordinates=paired'; answer = 'UPDATED'; tx = 'C' }
    'rollback'          = @{ result = 'steps=10 rows=unchanged retry=ok'; answer = ((@('FAILED') * 10) + $saved) -join '|'; tx = ((@('R') * 10) + 'C') -join '|' }
    'partial'           = @{ result = 'failed=rolled-back others=kept retry=missing-only'; answer = 'UPDATED|FAILED|UPDATED|UPDATED'; tx = 'C|R|C|C' }
    'conflict'          = @{
        result = 'value=conflict protection=conflict deleted=conflict ticket=single-use'
        answer = 'CONFLICT|CONFLICT|CONFLICT|INVALID|INVALID|UPDATED|INVALID'; tx = 'R|R|R|-|-|C|-'
    }
    'same-race'         = @{ result = 'first=saved second=conflict waits=1'; answer = 'UPDATED|CONFLICT'; tx = 'C|R' }
    # Existing behaviour that is left for Phase 09. The observed values only have to be the same in both stages.
    'other-race'        = @{ result = 'destinations=separate observed=2' }
    'lost-write'        = @{
        result = 'rows=unchanged retry=ok'; tx = '?|-|-|C|?|-|-|C'
        answer = 'UNKNOWN|UNKNOWN|INVALID|UPDATED|FAILED|FAILED|INVALID|UPDATED'
        candidateAnswer = 'FAILED|FAILED|INVALID|UPDATED|FAILED|FAILED|INVALID|UPDATED'
    }
    'commit-not-sent'   = @{
        result = 'rows=unchanged retry=ok'; tx = '?|-|-|C|?|-|-|C'
        answer = 'UNKNOWN|UNKNOWN|INVALID|UPDATED|FAILED|FAILED|INVALID|UPDATED'
        candidateAnswer = 'UNKNOWN|UNKNOWN|INVALID|UPDATED|UNKNOWN|UNKNOWN|INVALID|UPDATED'
    }
    'commit-unanswered' = @{
        result = 'rows=committed-once retry=nothing-left'; tx = '?|-|-|?|-|-'
        answer = 'UNKNOWN|UNKNOWN|INVALID|FAILED|FAILED|INVALID'
        candidateAnswer = 'UNKNOWN|UNKNOWN|INVALID|UNKNOWN|UNKNOWN|INVALID'
    }
}

function Read-I4Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^I4_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'I4_RESULT *')
    if ($engine.Count -ne 1 -or
        @($lines -ceq "I4_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only").Count -ne 1 -or
        @($lines -ceq 'I4_CONSTRAINTS fk=31 check=3 unique=14 triggers=9').Count -ne 1 -or
        @($lines -ceq "I4_RUN COMPLETE $($scenarios.Count)").Count -ne 1 -or $results.Count -ne $scenarios.Count -or
        @($lines -clike 'I4_RUN FAILED *').Count -or @($lines -clike 'I4_FAILED *').Count) {
        throw "$Stage incomplete or failed"
    }
    $waits = @($lines -clike 'I4_LOCK_WAIT *')
    $observed = @($lines -clike 'I4_OBSERVED *')
    if (!$waits.Count -or $waits[0] -cne 'I4_LOCK_WAIT destinations.PRIMARY owner=first') { throw "$Stage unexpected lock wait" }
    if ($observed.Count -ne 2 -or $observed[0] -cnotmatch '^I4_OBSERVED other-race same-region wait=\S+ second=UPDATED$' -or
        $observed[1] -cnotmatch '^I4_OBSERVED other-race same-place-id wait=\S+ second=\S+$') { throw "$Stage missing observations" }

    $cases = @{}
    foreach ($name in $scenarios.Keys) {
        $prefix = '^' + [regex]::Escape("I4_RESULT $name integrity=OK $($scenarios[$name].result) ")
        $match = @($results | ForEach-Object {
            [regex]::Match($_, $prefix + 'answer=(\S+) tx=(\S+) order=(\S+) data=([0-9a-f]{64}) sql=([0-9a-f]{64}) reply=([0-9a-f]{64})$')
        } | Where-Object { $_.Success })
        if ($match.Count -ne 1) { throw "$Stage unexpected result for $name" }
        $group = $match[0].Groups
        # A missing request must not pass as an equal, shorter trace.
        $requests = $group[1].Value.Split('|').Count
        if ($group[2].Value.Split('|').Count -ne $requests -or $group[3].Value.Split('|').Count -ne $requests) {
            throw "$Stage unexpected request count for $name"
        }
        $cases[$name] = [pscustomobject]@{
            Answer = $group[1].Value; Tx = $group[2].Value; Order = $group[3].Value
            Data = $group[4].Value; Sql = $group[5].Value; Reply = $group[6].Value
        }
    }
    [pscustomobject]@{ Engine = $engine[0]; Waits = $waits -join "`n"; Observed = $observed -join "`n"; Cases = $cases }
}

try {
    $baseline = Read-I4Results 'baseline'
    $candidate = Read-I4Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    if ($baseline.Waits -cne $candidate.Waits -or $baseline.Observed -cne $candidate.Observed) { throw 'Waits or observations differ' }

    # 1. What MySQL stored and how it was written.
    $changed = @($scenarios.Keys | Where-Object {
        $before = $baseline.Cases[$_]; $after = $candidate.Cases[$_]; $tx = $scenarios[$_].tx
        $before.Data -cne $after.Data -or $before.Sql -cne $after.Sql -or $before.Order -cne $after.Order -or
            $before.Tx -cne $after.Tx -or ($tx -and $before.Tx -cne $tx)
    })
    if ($changed.Count) { throw "Stored data, SQL or transactions changed: $($changed -join ',')" }

    # 2. What the administrator is told. The baseline must really show the old answers, so a wrong bundle cannot pass.
    $wrong = @($scenarios.Keys | Where-Object {
        $scenario = $scenarios[$_]; $before = $baseline.Cases[$_]; $after = $candidate.Cases[$_]
        $expected = if ($scenario.candidateAnswer) { $scenario.candidateAnswer } else { $before.Answer }
        ($scenario.answer -and $before.Answer -cne $scenario.answer) -or $after.Answer -cne $expected -or $before.Reply -cne $after.Reply
    })
    if ($wrong.Count) { throw "Answers differ from the approved change: $($wrong -join ',')" }

    $answers = @($scenarios.Keys | Where-Object { $scenarios[$_].candidateAnswer })
    "I4_DATA SAME $($scenarios.Count)"
    "I4_ANSWERS CHANGED $($answers -join ',') others=same"
    $candidate.Observed.Split("`n")
    "I4_COMPARE MATCH $($scenarios.Count)"
    'I4_VERDICT PASS'
    exit 0
} catch {
    "I4_COMPARE FAILED $($_.Exception.Message)"
    'I4_VERDICT FAIL'
    exit 1
}
