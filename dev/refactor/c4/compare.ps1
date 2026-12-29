param(
    [Parameter(Mandatory = $true)][string]$ResultsDirectory,
    [ValidateSet('C4')][string]$Phase = 'C4'
)

$ErrorActionPreference = 'Stop'
# Expected outcome and number of requests. A missing request must not pass as an equal, shorter run.
# Names starting with known- are defects that existed before Phase 07-4. They are reported apart from regressions.
$expected = [ordered]@{
    'register-types'         = 6, 'types=6 info=own-type-only photo=stored'
    'register-empty'         = 12, 'types=6 info=none amenities=none'
    'update-types'           = 6, 'types=6 relations=replaced sources=marked'
    'update-keeps-info'      = 6, 'types=6 info=kept'
    'update-amenities'       = 12, 'types=6 null=cleared empty=cleared'
    'update-sources'         = 3, 'unlinked=removed cleared=removed others=kept'
    'update-categories'      = 4, 'main=moved smallest=default none=cleared'
    'detail-read'            = 12, 'types=6 admin=original public=translated'
    'kto-photos'             = 3, 'register=with-photo add=photo-only failure=rolled-back'
    'refused'                = 3, 'rows=unchanged'
    'constraints'            = 18, 'foreign-key=1452 duplicate=1062 rows=unchanged'
    'register-rollback'      = 54, 'types=6 steps=8 rows=unchanged files=cleaned retry=ok'
    'update-rollback'        = 66, 'types=6 steps=10 rows=unchanged retry=ok'
    'same-update-race'       = 12, 'types=6 second=waited last=kept'
    'other-update-race'      = 4, 'destinations=separate observed=2'
    'register-race'          = 2, 'destinations=separate observed=1'
    'known-missing-info'     = 18, 'types=6 phone=silently-lost text=1452 amenity=1452'
    'known-type-change'      = 2, 'old-info=left new-info=missing amenity=1452'
    'known-null-translation' = 2, 'register=skipped update=failed'
    'known-stale-update'     = 2, 'second=waited then=1062'
}

function Read-C4Results([string]$Stage) {
    $lines = @(Get-Content -LiteralPath (Join-Path $ResultsDirectory "$Stage.log") -Encoding UTF8)
    $engine = @($lines -cmatch '^C4_DB 9\.2\.0\S* REPEATABLE-READ$')
    # Without these three lines nothing below was measured on the isolated database.
    if ($engine.Count -ne 1 -or
        @($lines -ceq "C4_ISOLATED $Stage local-engine internal-network no-ports tmpfs seed-only").Count -ne 1 -or
        @($lines -ceq 'C4_CONSTRAINTS fk=29 check=3 unique=14 triggers=27').Count -ne 1) {
        throw "$Stage did not start on the isolated fixture"
    }

    $cases = @{}
    foreach ($name in $expected.Keys) {
        $requests = @($lines -clike "C4_REQUEST $name *")
        $prefix = '^' + [regex]::Escape("C4_RESULT $name integrity=OK $($expected[$name][1]) ")
        $result = @($lines -cmatch ($prefix + 'data=[0-9a-f]{64}$'))
        $failure = @($lines -clike "C4_FAILED $name *")
        $problem = ''
        if ($failure.Count) { $problem = $failure[0] }
        elseif ($result.Count -ne 1) { $problem = "C4_FAILED $name result missing" }
        elseif ($requests.Count -ne $expected[$name][0]) { $problem = "C4_FAILED $name requests=$($requests.Count)" }
        $cases[$name] = [pscustomobject]@{ Problem = $problem; Requests = $requests; Result = $result -join '' }
    }
    $complete = @($lines -ceq "C4_RUN COMPLETE $($expected.Count)").Count -eq 1 -and !@($lines -clike 'C4_RUN FAILED *').Count
    [pscustomobject]@{
        Engine = $engine[0]; Cases = $cases; Complete = $complete
        Waits = @($lines -clike 'C4_LOCK_WAIT *'); Observed = @($lines -clike 'C4_OBSERVED *')
    }
}

# The first request that differs tells which SQL or answer changed. Otherwise only the stored data differs.
function Get-C4Difference($Before, $After) {
    if ($After.Problem) { return $After.Problem }
    for ($index = 0; $index -lt $Before.Requests.Count; $index++) {
        if ($Before.Requests[$index] -cne $After.Requests[$index]) {
            return "baseline: $($Before.Requests[$index])`n  candidate: $($After.Requests[$index])"
        }
    }
    if ($Before.Result -cne $After.Result) { return 'stored data differs' }
    ''
}

try {
    $baseline = Read-C4Results 'baseline'
    $candidate = Read-C4Results 'candidate'
    if ($baseline.Engine -cne $candidate.Engine) { throw 'MySQL settings differ' }

    # The baseline is the unchanged code, so its failure points at this tool, the fixture or the environment.
    $broken = @($expected.Keys | Where-Object { $baseline.Cases[$_].Problem })
    if ($broken.Count) {
        $broken | ForEach-Object { "C4_BASELINE_PROBLEM $($baseline.Cases[$_].Problem)" }
        throw "The baseline did not behave as expected: $($broken -join ',')"
    }

    $regressions = @(); $knownChanges = @()
    foreach ($name in $expected.Keys) {
        $difference = Get-C4Difference $baseline.Cases[$name] $candidate.Cases[$name]
        if (!$difference) { continue }
        if ($name -clike 'known-*') { $knownChanges += $name; "C4_KNOWN_DEFECT CHANGED $name $difference" }
        else { $regressions += $name; "C4_REGRESSION $name $difference" }
    }
    if ($regressions.Count) { throw "New regressions: $($regressions -join ',')" }
    if ($knownChanges.Count) { throw "Known defects behave differently: $($knownChanges -join ',')" }

    $waits = @((@('C4_LOCK_WAIT same-update-race destinations.PRIMARY') * 6) + 'C4_LOCK_WAIT known-stale-update destinations.PRIMARY')
    if (($baseline.Waits -join '|') -cne ($waits -join '|') -or ($candidate.Waits -join '|') -cne ($waits -join '|')) {
        throw 'Lock waits differ'
    }
    if ($baseline.Observed.Count -ne 3 -or ($baseline.Observed -join '|') -cne ($candidate.Observed -join '|')) {
        "C4_OBSERVED_BASELINE $($baseline.Observed -join ' | ')"
        "C4_OBSERVED_CANDIDATE $($candidate.Observed -join ' | ')"
        throw 'Observed waits between separate destinations differ'
    }
    if (!$baseline.Complete -or !$candidate.Complete) { throw 'A run did not complete' }

    $known = @($expected.Keys | Where-Object { $_ -clike 'known-*' }).Count
    $candidate.Observed
    'C4_REGRESSIONS 0'
    "C4_KNOWN_DEFECTS UNCHANGED $known"
    "C4_COMPARE MATCH $($expected.Count)"
    'C4_VERDICT PASS'
    exit 0
} catch {
    "C4_COMPARE FAILED $($_.Exception.Message)"
    'C4_VERDICT FAIL'
    exit 1
}
