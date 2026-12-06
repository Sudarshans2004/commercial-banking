-- Verifies that Redis receives keys and arguments correctly.
-- This test script does not modify any Redis data.

local sessionKey = KEYS[1]
local message = ARGV[1]

return sessionKey .. ":" .. message