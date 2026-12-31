-- 固定窗口限流
-- KEYS[1] = 限流 key：miaosha:rl:{subject}:{uri}
-- ARGV[1] = 窗口秒数；ARGV[2] = 窗口内最大请求数
-- 返回值：1 放行；0 被限流
local current = redis.call('INCR', KEYS[1])
if current == 1 then
    redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
end
if current > tonumber(ARGV[2]) then
    return 0
end
return 1
