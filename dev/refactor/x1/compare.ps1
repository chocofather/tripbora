param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('X1', 'X2')][string]$Phase = 'X1'
)

$ErrorActionPreference = 'Stop'
$Phase = $Phase.ToUpperInvariant()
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
    $engine = @($lines -cmatch "^${Phase}_DB 9\.2\.0\S* REPEATABLE-READ$")
    $results = @($lines -clike "${Phase}_RESULT *")
    $isolated = "${Phase}_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq "${Phase}_RUN COMPLETE 7").Count -ne 1 -or $results.Count -ne $expected.Count -or
        @($lines -clike "${Phase}_RUN FAILED *").Count -gt 0) {
        throw "$Stage incomplete or failed"
    }
    if ($Phase -eq 'X2' -and
        @($lines -ceq 'X2_BOOKMARKS users=3 other-types=COURSE,POST bulk-rollback=preserved').Count -ne 1) {
        throw "$Stage missing X2 bookmark integrity"
    }
    $cases = @{}
    foreach ($name in $expected.Keys) {
        $rows = @($results -cmatch "^${Phase}_RESULT $name integrity=OK outcome=$($expected[$name]) sql=\S+$")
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
    "${Phase}_COMPARE MATCH 7"
    "${Phase}_VERDICT PASS"
    exit 0
} catch {
    "${Phase}_COMPARE FAILED $($_.Exception.Message)"
    "${Phase}_VERDICT FAIL"
    exit 1
}
