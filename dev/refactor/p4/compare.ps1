param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [switch]$ExpectSameRemoveFix
)

$ErrorActionPreference = 'Stop'
$expected = @(
    'same-add', 'same-remove', 'multi-add', 'multi-remove', 'multi-mixed',
    'rollback-add', 'rollback-remove',
    'access-public', 'access-private', 'access-missing', 'access-deleted', 'access-moderated'
)
foreach ($change in 'delete', 'hide') {
    foreach ($verb in 'add', 'remove') {
        foreach ($first in 'like-first', 'target-first') {
            $expected += "$change-$verb-$first"
        }
    }
}

function Read-P4Log([string]$Stage) {
    $lines = @(Get-Content -Encoding UTF8 -LiteralPath (Join-Path $ResultsDirectory "$Stage.log"))
    $engine = @($lines | Where-Object { $_ -cmatch '^P4_DB 9\.2\.0\S* \S+$' })
    if ($engine.Count -ne 1 -or @($lines | Where-Object { $_ -ceq 'P4_RUN COMPLETE 20' }).Count -ne 1 -or
        @($lines | Where-Object { $_ -ceq "P4_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only" }).Count -ne 1) {
        throw "P4 $Stage did not finish in the expected fixture."
    }
    $cases = @{}
    foreach ($line in $lines | Where-Object { $_ -clike 'P4_RESULT *' }) {
        if ($line -cnotmatch '^P4_RESULT (?<case>[a-z-]+) contract=(?<contract>OK|FAIL) integrity=(?<integrity>OK|FAIL) ') {
            throw "Invalid P4 result: $line"
        }
        if ($cases.ContainsKey($Matches.case)) { throw "Duplicate P4 result: $($Matches.case)" }
        $cases[$Matches.case] = [pscustomobject]@{
            Contract = $Matches.contract
            Integrity = $Matches.integrity
            Line = $line
        }
    }
    if (Compare-Object $expected @($cases.Keys) -CaseSensitive) {
        throw "P4 $Stage scenario set differs from plan."
    }
    [pscustomobject]@{ Engine = $engine[0]; Cases = $cases }
}

$baseline = Read-P4Log 'baseline'
$candidate = Read-P4Log 'candidate'
if ($baseline.Engine -cne $candidate.Engine) {
    throw 'P4 MySQL version or transaction isolation differs.'
}

$baselineDefects = 0
$regressions = 0
$changes = 0
$sameRemoveFixVerified = $false
$sameRemoveTrace = ('P4_RESULT same-remove contract=OK integrity={0} rows=0 counter={1} users=[] deleted=false moderated=false ' +
    'unliked/read=true/likeRows=1/counterRows=1/tx=0/sql=exists,delete,decrementCommentLikeCount ' +
    'b:unliked/read=true/likeRows=0/counterRows={2}/tx=0/sql=exists,delete{3}')
foreach ($case in $expected) {
    $before = $baseline.Cases[$case]
    $after = $candidate.Cases[$case]
    if ($before.Integrity -ceq 'FAIL' -or $before.Contract -ceq 'FAIL') {
        $baselineDefects++
        "P4_BASELINE_DEFECT $($before.Line)"
    }
    if ($ExpectSameRemoveFix -and $case -ceq 'same-remove' -and
        $before.Line -ceq ($sameRemoveTrace -f 'FAIL', -1, 1, ',decrementCommentLikeCount') -and
        $after.Line -ceq ($sameRemoveTrace -f 'OK', 0, -1, '')) {
        $sameRemoveFixVerified = $true
        'P4_INTENTIONAL_FIX same-remove rows=0 counter=0 secondDeleteRows=0 secondCounterWrite=skipped'
        continue
    }
    if (($before.Integrity -ceq 'OK' -and $after.Integrity -ceq 'FAIL') -or
        ($before.Contract -ceq 'OK' -and $after.Contract -ceq 'FAIL')) {
        $regressions++
        "P4_NEW_REGRESSION $($after.Line)"
    }
    if ($before.Line -cne $after.Line) {
        $changes++
        "P4_BEHAVIOR_CHANGE $case"
        "  baseline: $($before.Line)"
        "  candidate: $($after.Line)"
    } elseif ($after.Integrity -ceq 'FAIL' -or $after.Contract -ceq 'FAIL') {
        "P4_EXISTING_DEFECT_UNCHANGED $case"
    }
    if ($after.Line -cmatch ' accessConcern=(?<concern>\S+)') {
        "P4_ACCESS_CONCERN $case $($Matches.concern)"
    }
}
if ($ExpectSameRemoveFix -and !$sameRemoveFixVerified) {
    'P4_EXPECTED_FIX_NOT_VERIFIED same-remove'
}
if ($changes -ne 0 -or ($ExpectSameRemoveFix -and !$sameRemoveFixVerified)) {
    "P4_COMPARE DIFFERENT changed=$changes newRegressions=$regressions baselineDefects=$baselineDefects"
    'P4_VERDICT FAIL'
    exit 1
}
if ($sameRemoveFixVerified) {
    'P4_COMPARE EXPECTED_CHANGE same-remove unchanged=19'
} else {
    'P4_COMPARE MATCH 20'
}
$remainingDefects = $baselineDefects - [int]$sameRemoveFixVerified
if ($remainingDefects -ne 0) {
    "P4_VERDICT FAIL baselineDefects=$remainingDefects newRegressions=0"
    exit 2
}
'P4_VERDICT PASS'
exit 0
