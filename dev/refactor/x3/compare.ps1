param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('X3', 'X4')][string]$Phase = 'X3'
)

$ErrorActionPreference = 'Stop'
$Phase = $Phase.ToUpperInvariant()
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
if ($Phase -eq 'X4') {
    # X4는 X3 시나리오를 모두 다시 실행하고 실제 진입점과 일기 사진 삭제 실패를 더 확인한다.
    $expected['grace-access'] = 'in-grace=kept expired=purged reauthenticated-kakao=no-unlink active=untouched again=not-pending'
    $expected['grace-rollback'] = 'failure=rolled-back access=ended still-due=yes retry=ok'
    $expected['batch-isolation'] = 'failed-member=rolled-back others=purged next-run=ok'
    $expected['diary-file-retry'] = 'failure=retried legacy-copy=deleted backoff=5m job=completed'
    $expected['diary-file-exhausted'] = 'attempts=10 backoff=policy task=failed job=db-done'
    $requests += @{
        'grace-access' = 5; 'grace-rollback' = 2; 'batch-isolation' = 2; 'diary-file-retry' = 4; 'diary-file-exhausted' = 12
    }
}

function Read-X3Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch "^${Phase}_DB 9\.2\.0\S* REPEATABLE-READ$")
    $results = @($lines -clike "${Phase}_RESULT *")
    $isolated = "${Phase}_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq "${Phase}_CONSTRAINTS fk=49 check=50 unique=18 triggers=16").Count -ne 1 -or
        @($lines -ceq "${Phase}_RUN COMPLETE $($expected.Count)").Count -ne 1 -or $results.Count -ne $expected.Count -or
        @($lines -clike "${Phase}_RUN FAILED *").Count -or @($lines -clike "${Phase}_FAILED *").Count) {
        throw "$Stage incomplete or failed"
    }

    $cases = @{}
    foreach ($name in $expected.Keys) {
        $prefix = [regex]::Escape("${Phase}_RESULT $name integrity=OK $($expected[$name]) order=")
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
    "${Phase}_COMPARE MATCH $($expected.Count)"
    "${Phase}_VERDICT PASS"
    exit 0
} catch {
    "${Phase}_COMPARE FAILED $($_.Exception.Message)"
    "${Phase}_VERDICT FAIL"
    exit 1
}
