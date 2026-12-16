-- 不为缺失或过期的模板新建没有 TTL 的残缺 Hash。
if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end
redis.call('HSET', KEYS[1], 'status', '1', 'updateTime', ARGV[1])
return 1
