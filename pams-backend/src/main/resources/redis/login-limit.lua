local key = KEYS[1]
local action, limit, window = ARGV[1], tonumber(ARGV[2]), tonumber(ARGV[3])
local stored = redis.call('GET', key)
local count = tonumber(stored or '0')
local ttl = redis.call('PTTL', key)
local localCount, localTtl = tonumber(ARGV[4]), tonumber(ARGV[5])
if ttl < 1 then stored, count = false, 0 end

if localTtl > 0 and localCount > count and (not stored or ARGV[6] == '1') then
    count, ttl = localCount, math.max(ttl, localTtl)
    redis.call('SET', key, count, 'PX', ttl)
end

if count >= limit then
    return {1, count, ttl}
end

if action == 'FAILURE' then
    if count == 0 then ttl = window end
    count = count + 1
    redis.call('SET', key, count, 'PX', ttl)
elseif action == 'SUCCESS' then
    -- Keep a zero until the old window expires so another node cannot restore an old clean mirror.
    if count > 0 then redis.call('SET', key, 0, 'PX', ttl) end
    count, ttl = 0, 0
end

return {0, count, ttl}
