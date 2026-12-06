-- Atomically validates an application-managed banking session.
--
-- VALIDATE mode checks session access without extending activity.
-- ACTIVITY mode performs the same checks and then updates activity.
--
-- Both modes may persist an expiration transition.
-- Neither mode may create or reactivate a session.

local MAX_DURATION_MS = 86400000
local MAX_SAFE_INTEGER = 9007199254740991
local MAX_SAFE_INTEGER_TEXT = "9007199254740991"
local MAX_JAVA_LONG_TEXT = "9223372036854775807"

-- Validate the Java-to-Lua execution contract.
-- Reject an invalid internal execution contract.
if #KEYS ~= 2 or #ARGV ~= 4 then
    return "INVALID_STATE"
end

local sessionKey = KEYS[1]
local recoveryGateKey = KEYS[2]

local issuer = ARGV[1]
local sessionId = ARGV[2]
local subject = ARGV[3]
local mode = ARGV[4]

-- Only explicitly supported operations are permitted.
-- An invalid mode must never fall back to activity.
if mode ~= "VALIDATE" and mode ~= "ACTIVITY" then
    return "INVALID_STATE"
end

if sessionKey == recoveryGateKey then
    return "IDENTITY_MISMATCH"
end

local function validText(value, maxBytes)

    return type(value) == "string"
        and #value <= maxBytes
        and string.find(value, "%S") ~= nil
end

-- Accept only canonical decimal integers that can
-- be represented exactly by Lua.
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

-- Compare generations as strings to preserve
-- the complete Java long integer range.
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

-- Reject incomplete authenticated identities.
if not validText(issuer, 2048)
    or not validText(sessionId, 512)
    or not validText(subject, 512) then

    return "IDENTITY_MISMATCH"
end

-- Security validation requires an initialized,
-- authoritative recovery generation.
if redis.call("TYPE", recoveryGateKey).ok ~= "string" then
    return "UNAVAILABLE"
end

local currentGeneration =
    redis.call("GET", recoveryGateKey)

if not validGeneration(currentGeneration) then
    return "UNAVAILABLE"
end

-- Validation must never create a missing session.
local recordType =
    redis.call("TYPE", sessionKey).ok

if recordType == "none" then
    return "NOT_FOUND"
end

if recordType ~= "hash" then
    return "INVALID_STATE"
end

-- Read the common fields shared by sessions
-- and revocation markers.
local recordKind =
    redis.call("HGET", sessionKey, "record_kind")

local storedIssuer =
    redis.call("HGET", sessionKey, "issuer")

local storedSessionId =
    redis.call("HGET", sessionKey, "session_id")

local storedSubject =
    redis.call("HGET", sessionKey, "subject")

local status =
    redis.call("HGET", sessionKey, "status")

-- Missing identity information indicates corruption.
if not validText(storedIssuer, 2048)
    or not validText(storedSessionId, 512) then

    return "INVALID_STATE"
end

-- A record must belong to the requested issuer
-- and individual provider session.
if storedIssuer ~= issuer
    or storedSessionId ~= sessionId then

    return "IDENTITY_MISMATCH"
end

-- Obtain the current Redis server time.
local redisTime = redis.call("TIME")

local now =
    tonumber(redisTime[1]) * 1000
    + math.floor(tonumber(redisTime[2]) / 1000)

if now < 0 or now > MAX_SAFE_INTEGER then
    return "INVALID_STATE"
end

-- A revocation marker is not an authenticated session.
-- It blocks access even when no subject was available
-- in the original provider termination event.
if recordKind == "REVOCATION_MARKER" then

    if status ~= "REVOKED" then
        return "INVALID_STATE"
    end

    -- Subject is optional for trusted provider markers.
    if storedSubject then

        if not validText(storedSubject, 512) then
            return "INVALID_STATE"
        end

        if storedSubject ~= subject then
            return "IDENTITY_MISMATCH"
        end
    end

    local markerExpiry = parseMilliseconds(
        redis.call(
            "HGET",
            sessionKey,
            "retention_expires_at_ms"
        )
    )

    if markerExpiry == nil or markerExpiry <= now then
        return "INVALID_STATE"
    end

    if redis.call("PEXPIRETIME", sessionKey)
        ~= markerExpiry then

        return "INVALID_STATE"
    end

    return "REVOKED"
end

if recordKind ~= "SESSION" then
    return "INVALID_STATE"
end

-- Registered sessions must always have a valid owner.
if not validText(storedSubject, 512) then
    return "INVALID_STATE"
end

if storedSubject ~= subject then
    return "IDENTITY_MISMATCH"
end

-- Read all remaining mandatory session fields.
local stored = redis.call(
    "HMGET",
    sessionKey,
    "generation",
    "registration_event_id",
    "started_at_ms",
    "last_activity_at_ms",
    "idle_expires_at_ms",
    "absolute_expires_at_ms",
    "retention_expires_at_ms",
    "idle_timeout_ms",
    "absolute_timeout_ms",
    "terminal_retention_ms"
)

for i = 1, 10 do

    if not stored[i] then
        return "INVALID_STATE"
    end
end

local generation = stored[1]
local eventId = stored[2]

local startedAt = parseMilliseconds(stored[3])
local lastActivityAt = parseMilliseconds(stored[4])
local idleExpiresAt = parseMilliseconds(stored[5])
local absoluteExpiresAt = parseMilliseconds(stored[6])
local retentionExpiresAt = parseMilliseconds(stored[7])

local idleTimeout = parseMilliseconds(stored[8])
local absoluteTimeout = parseMilliseconds(stored[9])
local terminalRetention = parseMilliseconds(stored[10])

-- Invalid persisted policy or replay-protection data
-- must never be replaced with application defaults.
if not validGeneration(generation)
    or not validText(eventId, 512)
    or startedAt == nil
    or lastActivityAt == nil
    or idleExpiresAt == nil
    or absoluteExpiresAt == nil
    or retentionExpiresAt == nil
    or not validDuration(idleTimeout)
    or not validDuration(absoluteTimeout)
    or not validDuration(terminalRetention)
    or idleTimeout > absoluteTimeout then

    return "INVALID_STATE"
end

-- Validate safe arithmetic before reconstructing
-- the original session deadlines.
if startedAt >
    MAX_SAFE_INTEGER - absoluteTimeout - terminalRetention then

    return "INVALID_STATE"
end

-- Verify immutable timestamps and lifetime policy.
if absoluteExpiresAt ~= startedAt + absoluteTimeout
    or retentionExpiresAt ~= absoluteExpiresAt + terminalRetention
    or lastActivityAt < startedAt
    or lastActivityAt >= absoluteExpiresAt then

    return "INVALID_STATE"
end

-- The idle deadline must correspond to the last
-- qualifying activity and original timeout policy.
local expectedIdleExpiry =
    lastActivityAt + math.min(
        idleTimeout,
        absoluteExpiresAt - lastActivityAt
    )

if idleExpiresAt ~= expectedIdleExpiry then
    return "INVALID_STATE"
end

-- Reject incomplete or incorrectly persisted records.
-- The physical TTL must match the retention deadline.
if redis.call("PEXPIRETIME", sessionKey)
    ~= retentionExpiresAt then

    return "INVALID_STATE"
end

-- Validate the stored lifecycle state.
if status ~= "ACTIVE"
    and status ~= "REVOKED"
    and status ~= "IDLE_EXPIRED"
    and status ~= "ABSOLUTE_EXPIRED" then

    return "INVALID_STATE"
end

-- Sessions from an obsolete recovery generation
-- are logically invalidated without reactivating them.
if generation ~= currentGeneration then
    return "REVOKED"
end

-- Preserve previously recorded terminal states.
if status == "REVOKED"
    or status == "IDLE_EXPIRED"
    or status == "ABSOLUTE_EXPIRED" then

    return status
end

-- Reject clock rollback for an active session.
if now < lastActivityAt then
    return "INVALID_STATE"
end

-- Absolute expiration takes precedence when
-- both deadlines have been reached.
if now >= absoluteExpiresAt then

    redis.call(
        "HSET",
        sessionKey,
        "status",
        "ABSOLUTE_EXPIRED"
    )

    return "ABSOLUTE_EXPIRED"
end

-- Expiration applies at the exact idle deadline.
if now >= idleExpiresAt then

    redis.call(
        "HSET",
        sessionKey,
        "status",
        "IDLE_EXPIRED"
    )

    return "IDLE_EXPIRED"
end

-- All shared security checks have passed.

-- Ordinary validation must never extend inactivity.
if mode == "VALIDATE" then
    return "ACTIVE"
end

-- Only ACTIVITY mode can reach this point.

-- Repeated activity within the same millisecond
-- does not require another Redis write.
if now == lastActivityAt then
    return "ACTIVE"
end

-- Preserve the original absolute session deadline.
local permittedExtension =
    math.min(
        idleTimeout,
        absoluteExpiresAt - now
    )

local newIdleExpiresAt =
    now + permittedExtension

-- Update both activity fields atomically.
-- Original authentication time, absolute expiration,
-- recovery generation and retention remain unchanged.
redis.call(
    "HSET",
    sessionKey,
    "last_activity_at_ms",
    string.format("%.0f", now),
    "idle_expires_at_ms",
    string.format("%.0f", newIdleExpiresAt)
)

return "ACTIVE"