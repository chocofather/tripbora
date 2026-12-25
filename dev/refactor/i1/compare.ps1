param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('I1')][string]$Phase = 'I1'
)

$ErrorActionPreference = 'Stop'
$expected = [ordered]@{
    'kto-add'             = 'sources=stored main=moved main=kept'
    'commons-add'         = 'sources=stored main=moved main=first'
    'pixabay-add'         = 'sources=stored main=kept main=first'
    'reject'              = 'transactions=0 rows=unchanged files=unchanged'
    'missing-destination' = 'rows=unchanged files=cleaned'
    'kto-rollback'        = 'steps=3 rows=unchanged files=cleaned retry=ok'
    'commons-rollback'    = 'steps=3 rows=unchanged files=cleaned retry=ok'
    'pixabay-rollback'    = 'steps=3 rows=unchanged files=cleaned retry=ok'
    'same-photo-race'     = 'first=saved second=rejected files=cleaned waits=2'
    'mixed-race'          = 'both=saved order=sequential main=one waits=1'
    'kto-unlocked'        = 'duplicate=saved order=shared waits=0'
}
# Requests per scenario. A missing request must not pass as an equal, shorter trace.
$requests = @{
    'kto-add' = 2; 'commons-add' = 2; 'pixabay-add' = 2; 'reject' = 7; 'missing-destination' = 2; 'kto-rollback' = 4
    'commons-rollback' = 4; 'pixabay-rollback' = 4; 'same-photo-race' = 4; 'mixed-race' = 2; 'kto-unlocked' = 2
}

function Read-I1Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^I1_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'I1_RESULT *')
    $isolated = "I1_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq 'I1_CONSTRAINTS fk=4 check=2 unique=4 triggers=2').Count -ne 1 -or
        @($lines -ceq "I1_RUN COMPLETE $($expected.Count)").Count -ne 1 -or $results.Count -ne $expected.Count -or
        @($lines -clike 'I1_RUN FAILED *').Count -or @($lines -clike 'I1_FAILED *').Count) {
        throw "$Stage incomplete or failed"
    }

    $cases = @{}
    foreach ($name in $expected.Keys) {
        $prefix = [regex]::Escape("I1_RESULT $name integrity=OK $($expected[$name]) order=")
        $match = @($results -cmatch "^$prefix\S+ data=[0-9a-f]{64} sql=[0-9a-f]{64}$")
        if ($match.Count -ne 1) { throw "$Stage unexpected outcome for $name" }
        # The result text may itself contain order=, so remove exactly the expected prefix.
        $order = ($match[0] -creplace "^$prefix", '') -creplace ' data=.*$', ''
        if ($order.Split('|').Count -ne $requests[$name]) { throw "$Stage unexpected request count for $name" }
        $cases[$name] = $match[0]
    }
    [pscustomobject]@{ Engine = $engine[0]; Cases = $cases }
}

try {
    $baseline = Read-I1Results 'baseline'
    $candidate = Read-I1Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    $changed = @($expected.Keys | Where-Object { $baseline.Cases[$_] -cne $candidate.Cases[$_] })
    if ($changed.Count) { throw "Outcome, stored data, SQL or provider requests changed: $($changed -join ',')" }
    "I1_COMPARE MATCH $($expected.Count)"
    'I1_VERDICT PASS'
    exit 0
} catch {
    "I1_COMPARE FAILED $($_.Exception.Message)"
    'I1_VERDICT FAIL'
    exit 1
}
