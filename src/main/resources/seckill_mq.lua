-- 秒杀资格校验（RocketMQ 事务消息版）
-- 与 seckill.lua 的唯一差异：不再 xadd，消息由事务消息投递，
-- 这里只留一个带 TTL 的受理标记，供 Broker 回查判断本地事务是否执行过。
-- ARGV[1] voucherId ARGV[2] userId ARGV[3] orderId
-- 返回：0 成功；1 库存不足；2 重复下单
local voucherId = ARGV[1]
local userId = ARGV[2]
local orderId = ARGV[3]

-- 库存 key
local stockKey = 'seckill:stock:' .. voucherId
-- 一人一单 key
local orderKey = 'seckill:order:' .. voucherId
-- 事务受理标记 key
local reqKey = 'seckill:req:' .. orderId

-- 库存 key 不存在时按 0 处理，避免 tonumber(nil) 比较报错
local stock = tonumber(redis.call('get', stockKey) or '0')
if stock <= 0 then
    return 1
end

if redis.call('sismember', orderKey, userId) == 1 then
    return 2
end

redis.call('incrby', stockKey, -1)
redis.call('sadd', orderKey, userId)
-- TTL 取 2 天，远大于回查窗口（transactionCheckMax × transactionCheckInterval）
redis.call('set', reqKey, voucherId .. ':' .. userId, 'EX', 172800)
return 0
