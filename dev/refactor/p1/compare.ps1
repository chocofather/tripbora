param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('P1')][string]$Phase = 'P1'
)

$ErrorActionPreference = 'Stop'
$signup = 'findByEmail@auto,countByNickname@auto,findActiveVersions@auto,findTranslations@auto,insertUser@tx,insertConsent@tx,insertConsent@tx,insertConsent@tx'
$pending = 'findPendingVerificationByEmail@auto'
$lookup = 'findPendingVerificationByToken@auto'
$resend = "findByEmail@auto,$pending,$pending,$pending,refreshVerificationToken@auto,$lookup,$lookup,activatePendingUser@auto,$lookup,findByEmail@auto"
$eligibility = "$pending,findByEmail@auto,$pending"
$expected = [ordered]@{
    'signup-commit'   = "proofs=3 mail=after-commit order=$signup"
    'signup-rollback' = "users=0 proofs=0 mail=0 order=$signup"
    'retention'       = 'expired=purged not-due=preserved order=findConsentRetentionExpiredUserIds@auto,deleteConsentsOfRetentionExpiredUser@tx'
    'resend-activate' = "cooldown=kept activation=once order=$resend"
    'expired-token'   = "activation=denied order=$lookup"
    'ineligible'      = "status=hidden mail=0 order=$eligibility,$eligibility"
}

function Read-P1Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^P1_DB 9\.2\.0\S* REPEATABLE-READ$')
    $results = @($lines -clike 'P1_RESULT *')
    $isolated = "P1_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only"
    if ($engine.Count -ne 1 -or @($lines -ceq $isolated).Count -ne 1 -or
        @($lines -ceq "P1_RUN COMPLETE $($expected.Count)").Count -ne 1 -or $results.Count -ne $expected.Count -or
        @($lines -clike 'P1_RUN FAILED *').Count) {
        throw "$Stage incomplete or failed"
    }

    $cases = @{}
    foreach ($name in $expected.Keys) {
        $prefix = [regex]::Escape("P1_RESULT $name integrity=OK $($expected[$name]) sql=")
        $match = @($results -cmatch "^$prefix[0-9a-f]{64}$")
        if ($match.Count -ne 1) { throw "$Stage unexpected outcome or SQL order for $name" }
        $cases[$name] = $match[0]
    }
    [pscustomobject]@{ Engine = $engine[0]; Cases = $cases }
}

try {
    $baseline = Read-P1Results 'baseline'
    $candidate = Read-P1Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }
    $changed = @($expected.Keys | Where-Object { $baseline.Cases[$_] -cne $candidate.Cases[$_] })
    if ($changed.Count) { throw "Outcome or SQL trace changed: $($changed -join ',')" }
    'P1_COMPARE MATCH 6'
    'P1_VERDICT PASS'
    exit 0
} catch {
    "P1_COMPARE FAILED $($_.Exception.Message)"
    'P1_VERDICT FAIL'
    exit 1
}
