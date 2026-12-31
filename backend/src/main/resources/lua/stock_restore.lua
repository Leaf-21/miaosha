-- 回补 Redis 库存（与一次成功预减严格配对：下单事务失败 / 订单超时取消 / 重复消息退款）
-- KEYS[1] = 库存 key：miaosha:stock:{goodsId}
-- KEYS[2] = 已购集合 key：miaosha:bought:{goodsId}
-- ARGV[1] = userId
-- ARGV[2] = 是否移除已购标记：'1' 移除 / '0' 保留
if redis.call('EXISTS', KEYS[1]) == 1 then
    redis.call('INCR', KEYS[1])
end
if ARGV[2] == '1' then
    redis.call('SREM', KEYS[2], ARGV[1])
end
return 1
