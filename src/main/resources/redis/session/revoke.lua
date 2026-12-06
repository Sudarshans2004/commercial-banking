-- Atomically revokes an application-managed banking session.
--
-- USER mode requires authenticated session ownership.
-- PROVIDER mode requires a trusted identity-provider event.
--
-- Revocation must never reactivate a session or reset
-- the retention deadline of an existing record.

local MARKER_RETENTION_MS = 32400000

local MAX_SAFE_INTEGER = 9007199254740991
local MAX_SAFE_INTEGER_TEXT = "9007199254740991"
local MAX_JAVA_LONG_TEXT = "9223372036854775807"

-- Validate the Java-to-Lua contract.
if #KEYS ~= 2 or #ARGV ~= 4 then
    return "IDENTITY_MISMATCH"
end

local sessionKey = KEYS[1]
local recoveryGateKey = KEYS[2]

local issuer = ARGV[1]
local sessionId = ARGV[2]
local subject = ARGV[3]
local mode = ARGV[4]

if sessionKey == recoveryGateKey then
    return "IDENTITY_MISMATCH"
end

local function validText(value, maxBytes)

    return type(value) == "string"
        and #value <= maxBytes
        and string.find(value, "%S") ~= nil
end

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

-- Redis timestamps must use canonical decimal values
-- within Lua's exact integer representation range.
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

local function decimal(value)
    return string.format("%.0f", value)
end

-- Reject unknown revocation modes.
if mode ~= "USER" and mode ~= "PROVIDER" then
    return "IDENTITY_MISMATCH"
end

-- Both modes require valid issuer and session identifiers.
if not validText(issuer, 2048)
    or not validText(sessionId, 512) then

    return "IDENTITY_MISMATCH"
end

-- User-initiated logout requires an authenticated subject.
if mode == "USER"
    and not validText(subject, 512) then

    return "IDENTITY_MISMATCH"
end

-- Provider revocation must not invent or accept
-- an unnecessary session-owner identity.
if mode == "PROVIDER" and subject ~= "" then
    return "IDENTITY_MISMATCH"
end

-- Do not operate against an uninitialized
-- or malformed recovery gate.
if redis.call("TYPE", recoveryGateKey).ok ~= "string" then
    return "UNAVAILABLE"
end

local currentGeneration =
    redis.call("GET", recoveryGateKey)

if not validGeneration(currentGeneration) then
    return "UNAVAILABLE"
end

local redisTime = redis.call("TIME")

local now =
    tonumber(redisTime[1]) * 1000
    + math.floor(tonumber(redisTime[2]) / 1000)

if now < 0
    or now > MAX_SAFE_INTEGER - MARKER_RETENTION_MS then

    return "UNAVAILABLE"
end

local recordType =
    redis.call("TYPE", sessionKey).ok

-- CASE 1: No existing session record.
--
-- Revocation may arrive before registration.
-- Create a blocking marker under the same session key.
if recordType == "none" then

    local markerExpiry =
        now + MARKER_RETENTION_MS

    redis.call(
        "HSET",
        sessionKey,
        "record_kind", "REVOCATION_MARKER",
        "issuer", issuer,
        "session_id", sessionId,
        "status", "REVOKED",
        "retention_expires_at_ms",
        decimal(markerExpiry)
    )

    -- Preserve the verified owner only when available.
    if mode == "USER" then

        redis.call(
            "HSET",
            sessionKey,
            "subject",
            subject
        )
    end

    local expirySet = redis.call(
        "PEXPIREAT",
        sessionKey,
        decimal(markerExpiry)
    )

    if expirySet ~= 1 then
        return "UNAVAILABLE"
    end

    return "REVOKED"
end

-- Unexpected Redis data types must fail closed.
if recordType ~= "hash" then
    return "UNAVAILABLE"
end

-- CASE 2: An existing session or revocation marker.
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

if not validText(storedIssuer, 2048)
    or not validText(storedSessionId, 512) then

    return "UNAVAILABLE"
end

-- Never revoke a record belonging to a different
-- issuer or individual provider session.
if storedIssuer ~= issuer
    or storedSessionId ~= sessionId then

    return "IDENTITY_MISMATCH"
end

if recordKind ~= "SESSION"
    and recordKind ~= "REVOCATION_MARKER" then

    return "UNAVAILABLE"
end

-- Normal registered sessions must have a valid owner.
if recordKind == "SESSION"
    and not validText(storedSubject, 512) then

    return "UNAVAILABLE"
end

-- Markers may contain a verified owner.
if storedSubject
    and not validText(storedSubject, 512) then

    return "UNAVAILABLE"
end

-- USER mode requires ownership verification.
-- If a provider marker has no owner, ownership cannot
-- be established through that marker alone.
if mode == "USER"
    and storedSubject ~= subject then

    return "IDENTITY_MISMATCH"
end

-- Existing records must have a valid physical
-- expiration matching their stored retention deadline.
local retentionExpiresAt = parseMilliseconds(
    redis.call(
        "HGET",
        sessionKey,
        "retention_expires_at_ms"
    )
)

if retentionExpiresAt == nil
    or retentionExpiresAt <= now then

    return "UNAVAILABLE"
end

if redis.call("PEXPIRETIME", sessionKey)
    ~= retentionExpiresAt then

    return "UNAVAILABLE"
end

-- CASE 3: Existing revocation marker.
-- Duplicate termination must not extend its lifetime.
if recordKind == "REVOCATION_MARKER" then

    if status ~= "REVOKED" then
        return "UNAVAILABLE"
    end

    return "ALREADY_TERMINAL"
end

-- Validate the registered session generation.
local storedGeneration =
    redis.call("HGET", sessionKey, "generation")

if not validGeneration(storedGeneration) then
    return "UNAVAILABLE"
end

-- Revocation is permitted for obsolete generations too.
-- It only makes a session less permissive.

-- CASE 4: Existing terminal session.
-- Preserve the original termination state.
if status == "REVOKED"
    or status == "IDLE_EXPIRED"
    or status == "ABSOLUTE_EXPIRED" then

    return "ALREADY_TERMINAL"
end

if status ~= "ACTIVE" then
    return "UNAVAILABLE"
end

-- CASE 5: Active registered session.
--
-- Change only its lifecycle status.
-- Preserve all timestamps, ownership information,
-- timeout policy and physical expiration.
redis.call(
    "HSET",
    sessionKey,
    "status",
    "REVOKED"
)

return "REVOKED"