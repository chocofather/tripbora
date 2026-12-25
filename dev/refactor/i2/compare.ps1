param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('I2')][string]$Phase = 'I2'
)

$ErrorActionPreference = 'Stop'
$expected = [ordered]@{
    'manual-register'   = 'manual=saved import=saved rest=201'
    'kto-register'      = 'content=linked photos=with-destination'
    'wikidata-register' = 'translations=sourced photos=sourced'
    'reject'            = 'transactions=0 rows=unchanged files=unchanged'
    'saved-meanwhile'   = 'recheck=refused rows=unchanged files=cleaned'
    'bulk-import'       = 'items=own-transaction resend=skipped'
    'bulk-partial'      = 'steps=4 failed=rolled-back others=kept retry=missing-only'
    'kto-rollback'      = 'steps=4 rows=unchanged files=cleaned retry=ok'
    'wikidata-rollback' = 'steps=5 rows=unchanged files=cleaned retry=ok'
    'manual-rollback'   = 'steps=3 rows=unchanged files=cleaned retry=ok'
    'rest-rollback'     = 'steps=3 rows=unchanged files=cleaned retry=ok'
    'same-id-race'      = 'first=saved second=refused files=cleaned waits=2'
    'other-id-race'     = 'both=saved waits=0'
}
# Requests per scenario. A missing request must not pass as an equal, shorter trace.
$requests = @{
    'manual-register' = 3; 'kto-register' = 2; 'wikidata-register' = 2; 'reject' = 9; 'saved-meanwhile' = 3; 'bulk-import' = 2
    'bulk-partial' = 8; 'kto-rollback' = 5; 'wikidata-rollback' = 6; 'manual-rollback' = 4; 'rest-rollback' = 4
    'same-id-race' = 4; 'other-id-race' = 2
}

function Read-I2Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^I2_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'I2_RESULT *')
    $isolated = "I2_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq 'I2_CONSTRAINTS fk=10 check=3 unique=8 triggers=4').Count -ne 1 -or
        @($lines -ceq "I2_RUN COMPLETE $($expected.Count)").Count -ne 1 -or $results.Count -ne $expected.Count -or
        @($lines -clike 'I2_RUN FAILED *').Count -or @($lines -clike 'I2_FAILED *').Count) {
        throw "$Stage incomplete or failed"
    }

    $cases = @{}
    foreach ($name in $expected.Keys) {
        $prefix = [regex]::Escape("I2_RESULT $name integrity=OK $($expected[$name]) order=")
        $match = @($results -cmatch "^$prefix\S+ data=[0-9a-f]{64} sql=[0-9a-f]{64}$")
        if ($match.Count -ne 1) { throw "$Stage unexpected outcome for $name" }
        $order = ($match[0] -creplace "^$prefix", '') -creplace ' data=.*$', ''
        if ($order.Split('|').Count -ne $requests[$name]) { throw "$Stage unexpected request count for $name" }
        $cases[$name] = $match[0]
    }
    [pscustomobject]@{ Engine = $engine[0]; Cases = $cases }
}

try {
    $baseline = Read-I2Results 'baseline'
    $candidate = Read-I2Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    $changed = @($expected.Keys | Where-Object { $baseline.Cases[$_] -cne $candidate.Cases[$_] })
    if ($changed.Count) { throw "Outcome, stored data, SQL or provider requests changed: $($changed -join ',')" }
    "I2_COMPARE MATCH $($expected.Count)"
    'I2_VERDICT PASS'
    exit 0
} catch {
    "I2_COMPARE FAILED $($_.Exception.Message)"
    'I2_VERDICT FAIL'
    exit 1
}
