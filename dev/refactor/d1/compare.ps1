param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('D1')][string]$Phase = 'D1'
)

$ErrorActionPreference = 'Stop'
$expected = [ordered]@{
    'register'            = 'items=2 creator=member shared-photos=1 sources=kept'
    'register-rejected'   = '404=4 401=1 409=1 400=3 rows=unchanged files=unchanged'
    'register-rollback'   = 'first-photo=clean later-photo=clean element=clean missing-file=clean retry=ok'
    'report'              = 'stored=4 duplicate=rejected concurrent=serialized missing-member=fk'
    'withdrawn-reporter'  = 'deleted=fallback blank=fallback pending=nickname process=ok'
    'admin-access'        = '403=16 rows=unchanged files=unchanged'
    'moderation-states'   = 'processed=5 restored=3 refused=6 history=8'
    'moderation-rollback' = 'item=kept photo=kept report=pending restore=kept retry=ok'
    'admin-race'          = 'processed-once=ok same-cover=once report=unavailable restore=once deadlocks=0'
    'account-status'      = 'members=allowed admins=allowed restricted-user=403 accounts=unchanged'
}
# Requests per scenario. A missing request must not pass as an equal, shorter trace.
$requests = @{
    'register' = 2; 'register-rejected' = 9; 'register-rollback' = 5; 'report' = 11; 'withdrawn-reporter' = 6
    'admin-access' = 16; 'moderation-states' = 14; 'moderation-rollback' = 8; 'admin-race' = 10; 'account-status' = 8
}

function Read-D1Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^D1_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'D1_RESULT *')
    $isolated = "D1_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq 'D1_CONSTRAINTS fk=17 check=30 unique=7 triggers=4').Count -ne 1 -or
        @($lines -ceq "D1_RUN COMPLETE $($expected.Count)").Count -ne 1 -or $results.Count -ne $expected.Count -or
        @($lines -clike 'D1_RUN FAILED *').Count) {
        throw "$Stage incomplete or failed"
    }

    $cases = @{}
    foreach ($name in $expected.Keys) {
        $prefix = [regex]::Escape("D1_RESULT $name integrity=OK $($expected[$name]) order=")
        $match = @($results -cmatch "^$prefix\S+ data=[0-9a-f]{64} sql=[0-9a-f]{64}$")
        if ($match.Count -ne 1) { throw "$Stage unexpected outcome for $name" }
        $order = ($match[0] -creplace '^.* order=', '') -creplace ' data=.*$', ''
        if ($order.Split('|').Count -ne $requests[$name]) { throw "$Stage unexpected request count for $name" }
        $cases[$name] = $match[0]
    }
    [pscustomobject]@{ Engine = $engine[0]; Cases = $cases }
}

try {
    $baseline = Read-D1Results 'baseline'
    $candidate = Read-D1Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    $changed = @($expected.Keys | Where-Object { $baseline.Cases[$_] -cne $candidate.Cases[$_] })
    if ($changed.Count) { throw "Outcome, stored data or SQL trace changed: $($changed -join ',')" }
    "D1_COMPARE MATCH $($expected.Count)"
    'D1_VERDICT PASS'
    exit 0
} catch {
    "D1_COMPARE FAILED $($_.Exception.Message)"
    'D1_VERDICT FAIL'
    exit 1
}
