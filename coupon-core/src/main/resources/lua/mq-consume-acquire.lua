-- KEYS: 状态、持有者。ARGV: 本次消费令牌、TTL 秒数。
local state = redis.call('GET', KEYS[1])
if state == '1' then return 1 end
if state == '0' then return 0 end
if state then return -1 end

redis.call('SET', KEYS[1], '0', 'EX', ARGV[2])
redis.call('SET', KEYS[2], ARGV[1], 'EX', ARGV[2])
return 2
