# Validate all required integration credentials before
# configuring PostgreSQL or Redis test connections.
$requiredVariables = @(
    "TEST_DB_OWNER_PASSWORD",
    "TEST_DB_PASSWORD",
    "REDIS_TEST_PASSWORD"
)

# Fail immediately when test credentials are missing.
# Never silently fall back to development database passwords.
foreach ($name in $requiredVariables) {

    $value = [Environment]::GetEnvironmentVariable($name)

    if ([string]::IsNullOrWhiteSpace($value)) {

        throw "Required test environment variable is missing: $name"
    }
}

# --------------------------------------------------
# Developer 1 integration test compatibility
# --------------------------------------------------

$env:IT_DB_OWNER_PASSWORD = $env:TEST_DB_OWNER_PASSWORD
$env:IT_DB_PASSWORD = $env:TEST_DB_PASSWORD

# --------------------------------------------------
# D2.1 - Company user listing integration tests
# --------------------------------------------------

$env:D21_TEST_DB_URL = "jdbc:postgresql://127.0.0.1:5434/d21_users_test"

$env:D21_TEST_DB_OWNER = "banking_owner"





# --------------------------------------------------
# D2.2 and D2.3 - Company user integration tests
# --------------------------------------------------

$env:D22_TEST_DB_URL = "jdbc:postgresql://127.0.0.1:5434/d22_users_test"

$env:D22_TEST_DB_OWNER = "banking_owner"




# --------------------------------------------------
# Report configuration status without exposing secrets.
# --------------------------------------------------
# Allow each developer to reuse their existing Redis container.
# Preserve the current environment as the default.
# Never automatically create another Redis instance.
if ([string]::IsNullOrWhiteSpace($env:REDIS_TEST_CONTAINER)) {

    $env:REDIS_TEST_CONTAINER = "commercial-banking-redis-redis-1"
}
# --------------------------------------------------
# Common Redis integration test configuration
# --------------------------------------------------

# Reuse the existing local Redis server by default.
# Preserve explicitly configured values for CI environments.
if ([string]::IsNullOrWhiteSpace($env:REDIS_TEST_HOST)) {

    $env:REDIS_TEST_HOST = "127.0.0.1"
}

if ([string]::IsNullOrWhiteSpace($env:REDIS_TEST_PORT)) {

    $env:REDIS_TEST_PORT = "6379"
}

# Validate the configured Redis port before executing tests.
[int]$redisPort = 0

if (-not ([int]::TryParse(
    $env:REDIS_TEST_PORT,
    [ref]$redisPort
))) {

    throw "REDIS_TEST_PORT must be a valid integer."
}

if ($redisPort -lt 1 -or $redisPort -gt 65535) {

    throw "REDIS_TEST_PORT must be between 1 and 65535."
}

# Redis integration tests explicitly use logical database 1.
# Do not override the development application's Redis database.

Write-Host ""
Write-Host "PostgreSQL integration environment configured." -ForegroundColor Green
Write-Host ""

Write-Host "Host: 127.0.0.1"
Write-Host "Port: 5434"
Write-Host "Migration owner: banking_owner"
Write-Host "Runtime user: banking_app"

Write-Host ""
Write-Host "Configured integration databases:"

Write-Host "  banking_test"
Write-Host "  banking_shared_test"
Write-Host "  d21_users_test"
Write-Host "  d22_users_test"

Write-Host ""
Write-Host "Test credentials configured without displaying passwords."

# --------------------------------------------------
# Report Redis configuration without displaying secrets.
# --------------------------------------------------

Write-Host ""
Write-Host "Redis integration environment configured." -ForegroundColor Green
Write-Host ""

# Report the selected Redis environment without exposing passwords.
Write-Host "Container: $env:REDIS_TEST_CONTAINER"
Write-Host "Host: $env:REDIS_TEST_HOST"
Write-Host "Port: $env:REDIS_TEST_PORT"
Write-Host "Integration database: 1"

Write-Host ""
Write-Host "Redis test credentials configured without displaying passwords."