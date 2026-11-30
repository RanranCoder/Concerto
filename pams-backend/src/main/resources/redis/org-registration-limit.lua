local attemptsKey, successesKey, pendingKey = KEYS[1], KEYS[2], KEYS[3]
local action, reservation = ARGV[1], ARGV[2]
local successLimit, successWindow = tonumber(ARGV[3]), tonumber(ARGV[4])
local attemptLimit, attemptWindow = tonumber(ARGV[5]), tonumber(ARGV[6])
local leaseMillis = 120000

local function counter(key)
    local count = tonumber(redis.call('GET', key) or '0')
    local ttl = redis.call('PTTL', key)
    if ttl < 1 then return 0, 0 end
    return count, ttl
end

local function restore(key, count, ttl, localCount, localTtl, limit)
    if localTtl > 0 and (localCount > count or (localCount >= limit and localTtl > ttl)) then
        count, ttl = math.max(count, localCount), math.max(ttl, localTtl)
        redis.call('SET', key, count, 'PX', ttl)
    end
    return count, ttl
end

local attempts, attemptTtl = counter(attemptsKey)
local successes, successTtl = counter(successesKey)

if action == 'RESERVE' then
    successes, successTtl = restore(successesKey, successes, successTtl, tonumber(ARGV[7]), tonumber(ARGV[8]), successLimit)
    attempts, attemptTtl = restore(attemptsKey, attempts, attemptTtl, tonumber(ARGV[9]), tonumber(ARGV[10]), attemptLimit)
    if successes >= successLimit then return {1, successes, successTtl, attempts, attemptTtl} end
    if attempts >= attemptLimit then return {2, successes, successTtl, attempts, attemptTtl} end

    local time = redis.call('TIME')
    local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
    redis.call('ZREMRANGEBYSCORE', pendingKey, '-inf', now)
    if successes + redis.call('ZCARD', pendingKey) >= successLimit then
        return {3, successes, successTtl, attempts, attemptTtl}
    end

    if attemptTtl < 1 then attemptTtl = attemptWindow end
    attempts = attempts + 1
    redis.call('SET', attemptsKey, attempts, 'PX', attemptTtl)
    redis.call('ZADD', pendingKey, now + leaseMillis, reservation)
    redis.call('PEXPIRE', pendingKey, leaseMillis)
elseif redis.call('ZSCORE', pendingKey, reservation) then
    if action == 'COMMIT' then
        if successTtl < 1 then successTtl = successWindow end
        successes = successes + 1
        redis.call('SET', successesKey, successes, 'PX', successTtl)
    end
    redis.call('ZREM', pendingKey, reservation)
end

return {0, successes, successTtl, attempts, attemptTtl}
