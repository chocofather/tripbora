param([Parameter(Mandatory = $true)][string]$ResultsDirectory)

$ErrorActionPreference = 'Stop'
$expected = [ordered]@{
    'single'             = 'commit tx=0 beforeCommit=true detail=cleaned'
    'bulk'               = 'commit tx=0 beforeCommit=true detail=cleaned'
    'stop-rollback'      = 'stop-rollback tx=1 beforeCommit=false detail=preserved'
    'bulk-late-rollback' = 'late-rollback tx=1 beforeCommit=false detail=preserved'
    'file-failure'       = 'commit tx=0 beforeCommit=true detail=destination-retained'
    'delete-delete'      = 'waited-then-(commit tx=0 beforeCommit=true|stale-stop-rollback tx=1 beforeCommit=false) detail=lead-0-\S+'
    'edit-delete'        = 'waited-then-commit tx=0 beforeCommit=true detail=lead-0-\S+'
}

function Read-X1Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^X1_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'X1_RESULT *')
    $isolated = "X1_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq 'X1_RUN COMPLETE 7').Count -ne 1 -or $results.Count -ne $expected.Count -or
        @($lines -clike 'X1_RUN FAILED *').Count -gt 0) {
        throw "$Stage incomplete or failed"
    }
    $cases = @{}
    foreach ($name in $expected.Keys) {
        $rows = @($results -cmatch "^X1_RESULT $name integrity=OK outcome=$($expected[$name]) sql=\S+$")
        if ($rows.Count -ne 1) { throw "$Stage invalid result for $name" }
        $cases[$name] = $rows[0]
    }
    [pscustomobject]@{ Engine = $engine[0]; Cases = $cases }
}

try {
    $baseline = Read-X1Results 'baseline'
    $candidate = Read-X1Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    $changed = @($expected.Keys | Where-Object { $baseline.Cases[$_] -cne $candidate.Cases[$_] })
    if ($changed.Count) { throw "Outcome or SQL trace changed: $($changed -join ',')" }
    'X1_COMPARE MATCH 7'
    'X1_VERDICT PASS'
    exit 0
} catch {
    "X1_COMPARE FAILED $($_.Exception.Message)"
    'X1_VERDICT FAIL'
    exit 1
}
