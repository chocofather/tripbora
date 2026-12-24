param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('P2')][string]$Phase = 'P2'
)

$ErrorActionPreference = 'Stop'
$expected = [ordered]@{
    'withdraw-scope'  = 'routes=3 revoked=legacy-only gallery=hidden files=kept'
    'withdraw-repeat' = 'proofs=1 photos=unchanged concurrent=serialized'
    'revoke-failure'  = 'proof=rolled-back photos=unchanged retry=ok'
    'approve-race'    = 'withdraw-first=409 approve-first=revoked deadlocks=0'
    'upload-race'     = 'legacy=revoked new=pending accepted=after-lock deadlocks=0'
    'rejected'        = 'requests=14 rows=unchanged files=unchanged'
    'photo-files'     = 'delete=committed rollback=kept failed-upload=clean orphan=removed'
}
# Requests per scenario. A missing request must not pass as an equal, shorter trace.
$requests = @{
    'withdraw-scope' = 3; 'withdraw-repeat' = 5; 'revoke-failure' = 4; 'approve-race' = 4
    'upload-race' = 4; 'rejected' = 14; 'photo-files' = 5
}

function Read-P2Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^P2_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'P2_RESULT *')
    $isolated = "P2_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq "P2_RUN COMPLETE $($expected.Count)").Count -ne 1 -or $results.Count -ne $expected.Count -or
        @($lines -clike 'P2_RUN FAILED *').Count) {
        throw "$Stage incomplete or failed"
    }

    $cases = @{}
    foreach ($name in $expected.Keys) {
        $prefix = [regex]::Escape("P2_RESULT $name integrity=OK $($expected[$name]) order=")
        $match = @($results -cmatch "^$prefix\S+ sql=[0-9a-f]{64}$")
        if ($match.Count -ne 1) { throw "$Stage unexpected outcome for $name" }
        $order = ($match[0] -creplace '^.* order=', '') -creplace ' sql=.*$', ''
        if ($order.Split('|').Count -ne $requests[$name]) { throw "$Stage unexpected request count for $name" }
        $cases[$name] = $match[0]
    }
    [pscustomobject]@{ Engine = $engine[0]; Cases = $cases }
}

try {
    $baseline = Read-P2Results 'baseline'
    $candidate = Read-P2Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    $changed = @($expected.Keys | Where-Object { $baseline.Cases[$_] -cne $candidate.Cases[$_] })
    if ($changed.Count) { throw "Outcome or SQL trace changed: $($changed -join ',')" }
    'P2_COMPARE MATCH 7'
    'P2_VERDICT PASS'
    exit 0
} catch {
    "P2_COMPARE FAILED $($_.Exception.Message)"
    'P2_VERDICT FAIL'
    exit 1
}
