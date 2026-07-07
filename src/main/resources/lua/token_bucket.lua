-- ============================================================
--  FluxGuard — Token Bucket Algorithm (Redis Lua)
-- ============================================================
--
-- State: Redis Hash  key → { tokens, timestamp }
--
-- KEYS[1]  : rate-limit key  (e.g. "fg:tb:user42:/api/data")
-- ARGV[1]  : capacity        (integer — max token count)
-- ARGV[2]  : refill_rate     (integer — tokens refilled per second)
-- ARGV[3]  : now_ms          (integer — current epoch in milliseconds)
-- ARGV[4]  : requested       (integer — tokens to consume, normally 1)
--
-- Returns: { allowed:int(0|1), remaining:int, retry_after_ms:int }
-- ============================================================

local key         = KEYS[1]
local capacity    = tonumber(ARGV[1])
local refill_rate = tonumber(ARGV[2])   -- tokens per second
local now_ms      = tonumber(ARGV[3])
local requested   = tonumber(ARGV[4])

-- Load existing state from Redis
local data      = redis.call('HMGET', key, 'tokens', 'timestamp')
local tokens    = tonumber(data[1])
local last_ms   = tonumber(data[2])

-- Initialise bucket on first access
if tokens == nil or last_ms == nil then
    tokens  = capacity
    last_ms = now_ms
end

-- ── Refill ──────────────────────────────────────────────────
-- elapsed is capped at 0 to avoid negative drift if clock skew
local elapsed_ms = math.max(0, now_ms - last_ms)
local refilled   = (elapsed_ms / 1000.0) * refill_rate
tokens = math.min(capacity, tokens + refilled)

-- ── Consume ─────────────────────────────────────────────────
local allowed       = 0
local retry_after   = 0

if tokens >= requested then
    tokens  = tokens - requested
    allowed = 1
else
    -- How many ms until we have enough tokens?
    local deficit  = requested - tokens
    retry_after = math.ceil((deficit / refill_rate) * 1000)
end

-- ── Persist ─────────────────────────────────────────────────
redis.call('HMSET', key, 'tokens', tokens, 'timestamp', now_ms)
-- TTL: enough time to refill the whole bucket + buffer
local ttl_seconds = math.ceil(capacity / refill_rate) + 60
redis.call('EXPIRE', key, ttl_seconds)

-- Return as integers (Lua→Redis protocol loses floats)
return { allowed, math.floor(tokens), retry_after }
