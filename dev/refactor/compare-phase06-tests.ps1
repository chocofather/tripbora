#requires -Version 5.1
param(
    [string] $ResultsDirectory = 'build/test-results/test'
)

$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot '../..'
$baseline = Join-Path $root 'docs/refactoring/phase06-java-failures.tsv'
$reports = @(Get-ChildItem -LiteralPath $ResultsDirectory -File -Filter 'TEST-*.xml')
if ($reports.Count -eq 0) {
    throw 'No JUnit XML files found. Run the full Gradle test suite before comparing.'
}

$expected = [System.Collections.Generic.Dictionary[string,object]]::new([StringComparer]::Ordinal)
Import-Csv -LiteralPath $baseline -Delimiter "`t" -Encoding UTF8 | ForEach-Object {
    $key = "$($_.class)::$($_.test)"
    if ($expected.ContainsKey($key)) { throw "Duplicate baseline entry [$key]" }
    $expected.Add($key, $_)
}

$total = $passed = $failed = $skipped = 0
$knownFlake = 'com.tripbora.service.wikidata.CommonsPhotoImportServiceTest::rateLimitedDownloadCleansTheOtherFileAndIsReportedAsATemporaryLimit()'
$seen = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
$differences = [System.Collections.Generic.List[string]]::new()
foreach ($report in $reports) {
    # Do not print raw failure messages, response bodies, or captured logs.
    $suite = ([xml](Get-Content -LiteralPath $report.FullName -Raw -Encoding UTF8)).DocumentElement
    foreach ($case in $suite.SelectNodes('testcase')) {
        $total++
        $key = "$($case.GetAttribute('classname'))::$($case.GetAttribute('name'))"
        $problem = $case.SelectSingleNode('failure|error')
        $before = $expected[$key]
        if ($before -and -not $seen.Add($key)) {
            throw "Duplicate result for baseline test [$key]"
        }
        if ($problem) {
            $failed++
            $type = $problem.GetAttribute('type')
            $frame = [regex]::Match($problem.InnerText, '(?m)^\s*at (?:\S*/)?(com\.tripbora[\w.$]+)\(').Groups[1].Value
            if (-not $frame) { $frame = '-' }
            $flakeReason = $null
            if ($key -ceq $knownFlake) {
                $message = $problem.GetAttribute('message')
                if ($type -eq 'org.mockito.exceptions.verification.WantedButNotInvoked' -and
                    $message -match 'deleteDownloadedPhoto' -and
                    $problem.InnerText -match '(?m)^\s*at (?:\S*/)?com\.tripbora\.service\.wikidata\.CommonsPhotoImportServiceTest\.rateLimitedDownloadCleansTheOtherFileAndIsReportedAsATemporaryLimit\(') {
                    $flakeReason = 'download cleanup verification'
                }
                if ($type -eq 'org.opentest4j.AssertionFailedError' -and
                    $frame -like '*.lambda$rateLimitedDownloadCleansTheOtherFileAndIsReportedAsATemporaryLimit$*' -and
                    $message -match '(?s)\bexpected: 20S\s+but was: 19\.99\d*S\b') {
                    $flakeReason = 'Retry-After remaining time within 10 ms of 20 s'
                }
            }
            if ($flakeReason) {
                Write-Output "Known intermittent Wikimedia failure [$flakeReason] [$key]"
            } elseif (-not $before -or $before.status -ne 'failure') {
                $differences.Add("New failure [$key] [$type]")
            } elseif ($type -cne $before.type -or $frame -cne $before.frame) {
                $differences.Add("Changed failure signature [$key] [$type, $frame]")
            }
        } elseif ($case.SelectSingleNode('skipped')) {
            $skipped++
            if (-not $before -or $before.status -ne 'skipped') {
                $differences.Add("New or changed skip [$key]")
            }
        } else {
            $passed++
            if ($before) { $differences.Add("Baseline result now passing [$key]") }
        }
    }
}

foreach ($key in ($expected.Keys | Sort-Object)) {
    if (-not $seen.Contains($key)) { $differences.Add("Missing baseline result [$key]") }
}
Write-Output "Java total $total, passed $passed, failed $failed, skipped $skipped"
if ($total -lt 8772) { $differences.Add('Fewer tests than the baseline. Check that the full suite ran.') }
if ($differences.Count) {
    $differences | Write-Output
    throw "Review the $($differences.Count) differences from the Phase 06 baseline."
}
Write-Output 'Phase 06 baseline comparison passed.'
