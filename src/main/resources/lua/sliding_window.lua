-- ============================================================
--  FluxGuard — Sliding Window Log Algorithm (Redis Lua)
-- ============================================================
--
-- State: Redis Sorted Set  key → { member: "ts:seq", score: timestamp_ms }
--        Auxiliary counter key  → integer sequence for unique members
--
-- KEYS[1]  : rate-limit key  (e.g. "fg:sw:user42:/api/search")
-- ARGV[1]  : limit           (integer — max requests in window)
-- ARGV[2]  : window_ms       (integer — window size in milliseconds)
-- ARGV[3]  : now_ms          (integer — current epoch in milliseconds)
--
-- Returns: { allowed:int(0|1), remaining:int, retry_after_ms:int }
-- ============================================================

local key        = KEYS[1]
local seq_key    = key .. ':seq'
local limit      = tonumber(ARGV[1])
local window_ms  = tonumber(ARGV[2])
local now_ms     = tonumber(ARGV[3])

-- ── Evict expired entries ────────────────────────────────────
-- Remove all members with score < (now - window)
local clear_before = now_ms - window_ms
redis.call('ZREMRANGEBYSCORE', key, '-inf', clear_before)

-- ── Count requests in the current window ────────────────────
local count     = tonumber(redis.call('ZCARD', key))
local remaining = limit - count
local allowed   = 0
local retry_after = 0

if count < limit then
    -- Unique member = "timestamp:sequence" (avoids duplicate score collisions)
    local seq    = redis.call('INCR', seq_key)
    local member = now_ms .. ':' .. seq
    redis.call('ZADD', key, now_ms, member)

    -- Refresh TTL — window_ms / 1000 rounded up + 1s buffer
    local ttl = math.ceil(window_ms / 1000) + 1
    redis.call('EXPIRE', key,     ttl)
    redis.call('EXPIRE', seq_key, ttl)

    allowed   = 1
    remaining = remaining - 1
else
    -- Calculate retry_after from the oldest entry in the window
    local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
    if #oldest >= 2 then
        local oldest_ms = tonumber(oldest[2])
        retry_after = math.max(0, math.ceil(oldest_ms + window_ms - now_ms))
    end
end

return { allowed, math.max(0, remaining), retry_after }
