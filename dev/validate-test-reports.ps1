# ==========================================================
# Unified Integration Testing - Test Report Validator
#
# Responsibilities:
#   1. Verify required Maven XML reports.
#   2. Calculate test execution results.
#   3. Reject failures, errors and skipped tests.
#   4. Detect unexpected reductions in test coverage.
#   5. Cross-check the Failsafe summary.
#   6. Display consolidated test results.
#
# Compatible with Windows PowerShell 5.1.
# ==========================================================

param(

    [ValidateSet("Unit", "Integration", "All")]
    [string]$Mode = "All",

    # Allow an alternative report directory for testing
    # the validator without modifying actual Maven reports.
    [string]$ReportRoot = (
        Join-Path (Split-Path -Parent $PSScriptRoot) "target"
    )
)

$ErrorActionPreference = "Stop"

# ----------------------------------------------------------
# 1. Established test execution baseline
# ----------------------------------------------------------

# These are minimum expected counts, not exact limits.
# New tests can increase these numbers without breaking
# the validator.
#
# Any intentional reduction must be reviewed by both
# developers before changing the baseline.

$minimumUnitTests = 684
$minimumIntegrationTests = 146

# ----------------------------------------------------------
# 2. Validate numeric XML attributes
# ----------------------------------------------------------

function Read-TestCount {

    param(
        [string]$Value,
        [string]$Field
    )

    [long]$number = 0

    if (
        -not ([long]::TryParse($Value, [ref]$number)) -or
        $number -lt 0
    ) {
        throw "Invalid or missing test report count: $Field"
    }

    return $number
}

# ----------------------------------------------------------
# 3. Read and validate one test suite
# ----------------------------------------------------------

function Get-TestSuiteSummary {

    param(
        [string]$SuiteName,
        [string]$ReportDirectory,
        [int]$MinimumTests
    )

    # A missing report directory means execution
    # cannot be independently verified.

    if (-not (Test-Path -LiteralPath $ReportDirectory `
            -PathType Container)) {

        throw "Missing test report directory: $ReportDirectory"
    }

    $reports = @(
        Get-ChildItem `
            -LiteralPath $ReportDirectory `
            -Filter "TEST-*.xml" `
            -File
    )

    if ($reports.Count -eq 0) {
        throw "No XML test reports found: $SuiteName"
    }

    [long]$totalTests = 0
    [long]$totalFailures = 0
    [long]$totalErrors = 0
    [long]$totalSkipped = 0

    foreach ($report in $reports) {

        # Parse the XML document instead of searching
        # console logs for BUILD SUCCESS.

        [xml]$xml = Get-Content -Raw `
            -LiteralPath $report.FullName

        $suite = $xml.DocumentElement

        if ($null -eq $suite -or
            $suite.LocalName -ne "testsuite") {

            throw "Invalid XML test report: $($report.Name)"
        }

        # Validate each count before adding it to the total.

        $tests = Read-TestCount `
            -Value ($suite.GetAttribute("tests")) `
            -Field "$($report.Name): tests"

        $failures = Read-TestCount `
            -Value ($suite.GetAttribute("failures")) `
            -Field "$($report.Name): failures"

        $errors = Read-TestCount `
            -Value ($suite.GetAttribute("errors")) `
            -Field "$($report.Name): errors"

        $skipped = Read-TestCount `
            -Value ($suite.GetAttribute("skipped")) `
            -Field "$($report.Name): skipped"

        # Reject inconsistent report counts.

        if (($failures + $errors + $skipped) -gt $tests) {
            throw "Inconsistent test counts: $($report.Name)"
        }

        # Verify that the suite belongs to the expected
        # Maven plugin according to our naming conventions.

        $className = (
            $suite.GetAttribute("name") -split '\.'
        )[-1]

        $isIntegrationTest = (
            $className -match '^(IT.*|.*IT|.*ITCase)$'
        )

        if ($SuiteName -eq "Surefire" -and $isIntegrationTest) {

            throw "Integration test found in Surefire: $className"
        }

        if ($SuiteName -eq "Failsafe" -and
            -not $isIntegrationTest) {

            throw "Unexpected Failsafe test class: $className"
        }

        # Reject tests that failed initially but passed
        # after an automatic retry.

        $flakyResults = $suite.SelectNodes(
            ".//flakyFailure | .//flakyError"
        )

        if ($flakyResults.Count -gt 0) {
            throw "Flaky test detected: $($report.Name)"
        }

        $totalTests += $tests
        $totalFailures += $failures
        $totalErrors += $errors
        $totalSkipped += $skipped
    }

    # Return structured results for consolidated reporting.

    return [PSCustomObject]@{
        Suite        = $SuiteName
        Reports      = $reports.Count
        Tests        = $totalTests
        Passed       = (
            $totalTests -
            $totalFailures -
            $totalErrors -
            $totalSkipped
        )
        Failures     = $totalFailures
        Errors       = $totalErrors
        Skipped      = $totalSkipped
        MinimumTests = $MinimumTests
    }
}

# ----------------------------------------------------------
# 4. Validate suite execution results
# ----------------------------------------------------------

function Assert-TestSuiteSuccessful {

    param(
        [PSCustomObject]$Summary
    )

    if ($Summary.Tests -eq 0) {
        throw "No tests executed: $($Summary.Suite)"
    }

    if (
        $Summary.Failures -gt 0 -or
        $Summary.Errors -gt 0 -or
        $Summary.Skipped -gt 0
    ) {

        throw (
            "$($Summary.Suite) validation failed. " +
            "Failures: $($Summary.Failures), " +
            "Errors: $($Summary.Errors), " +
            "Skipped: $($Summary.Skipped)"
        )
    }

    # Detect an unexpected decrease in the known baseline.
    # Additional tests are allowed.

    if ($Summary.Tests -lt $Summary.MinimumTests) {

        throw (
            "$($Summary.Suite) test count is below baseline. " +
            "Expected at least: $($Summary.MinimumTests), " +
            "Actual: $($Summary.Tests)"
        )
    }
}

# ----------------------------------------------------------
# 5. Cross-check Failsafe summary
# ----------------------------------------------------------

function Assert-FailsafeSummary {

    param(
        [string]$ReportDirectory,
        [PSCustomObject]$Summary
    )

    $summaryFile = Join-Path `
        $ReportDirectory `
        "failsafe-summary.xml"

    if (-not (Test-Path -LiteralPath $summaryFile `
            -PathType Leaf)) {

        throw "Missing failsafe-summary.xml"
    }

    [xml]$xml = Get-Content -Raw `
        -LiteralPath $summaryFile

    $root = $xml.DocumentElement

    if ($null -eq $root -or
        $root.LocalName -ne "failsafe-summary") {

        throw "Invalid Failsafe summary XML."
    }

    $expectedCounts = @{
        completed = $Summary.Tests
        failures  = $Summary.Failures
        errors    = $Summary.Errors
        skipped   = $Summary.Skipped
        flakes    = 0
    }

    foreach ($field in $expectedCounts.Keys) {

        $node = $root.SelectSingleNode($field)

        if ($null -eq $node) {
            throw "Missing Failsafe summary field: $field"
        }

        $actualCount = Read-TestCount `
            -Value $node.InnerText `
            -Field "Failsafe summary: $field"

        if ($actualCount -ne $expectedCounts[$field]) {

            throw "Failsafe summary count mismatch: $field"
        }
    }

    if ($root.GetAttribute("timeout") -ne "false") {
        throw "Failsafe execution timed out or timeout status is missing."
    }

    Write-Host "Failsafe summary cross-check passed." `
        -ForegroundColor Green
}

# ----------------------------------------------------------
# 6. Select required report directories
# ----------------------------------------------------------

$surefireDirectory = Join-Path `
    $ReportRoot `
    "surefire-reports"

$failsafeDirectory = Join-Path `
    $ReportRoot `
    "failsafe-reports"

$results = @()

Write-Host ""
Write-Host "Validating Maven test reports..." `
    -ForegroundColor Cyan

Write-Host "Execution mode: $Mode"

# Unit-only execution must not contain Failsafe reports.

if ($Mode -eq "Unit" -and
    (Test-Path -LiteralPath $failsafeDirectory)) {

    throw "Unexpected Failsafe reports in Unit mode."
}

# Integration-only execution must not contain Surefire reports.

if ($Mode -eq "Integration" -and
    (Test-Path -LiteralPath $surefireDirectory)) {

    throw "Unexpected Surefire reports in Integration mode."
}

# ----------------------------------------------------------
# 7. Validate requested test suites
# ----------------------------------------------------------

if ($Mode -in @("Unit", "All")) {

    $unitSummary = Get-TestSuiteSummary `
        -SuiteName "Surefire" `
        -ReportDirectory $surefireDirectory `
        -MinimumTests $minimumUnitTests

    Assert-TestSuiteSuccessful -Summary $unitSummary

    $results += $unitSummary
}

if ($Mode -in @("Integration", "All")) {

    $integrationSummary = Get-TestSuiteSummary `
        -SuiteName "Failsafe" `
        -ReportDirectory $failsafeDirectory `
        -MinimumTests $minimumIntegrationTests

    Assert-TestSuiteSuccessful `
        -Summary $integrationSummary

    Assert-FailsafeSummary `
        -ReportDirectory $failsafeDirectory `
        -Summary $integrationSummary

    $results += $integrationSummary
}

# ----------------------------------------------------------
# 8. Display consolidated results
# ----------------------------------------------------------

$total = [PSCustomObject]@{
    Suite    = "TOTAL"
    Reports  = ($results | Measure-Object Reports -Sum).Sum
    Tests    = ($results | Measure-Object Tests -Sum).Sum
    Passed   = ($results | Measure-Object Passed -Sum).Sum
    Failures = ($results | Measure-Object Failures -Sum).Sum
    Errors   = ($results | Measure-Object Errors -Sum).Sum
    Skipped  = ($results | Measure-Object Skipped -Sum).Sum
}

Write-Host ""
Write-Host "========== TEST RESULTS ==========" `
    -ForegroundColor Cyan

@($results) + @($total) |
    Format-Table `
        Suite, Reports, Tests, Passed, Failures, Errors, Skipped `
        -AutoSize

Write-Host "All required test reports validated successfully." `
    -ForegroundColor Green