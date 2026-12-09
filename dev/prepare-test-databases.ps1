# ==========================================================
# Unified Integration Testing - Database Preparation
#
# Responsibilities:
#   1. Start and verify integration infrastructure.
#   2. Execute the existing PostgreSQL schema integration test.
#   3. Apply or validate Flyway migrations.
#   4. Insert or validate required integration fixtures.
#
# Never delete databases, overwrite existing fixtures
# or modify development database records.
# ==========================================================

$ErrorActionPreference = "Stop"

# Resolve the repository root independently of the
# developer's current working directory.
$projectRoot = Split-Path -Parent $PSScriptRoot

$postgresProject = "commercial-banking-it"
$fixtureDatabase = "banking_test"
$migrationOwner = "banking_owner"

# Match the issuer configured in the integration profile.
$bankStaffIssuer = "http://localhost:8180/realms/bank-staff"

$fixtureFile = Join-Path `
    $PSScriptRoot `
    "seed-integration-fixtures.sql"

Push-Location $projectRoot

try {

    Write-Host ""
    Write-Host "Preparing integration databases..." `
        -ForegroundColor Cyan

    # ------------------------------------------------------
    # 1. Verify required files and tools
    # ------------------------------------------------------

    if (-not (Test-Path $fixtureFile -PathType Leaf)) {
        throw "Integration fixture SQL file was not found."
    }

    if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) {
        throw "Maven is not available in PATH."
    }

    # ------------------------------------------------------
    # 2. Start and verify integration infrastructure
    # ------------------------------------------------------

    & "$PSScriptRoot/start-test-infrastructure.ps1"

    # ------------------------------------------------------
    # 3. Apply or validate Flyway migrations
    # ------------------------------------------------------

    Write-Host ""
    Write-Host "Executing PostgreSQL schema verification..." `
        -ForegroundColor Cyan

    # Reuse the existing integration test rather than
    # introducing a separate Flyway Maven configuration.
    #
    # Spring Boot initializes Flyway using banking_owner.
    # Hibernate then validates the migrated schema.
    #
    # The test also verifies that the application connects
    # to banking_test using the banking_app runtime role.

    mvn --batch-mode `
        --no-transfer-progress `
        test-compile `
        "-Dit.test=PostgreSqlSchemaIT" `
        failsafe:integration-test `
        failsafe:verify

    if ($LASTEXITCODE -ne 0) {
        throw "PostgreSQL schema preparation failed."
    }

    Write-Host "PostgreSQL schema verification passed." `
        -ForegroundColor Green

    # ------------------------------------------------------
    # 4. Insert or validate integration fixtures
    # ------------------------------------------------------

    Write-Host ""
    Write-Host "Preparing required integration fixtures..." `
        -ForegroundColor Cyan

    # Use the established Compose project and service name.
    #
    # The SQL script verifies the database and migration role,
    # locks the required tables and preserves existing data.
    #
    # ON_ERROR_STOP ensures that SQL errors terminate
    # execution rather than continuing with invalid fixtures.

    Get-Content -Raw $fixtureFile |
        docker compose `
            -f compose.it.yaml `
            -p $postgresProject `
            exec -T postgres `
            psql -X `
            -v ON_ERROR_STOP=1 `
            -v "bank_staff_issuer=$bankStaffIssuer" `
            -U $migrationOwner `
            -d $fixtureDatabase

    if ($LASTEXITCODE -ne 0) {
        throw "Integration fixture preparation failed."
    }

    # ------------------------------------------------------
    # 5. Report successful preparation
    # ------------------------------------------------------

    Write-Host ""
    Write-Host "PostgreSQL schema preparation completed." `
        -ForegroundColor Green

    Write-Host "Required integration fixtures validated." `
        -ForegroundColor Green

    Write-Host "Integration database preparation successful." `
        -ForegroundColor Green

} finally {

    # Restore the original working directory even when
    # database preparation or Maven execution fails.
    Pop-Location
}