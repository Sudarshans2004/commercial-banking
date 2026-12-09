# ==========================================================
# Unified Integration Testing - Infrastructure Startup
#
# Responsibilities:
#   1. Configure common test environment variables.
#   2. Verify Docker availability.
#   3. Start the PostgreSQL integration environment.
#   4. Reuse the existing Redis container.
#   5. Verify infrastructure readiness.
#
# Never delete volumes or flush Redis databases.
# ==========================================================

$ErrorActionPreference = "Stop"

# Resolve the repository root independently of the
# directory from which the developer executes this script.
$projectRoot = Split-Path -Parent $PSScriptRoot

# Use the standard PostgreSQL integration Compose project.
$postgresProject = "commercial-banking-it"

Push-Location $projectRoot

try {

    Write-Host ""
    Write-Host "Starting integration infrastructure..." `
        -ForegroundColor Cyan

    # Configure common test credentials and database URLs.
    & "$PSScriptRoot/set-test-env.ps1"
    # Resolve the developer-specific Redis container only after
    # the common test environment has been configured.
    $redisContainer = $env:REDIS_TEST_CONTAINER

    # Verify that Docker Engine is available.
    docker info --format "{{.ServerVersion}}"

    if ($LASTEXITCODE -ne 0) {
        throw "Docker Engine is unavailable."
    }

    # Validate Compose configuration without displaying
    # resolved passwords or other sensitive settings.
    docker compose `
        -f compose.it.yaml `
        -p $postgresProject `
        config --quiet

    if ($LASTEXITCODE -ne 0) {
        throw "Invalid PostgreSQL Compose configuration."
    }

    # Verify that the selected Redis container already exists.
    # Do not create a replacement when configuration is incorrect.
    docker inspect --type container $redisContainer | Out-Null

    if ($LASTEXITCODE -ne 0) {

        throw "Existing Redis container was not found: $redisContainer"
    }

    # Inspect the configured host port mapping.
    # This works even when the selected container is stopped.
    $portBindingsJson = docker inspect `
        --type container `
        --format '{{json .HostConfig.PortBindings}}' `
        $redisContainer

    if ($LASTEXITCODE -ne 0) {

        throw "Unable to inspect Redis container port bindings."
    }

    $portBindings = $portBindingsJson | ConvertFrom-Json

    # The selected container must expose Redis through the same
    # local endpoint that the integration tests will connect to.
    $matchingBindings = @(
        $portBindings.'6379/tcp' |
            Where-Object {
                $_.HostIp -eq "127.0.0.1" -and
                $_.HostPort -eq "6379"
            }
    )

    if ($matchingBindings.Count -eq 0) {

        throw "Selected Redis container must publish 127.0.0.1:6379."
    }

    Write-Host "Selected Redis container: $redisContainer"

    # Start PostgreSQL using the established Compose project.
    # Preserve the existing container and database volume.
    docker compose `
        -f compose.it.yaml `
        -p $postgresProject `
        up -d --wait --no-recreate

    if ($LASTEXITCODE -ne 0) {
        throw "PostgreSQL integration startup failed."
    }

    # Start the existing Redis container.
    docker start $redisContainer | Out-Null

    if ($LASTEXITCODE -ne 0) {
        throw "Redis container startup failed."
    }

    # Wait until Redis reports a healthy state.
    # A bounded retry loop prevents indefinite waiting.
    $redisHealthy = $false

    for ($attempt = 1; $attempt -le 30; $attempt++) {

        $health = docker inspect `
            --format "{{.State.Health.Status}}" `
            $redisContainer

        if ($LASTEXITCODE -ne 0) {
            throw "Unable to inspect Redis health."
        }

        if ($health -eq "healthy") {
            $redisHealthy = $true
            break
        }

        Start-Sleep -Seconds 2
    }

    if (-not $redisHealthy) {
        throw "Redis did not become healthy."
    }

    # Verify that all four integration databases exist.
    $databases = @(
        "banking_test",
        "banking_shared_test",
        "d21_users_test",
        "d22_users_test"
    )

    foreach ($database in $databases) {

        # Address PostgreSQL through its Compose service instead
        # of depending on Docker's generated container name.
        $actualDatabase = docker compose `
            -f compose.it.yaml `
            -p $postgresProject `
            exec -T postgres `
            psql -X `
            -v ON_ERROR_STOP=1 `
            -U banking_owner `
            -d $database `
            -Atc "SELECT current_database();"

        if ($LASTEXITCODE -ne 0) {
            throw "Database unavailable: $database"
        }

        if ($actualDatabase -ne $database) {
            throw "Unexpected database: $actualDatabase"
        }

        Write-Host "Database ready: $database" `
            -ForegroundColor Green
    }

    # Verify Redis connectivity using test credentials.
    $redisResponse = docker exec `
        -e "REDISCLI_AUTH=$env:REDIS_TEST_PASSWORD" `
        $redisContainer `
        redis-cli -n 1 PING

    if ($LASTEXITCODE -ne 0 -or $redisResponse -ne "PONG") {
        throw "Redis integration authentication failed."
    }

    # The integration database must be empty before running
    # the suite. Never automatically delete unexpected keys.
    $redisKeyCount = docker exec `
        -e "REDISCLI_AUTH=$env:REDIS_TEST_PASSWORD" `
        $redisContainer `
        redis-cli -n 1 DBSIZE

    if ($LASTEXITCODE -ne 0) {
        throw "Unable to inspect Redis integration database."
    }

    if ($redisKeyCount -ne "0") {
        throw "Redis DB 1 is not empty. Inspect existing keys."
    }

    Write-Host ""
    Write-Host "PostgreSQL integration environment ready." `
        -ForegroundColor Green

    Write-Host "Redis integration environment ready." `
        -ForegroundColor Green

    Write-Host "All infrastructure readiness checks passed." `
        -ForegroundColor Green

} finally {

    # Restore the developer's original working directory,
    # even when an infrastructure operation fails.
    Pop-Location
}