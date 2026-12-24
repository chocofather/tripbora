param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('X3')][string]$Phase = 'X3'
)

$ErrorActionPreference = 'Stop'
$expected = [ordered]@{
    'full-purge'        = 'cleanup=all tombstone=anonymous others=unchanged again=skipped'
    'preserve'          = 'consents=kept content=kept inquiries=kept shared-covers=kept'
    'photo-revoke'      = 'none=kept pending=revoked approved=revoked rejected=revoked licensed=revoked withdrawn-time=kept'
    'like-counter'      = 'decrement=ok floor=0 others=kept'
    'file-tasks'        = 'kinds=5 duplicate=once unmanaged=rejected shared-photo=excluded'
    'social-options'    = 'kakao=unlink others=none reauthenticated=suppressed blank=none'
    'job-reuse'         = 'leftover=reused stale-tasks=replaced no-task=completed'
    'step-rollback'     = 'steps=15 rows=unchanged files=unchanged still-due=yes retry=ok'
    'finalize-rollback' = 'zero-rows=rolled-back still-due=yes retry=ok'
    'recovery-race'     = 'recovery-first=restored purge-first=purged waits=2'
    'purge-race'        = 'same-member=once different-members=one-deadlock victim=rolled-back retry=ok'
    'post-commit-files' = 'before-commit=kept after-commit=deleted failure=retried missing=done unlink=pending'
}
# Requests per scenario. A missing request must not pass as an equal, shorter trace.
$requests = @{
    'full-purge' = 2; 'preserve' = 1; 'photo-revoke' = 1; 'like-counter' = 1; 'file-tasks' = 1; 'social-options' = 4
    'job-reuse' = 2; 'step-rollback' = 16; 'finalize-rollback' = 2; 'recovery-race' = 4; 'purge-race' = 5
    'post-commit-files' = 7
}

function Read-X3Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^X3_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'X3_RESULT *')
    $isolated = "X3_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq 'X3_CONSTRAINTS fk=49 check=50 unique=18 triggers=16').Count -ne 1 -or
        @($lines -ceq "X3_RUN COMPLETE $($expected.Count)").Count -ne 1 -or $results.Count -ne $expected.Count -or
        @($lines -clike 'X3_RUN FAILED *').Count -or @($lines -clike 'X3_FAILED *').Count) {
        throw "$Stage incomplete or failed"
    }

    $cases = @{}
    foreach ($name in $expected.Keys) {
        $prefix = [regex]::Escape("X3_RESULT $name integrity=OK $($expected[$name]) order=")
        $match = @($results -cmatch "^$prefix\S+ data=[0-9a-f]{64} sql=[0-9a-f]{64}$")
        if ($match.Count -ne 1) { throw "$Stage unexpected outcome for $name" }
        $order = ($match[0] -creplace '^.* order=', '') -creplace ' data=.*$', ''
        if ($order.Split('|').Count -ne $requests[$name]) { throw "$Stage unexpected request count for $name" }
        $cases[$name] = $match[0]
    }
    [pscustomobject]@{ Engine = $engine[0]; Cases = $cases }
}

try {
    $baseline = Read-X3Results 'baseline'
    $candidate = Read-X3Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    $changed = @($expected.Keys | Where-Object { $baseline.Cases[$_] -cne $candidate.Cases[$_] })
    if ($changed.Count) { throw "Outcome, stored data or SQL trace changed: $($changed -join ',')" }
    "X3_COMPARE MATCH $($expected.Count)"
    'X3_VERDICT PASS'
    exit 0
} catch {
    "X3_COMPARE FAILED $($_.Exception.Message)"
    'X3_VERDICT FAIL'
    exit 1
}
