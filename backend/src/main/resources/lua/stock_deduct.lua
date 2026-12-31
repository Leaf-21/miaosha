-- 原子预减库存（Lua 在 Redis 中单线程执行，天然原子）
-- KEYS[1] = 库存 key：miaosha:stock:{goodsId}
-- KEYS[2] = 已购集合 key：miaosha:bought:{goodsId}
-- ARGV[1] = userId
-- 返回值：1 扣减成功；0 库存不足/已售罄；2 用户已购买过；-1 库存未预热
if redis.call('EXISTS', KEYS[1]) == 0 then
    return -1
end
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then
    return 2
end
local stock = tonumber(redis.call('GET', KEYS[1]))
if stock == nil or stock <= 0 then
    return 0
end
redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[1])
return 1
