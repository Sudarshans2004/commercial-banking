-- Atomically registers an application-managed banking session.
--
-- Authentication evidence and event authenticity must already
-- have been verified by the trusted registration adapter.
-- This script enforces storage-level registration rules.

local MAX_REGISTRATION_AGE_MS = 60000
local MAX_DURATION_MS = 86400000

local MAX_SAFE_INTEGER = 9007199254740991
local MAX_SAFE_INTEGER_TEXT = "9007199254740991"
local MAX_JAVA_LONG_TEXT = "9223372036854775807"

-- Validate the Java-to-Lua execution contract.
if #KEYS ~= 2 or #ARGV ~= 9 then
    return "REJECTED"
end

local sessionKey = KEYS[1]
local recoveryGateKey = KEYS[2]

if sessionKey == recoveryGateKey then
    return "REJECTED"
end

local issuer = ARGV[1]
local sessionId = ARGV[2]
local subject = ARGV[3]
local authenticatedAtText = ARGV[4]
local eventId = ARGV[5]
local generation = ARGV[6]

-- Validate bounded, nonblank identifiers.
local function validText(value, maxBytes)
    return type(value) == "string"
        and #value <= maxBytes
        and string.find(value, "%S") ~= nil
end

-- Parse canonical nonnegative decimal integers.
-- Reject values that Lua cannot represent exactly.
local function parseMilliseconds(value)

    if type(value) ~= "string" then
        return nil
    end

    if value ~= "0"
        and not string.match(value, "^[1-9][0-9]*$") then

        return nil
    end

    if #value > #MAX_SAFE_INTEGER_TEXT then
        return nil
    end

    if #value == #MAX_SAFE_INTEGER_TEXT
        and value > MAX_SAFE_INTEGER_TEXT then

        return nil
    end

    return tonumber(value)
end

-- Generation values remain strings because Java long
-- can exceed Lua's exact numeric representation range.
local function validGeneration(value)

    if type(value) ~= "string"
        or not string.match(value, "^[1-9][0-9]*$") then

        return false
    end

    if #value > #MAX_JAVA_LONG_TEXT then
        return false
    end

    if #value == #MAX_JAVA_LONG_TEXT
        and value > MAX_JAVA_LONG_TEXT then

        return false
    end

    return true
end

local function validDuration(value)
    return value ~= nil
        and value > 0
        and value <= MAX_DURATION_MS
end

-- Format timestamps as decimal strings without
-- introducing scientific notation.
local function decimal(value)
    return string.format("%.0f", value)
end

-- Reject incomplete or oversized registration identifiers.
if not validText(issuer, 2048)
    or not validText(sessionId, 512)
    or not validText(subject, 512)
    or not validText(eventId, 512)
    or not validGeneration(generation) then

    return "REJECTED"
end

local authenticatedAt =
    parseMilliseconds(authenticatedAtText)

local idleTimeout =
    parseMilliseconds(ARGV[7])

local absoluteTimeout =
    parseMilliseconds(ARGV[8])

local terminalRetention =
    parseMilliseconds(ARGV[9])

-- Validate the session policy before writing any data.
if authenticatedAt == nil
    or not validDuration(idleTimeout)
    or not validDuration(absoluteTimeout)
    or not validDuration(terminalRetention)
    or idleTimeout > absoluteTimeout then

    return "REJECTED"
end

-- Prevent unsafe arithmetic when calculating deadlines.
if authenticatedAt >
    MAX_SAFE_INTEGER - absoluteTimeout - terminalRetention then

    return "REJECTED"
end

-- The recovery gate must exist and contain a valid generation.
-- An arbitrary default generation must never be assumed.
local gateType = redis.call("TYPE", recoveryGateKey).ok

if gateType ~= "string" then
    return "UNAVAILABLE"
end

local currentGeneration =
    redis.call("GET", recoveryGateKey)

if not validGeneration(currentGeneration) then
    return "UNAVAILABLE"
end

if generation ~= currentGeneration then
    return "REJECTED"
end

-- Obtain authoritative storage-side time.
-- Do not trust a timestamp supplied by an ordinary API caller.
local redisTime = redis.call("TIME")

local now =
    tonumber(redisTime[1]) * 1000
    + math.floor(tonumber(redisTime[2]) / 1000)

-- Reject future authentication timestamps and stale events.
if authenticatedAt > now
    or now - authenticatedAt > MAX_REGISTRATION_AGE_MS then

    return "REJECTED"
end

-- Calculate deadlines from original authentication,
-- not from the time the registration event was received.
local absoluteExpiresAt =
    authenticatedAt + absoluteTimeout

local idleExpiresAt =
    authenticatedAt + idleTimeout

local retentionExpiresAt =
    absoluteExpiresAt + terminalRetention

-- Delayed registration cannot create an already expired session.
if now >= absoluteExpiresAt
    or now >= idleExpiresAt then

    return "REJECTED"
end

local recordType = redis.call("TYPE", sessionKey).ok

-- Existing records must never be overwritten by registration.
if recordType ~= "none" then

    if recordType ~= "hash" then
        return "UNAVAILABLE"
    end

    local recordKind =
        redis.call("HGET", sessionKey, "record_kind")

    local status =
        redis.call("HGET", sessionKey, "status")

    -- Revocation may have arrived before registration.
    -- A blocking marker must never become an active session.
    if recordKind == "REVOCATION_MARKER" then
        return "REJECTED"
    end

    if recordKind ~= "SESSION" then
        return "UNAVAILABLE"
    end

    -- Terminal sessions cannot be registered again.
    if status == "REVOKED"
        or status == "IDLE_EXPIRED"
        or status == "ABSOLUTE_EXPIRED" then

        return "REJECTED"
    end

    if status ~= "ACTIVE" then
        return "UNAVAILABLE"
    end

    -- Read the existing registration and immutable policy.
    local stored = redis.call(
        "HMGET",
        sessionKey,
        "issuer",
        "session_id",
        "subject",
        "registration_event_id",
        "generation",
        "started_at_ms",
        "last_activity_at_ms",
        "idle_expires_at_ms",
        "absolute_expires_at_ms",
        "retention_expires_at_ms",
        "idle_timeout_ms",
        "absolute_timeout_ms",
        "terminal_retention_ms"
    )

    -- Missing required data indicates an invalid record.
    for i = 1, 13 do
        if not stored[i] then
            return "UNAVAILABLE"
        end
    end

    -- Registration is idempotent only for the same identity,
    -- original authentication timestamp and registration event.
    if stored[1] ~= issuer
        or stored[2] ~= sessionId
        or stored[3] ~= subject
        or stored[4] ~= eventId
        or stored[5] ~= generation
        or stored[6] ~= authenticatedAtText then

        return "REJECTED"
    end

    local storedStart = parseMilliseconds(stored[6])
    local storedLastActivity = parseMilliseconds(stored[7])
    local storedIdleExpiry = parseMilliseconds(stored[8])
    local storedAbsoluteExpiry = parseMilliseconds(stored[9])
    local storedRetentionExpiry = parseMilliseconds(stored[10])

    local storedIdleTimeout = parseMilliseconds(stored[11])
    local storedAbsoluteTimeout = parseMilliseconds(stored[12])
    local storedRetention = parseMilliseconds(stored[13])

    -- Validate the original stored policy and timestamps.
    if storedStart == nil
        or storedLastActivity == nil
        or storedIdleExpiry == nil
        or storedAbsoluteExpiry == nil
        or storedRetentionExpiry == nil
        or not validDuration(storedIdleTimeout)
        or not validDuration(storedAbsoluteTimeout)
        or not validDuration(storedRetention)
        or storedIdleTimeout > storedAbsoluteTimeout then

        return "UNAVAILABLE"
    end

    if storedStart >
        MAX_SAFE_INTEGER - storedAbsoluteTimeout - storedRetention then

        return "UNAVAILABLE"
    end

    if storedAbsoluteExpiry ~= storedStart + storedAbsoluteTimeout
        or storedRetentionExpiry ~= storedAbsoluteExpiry + storedRetention
        or storedLastActivity < storedStart
        or storedLastActivity >= storedAbsoluteExpiry
        or storedLastActivity > now then

        return "UNAVAILABLE"
    end

    local expectedIdleExpiry =
        storedLastActivity + math.min(
            storedIdleTimeout,
            storedAbsoluteExpiry - storedLastActivity
        )

    if storedIdleExpiry ~= expectedIdleExpiry then
        return "UNAVAILABLE"
    end

    -- Verify that Redis has the expected physical cleanup deadline.
    -- A partially written record must not be accepted as registered.
    local actualExpiry =
        redis.call("PEXPIRETIME", sessionKey)

    if actualExpiry ~= storedRetentionExpiry then
        return "UNAVAILABLE"
    end

    -- ACTIVE is a stored state, not proof that deadlines
    -- have not already been reached.
    if now >= storedAbsoluteExpiry
        or now >= storedIdleExpiry then

        return "REJECTED"
    end

    -- Duplicate delivery must not reset any session deadline.
    return "ALREADY_REGISTERED"
end

-- All registration checks have passed.
-- Create the complete versioned session hash.
redis.call(
    "HSET",
    sessionKey,
    "record_kind", "SESSION",
    "issuer", issuer,
    "subject", subject,
    "session_id", sessionId,
    "status", "ACTIVE",
    "started_at_ms", decimal(authenticatedAt),
    "last_activity_at_ms", decimal(authenticatedAt),
    "idle_expires_at_ms", decimal(idleExpiresAt),
    "absolute_expires_at_ms", decimal(absoluteExpiresAt),
    "retention_expires_at_ms", decimal(retentionExpiresAt),
    "idle_timeout_ms", decimal(idleTimeout),
    "absolute_timeout_ms", decimal(absoluteTimeout),
    "terminal_retention_ms", decimal(terminalRetention),
    "registration_event_id", eventId,
    "generation", generation
)

-- Keep the record until the retention deadline,
-- rather than deleting it when the idle timeout is reached.
local expirySet = redis.call(
    "PEXPIREAT",
    sessionKey,
    decimal(retentionExpiresAt)
)

if expirySet ~= 1 then
    return "UNAVAILABLE"
end

return "CREATED"