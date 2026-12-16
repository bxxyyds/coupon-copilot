-- 仅明确回滚时调用。序号不一致说明计数已变化，不可回退他人的领取资格。
if redis.call('GET', KEYS[2]) ~= ARGV[1] then return 0 end
if redis.call('HEXISTS', KEYS[1], 'stock') == 0 then return 0 end
redis.call('HINCRBY', KEYS[1], 'stock', 1)
if ARGV[2] == 'duplicate' then
    -- 唯一索引冲突意味着计数可能过旧，下一次从 MySQL 恢复。
    redis.call('DEL', KEYS[2])
else
    redis.call('DECR', KEYS[2])
end
return 1
