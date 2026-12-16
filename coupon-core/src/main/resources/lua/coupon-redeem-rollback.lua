-- 消费提交后只清除在途标记。确认未发送时才退库存和用户计数。
if redis.call('HGET', KEYS[3], ARGV[4]) ~= ARGV[3] then return 0 end
if ARGV[2] == 'rollback' then
    if redis.call('GET', KEYS[2]) ~= ARGV[1] then return 0 end
    if redis.call('HEXISTS', KEYS[1], 'stock') == 0 then return 0 end
    redis.call('HINCRBY', KEYS[1], 'stock', 1)
    redis.call('DECR', KEYS[2])
end
redis.call('HDEL', KEYS[3], ARGV[4])
local user = 'u:' .. ARGV[3]
if redis.call('HINCRBY', KEYS[3], user, -1) == 0 then
    redis.call('HDEL', KEYS[3], user)
end
return 1
