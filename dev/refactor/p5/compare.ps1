param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('P5')][string]$Phase = 'P5'
)

$ErrorActionPreference = 'Stop'
$expected = [ordered]@{
    'list-display'         = 'own=marked others=unmarked other-types=unmarked guest=no-query festival=marked'
    'detail-display'       = 'own=marked guest=unmarked views=counted hidden=404 wrong-screen=404'
    'bookmark-write'       = 'add=once remove=once hidden=404 missing=404 views=kept'
    'info-delete'          = 'bookmarks=deleted article=deleted files=after-commit shared-image=kept'
    'festival-delete'      = 'bookmarks=deleted article=deleted files=after-commit'
    'delete-reject'        = 'wrong-type=404 missing=404 rows=unchanged files=unchanged'
    'info-rollback'        = 'steps=3 rows=unchanged files=unchanged retry=ok'
    'festival-rollback'    = 'steps=3 rows=unchanged files=unchanged retry=ok'
    'bookmark-delete-race' = 'bookmark-first=deleted delete-first=404 orphans=0 waits=4'
    'concurrent-delete'    = 'first=deleted second=404 waits=2'
    'neighbour-bookmark'   = 'neighbour=saved deleted=gone'
    'mypage'               = 'deleted=removed hidden=removed count=matches'
}
# Requests per scenario. A missing request must not pass as an equal, shorter trace.
$requests = @{
    'list-display' = 5; 'detail-display' = 6; 'bookmark-write' = 6; 'info-delete' = 2; 'festival-delete' = 1
    'delete-reject' = 3; 'info-rollback' = 4; 'festival-rollback' = 4; 'bookmark-delete-race' = 8
    'concurrent-delete' = 4; 'neighbour-bookmark' = 4; 'mypage' = 6
}

function Read-P5Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^P5_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'P5_RESULT *')
    $isolated = "P5_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq 'P5_CONSTRAINTS fk=9 check=5 unique=9 triggers=2').Count -ne 1 -or
        @($lines -ceq "P5_RUN COMPLETE $($expected.Count)").Count -ne 1 -or $results.Count -ne $expected.Count -or
        @($lines -clike 'P5_RUN FAILED *').Count -or @($lines -clike 'P5_FAILED *').Count) {
        throw "$Stage incomplete or failed"
    }

    $cases = @{}
    foreach ($name in $expected.Keys) {
        $prefix = [regex]::Escape("P5_RESULT $name integrity=OK $($expected[$name]) order=")
        $match = @($results -cmatch "^$prefix\S+ data=[0-9a-f]{64} sql=[0-9a-f]{64}$")
        if ($match.Count -ne 1) { throw "$Stage unexpected outcome for $name" }
        $order = ($match[0] -creplace '^.* order=', '') -creplace ' data=.*$', ''
        if ($order.Split('|').Count -ne $requests[$name]) { throw "$Stage unexpected request count for $name" }
        $cases[$name] = $match[0]
    }
    [pscustomobject]@{ Engine = $engine[0]; Cases = $cases }
}

try {
    $baseline = Read-P5Results 'baseline'
    $candidate = Read-P5Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    $changed = @($expected.Keys | Where-Object { $baseline.Cases[$_] -cne $candidate.Cases[$_] })
    if ($changed.Count) { throw "Outcome, stored data or SQL trace changed: $($changed -join ',')" }
    "P5_COMPARE MATCH $($expected.Count)"
    'P5_VERDICT PASS'
    exit 0
} catch {
    "P5_COMPARE FAILED $($_.Exception.Message)"
    'P5_VERDICT FAIL'
    exit 1
}
