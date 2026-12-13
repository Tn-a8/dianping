package com.hmdp.mq;

import com.hmdp.dto.Result;
import com.hmdp.utils.RedisIdWorker;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.Collections;

/**
 * Redis Stream 版投递：与原逻辑完全一致。
 * seckill.lua 内部完成「扣库存 + 一人一单 + xadd stream.orders」，
 * 后台由 VoucherOrderServiceImpl 里的单线程消费者落库。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "hmdp.mq.type", havingValue = "stream", matchIfMissing = true)
public class StreamSeckillOrderSender implements SeckillOrderSender {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private RedisIdWorker redisIdWorker;

    @Resource(name = "seckillScript")
    private DefaultRedisScript<Long> seckillScript;

    @Override
    public Result send(Long voucherId) {
        Long userId = UserHolder.getUser().getId();
        Long orderId = redisIdWorker.nextId("order");

        Long result = stringRedisTemplate.execute(seckillScript, Collections.emptyList(),
                voucherId.toString(), userId.toString(), orderId.toString());

        int r = result == null ? -1 : result.intValue();
        if (r != 0) {
            return Result.fail(r == 1 ? "库存不足" : "不能重复下单");
        }
        return Result.ok(orderId);
    }
}
