# ==========================================================
# Unified Integration Testing - Common Test Runner
#
# Supported modes:
#   Unit        - Unit and isolated application tests
#   Integration - PostgreSQL and Redis integration tests
#   All         - Complete Maven build and verification
#
# Default mode: All
#
# Never delete database volumes, flush Redis or overwrite
# existing integration fixtures.
# ==========================================================

param(

    # Reject unsupported execution modes before starting
    # infrastructure or executing any tests.
    [ValidateSet("Unit", "Integration", "All")]
    [string]$Mode = "All"
)

$ErrorActionPreference = "Stop"

# Resolve the repository root independently of the
# developer's current working directory.
$projectRoot = Split-Path -Parent $PSScriptRoot

# Measure the complete execution, including preparation.
$stopwatch = [System.Diagnostics.Stopwatch]::StartNew()

Push-Location $projectRoot

try {

    Write-Host ""
    Write-Host "==========================================" `
        -ForegroundColor Cyan

    Write-Host "Commercial Banking - Test Runner" `
        -ForegroundColor Cyan

    Write-Host "Execution mode: $Mode"

    Write-Host "==========================================" `
        -ForegroundColor Cyan

    # ------------------------------------------------------
    # 1. Verify Maven availability
    # ------------------------------------------------------

    if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) {

        throw "Maven is not available in PATH."
    }

    # ------------------------------------------------------
    # 2. Prepare infrastructure for integration execution
    # ------------------------------------------------------

    if ($Mode -ne "Unit") {

        # External Spring configuration can override test
        # profiles and accidentally redirect database or
        # Redis connections.
        #
        # Reject common infrastructure-related overrides
        # before starting the database preparation script.

        $unsafeOverrides = @(
            Get-ChildItem Env: | Where-Object {
                $_.Name -match (
                    '^SPRING_(DATASOURCE_|FLYWAY_|' +
                    'DATA_REDIS_|REDIS_|CONFIG_|' +
                    'PROFILES_|APPLICATION_JSON$)'
                )
            }
        )

        if ($unsafeOverrides.Count -gt 0) {

            # Report variable names only, never their values.
            $overrideNames = $unsafeOverrides.Name -join ", "

            throw (
                "Conflicting Spring environment variables: " +
                $overrideNames
            )
        }

        # This local runner must reuse the established
        # Redis server rather than a remote environment.

        if (
            -not [string]::IsNullOrWhiteSpace(
                $env:REDIS_TEST_HOST
            ) -and
            $env:REDIS_TEST_HOST -notin @(
                "127.0.0.1",
                "localhost"
            )
        ) {

            throw "Local test runner requires a local Redis host."
        }

        if (
            -not [string]::IsNullOrWhiteSpace(
                $env:REDIS_TEST_PORT
            ) -and
            $env:REDIS_TEST_PORT -ne "6379"
        ) {

            throw "Local test runner requires Redis port 6379."
        }

        Write-Host ""
        Write-Host "Preparing integration infrastructure..." `
            -ForegroundColor Cyan

        # Reuse the existing preparation workflow:
        #   - Configure test environment variables
        #   - Start PostgreSQL and Redis
        #   - Verify infrastructure readiness
        #   - Execute Flyway schema preparation
        #   - Insert or validate required fixtures
        #
        # If preparation fails, the test suite must not run.

        & "$PSScriptRoot/prepare-test-databases.ps1"

    } else {

        # Unit and isolated tests must not require
        # PostgreSQL, Redis or Keycloak startup.

        Write-Host ""
        Write-Host "Infrastructure preparation skipped." `
            -ForegroundColor Yellow
    }

    # ------------------------------------------------------
    # 3. Execute the selected Maven testing workflow
    # ------------------------------------------------------

    Write-Host ""
    Write-Host "Executing test suite: $Mode" `
        -ForegroundColor Cyan

    switch ($Mode) {

        "Unit" {

            # Surefire automatically discovers unit and
            # isolated application tests.
            #
            # Integration tests are excluded through
            # the existing POM configuration.

            mvn --batch-mode `
                --no-transfer-progress `
                clean test
        }

        "Integration" {

            # Execute only Failsafe integration tests.
            #
            # Clean removes previous test reports,
            # including the targeted schema preparation
            # report generated earlier.

            mvn --batch-mode `
                --no-transfer-progress `
                clean test-compile `
                failsafe:integration-test `
                failsafe:verify
        }

        "All" {

            # Execute the complete Maven lifecycle:
            #
            #   Surefire
            #   Application packaging
            #   Failsafe integration tests
            #   Integration verification

            mvn --batch-mode `
                --no-transfer-progress `
                clean verify
        }
    }

    # ------------------------------------------------------
    # 4. Verify native Maven process result
    # ------------------------------------------------------

    # PowerShell 5.1 does not automatically turn every
    # non-zero native command exit code into an exception.
    # Check Maven's exit code explicitly.

    $mavenExitCode = $LASTEXITCODE

    if ($mavenExitCode -ne 0) {

        throw (
            "Maven test execution failed. Exit code: " +
            $mavenExitCode
        )
    }

    # ------------------------------------------------------
    # 5. Independently validate Maven XML test reports
    # ------------------------------------------------------

    # Maven exit code alone does not guarantee that all
    # required tests executed without skipping.
    #
    # Validate the generated reports before announcing
    # successful test execution.

    & "$PSScriptRoot/validate-test-reports.ps1" -Mode $Mode

    # ------------------------------------------------------
    # 6. Report successful execution
    # ------------------------------------------------------

    $stopwatch.Stop()

    Write-Host ""
    Write-Host "==========================================" `
        -ForegroundColor Green

    Write-Host "TEST EXECUTION SUCCESSFUL" `
        -ForegroundColor Green

    Write-Host "Execution mode: $Mode"

    Write-Host (
        "Total execution time: " +
        $stopwatch.Elapsed.ToString("hh\:mm\:ss")
    )

    Write-Host "==========================================" `
        -ForegroundColor Green

} finally {

    # Stop the timer and restore the original working
    # directory even if infrastructure or testing fails.

    $stopwatch.Stop()

    Pop-Location
}