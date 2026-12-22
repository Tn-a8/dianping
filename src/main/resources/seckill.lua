-- 1.参数列表
-- 1.1.优惠券id
local voucherId = ARGV[1]
-- 1.2.用户id
local userId = ARGV[2]
-- 1.3.订单id
local orderId = ARGV[3]

-- 2.数据key
-- 2.1.库存key
local stockKey = 'seckill:stock:' .. voucherId
-- 2.2.订单key
local orderKey = 'seckill:order:' .. voucherId

-- 库存 key 不存在时按 0 处理，避免 tonumber(nil) 比较报错
local stock = tonumber(redis.call('get', stockKey) or '0')
if (stock <= 0) then
    return 1
end

if (redis.call('sismember', orderKey, userId)) == 1 then
    return 2
end

redis.call('incrby', stockKey , -1)

redis.call('sadd', orderKey, userId)

redis.call('xadd', 'stream.orders', '*', 'userId', userId, 'voucherId', voucherId, 'id', orderId)
return 0