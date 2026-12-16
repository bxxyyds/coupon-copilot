-- KEYS: 模板 Hash、用户计数、待落库记录。ARGV: 店铺、开始秒、结束秒、限领数、用户、消息、可选历史序号。
-- ID 始终按字符串比较，避免 Lua double 截断雪花 ID。
local tpl = redis.call('HMGET', KEYS[1], 'shopId', 'status', 'stock')
if not tpl[1] then return -1 end
if tpl[1] ~= ARGV[1] then return -7 end
if tpl[2] ~= '0' then return -2 end
local now = tonumber(redis.call('TIME')[1])
local start, finish, limit = tonumber(ARGV[2]), tonumber(ARGV[3]), tonumber(ARGV[4])
if not start or not finish or not limit or limit < 1 or limit > 2147483647 then return -8 end
if now < start then return -5 end
if now >= finish then return -6 end
if not tpl[3] or not string.match(tpl[3], '^%d+$') then return -8 end
if tonumber(tpl[3]) <= 0 then return -3 end

-- 首次缺少计数时让 Java 查询历史。重试时优先使用其他并发请求已写入的值。
local saved = redis.call('GET', KEYS[2])
local user = 'u:' .. ARGV[5]
-- 此用户还有在途消息时，不能拿滞后的数据库序号覆盖丢失的计数。
if not saved and redis.call('HEXISTS', KEYS[3], user) == 1 then return -10 end
local count = saved or ARGV[7]
if not count then return -9 end
if not string.match(count, '^%d+$') then return -8 end
count = tonumber(count)
if count >= limit then
    if not saved then redis.call('SET', KEYS[2], count, 'EXAT', finish) end
    return -4
end
redis.call('HINCRBY', KEYS[1], 'stock', -1)
redis.call('SET', KEYS[2], count + 1, 'EXAT', finish)
redis.call('HSET', KEYS[3], ARGV[6], ARGV[5])
redis.call('HINCRBY', KEYS[3], user, 1)
redis.call('EXPIREAT', KEYS[3], finish)
return count + 1
