-- 只允许本次持有者完成或释放。完成回执丢失后再清理也不会删除已完成状态。
if redis.call('GET', KEYS[1]) ~= '0' or redis.call('GET', KEYS[2]) ~= ARGV[1] then
    return 0
end
if ARGV[2] == 'complete' then
    redis.call('SET', KEYS[1], '1', 'EX', ARGV[3])
else
    redis.call('DEL', KEYS[1])
end
redis.call('DEL', KEYS[2])
return 1
