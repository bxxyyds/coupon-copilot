-- 数据库已增发。缓存不存在时由 Java 按最新快照初始化，不能再加一次。
if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end
if redis.call('HGET', KEYS[1], 'status') ~= '0' then return -1 end
if redis.call('HEXISTS', KEYS[1], 'stock') == 0 then return 0 end
redis.call('HINCRBY', KEYS[1], 'stock', ARGV[1])
redis.call('HSET', KEYS[1], 'updateTime', ARGV[2])
return 1
