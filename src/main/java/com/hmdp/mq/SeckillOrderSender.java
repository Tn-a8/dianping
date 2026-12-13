package com.hmdp.mq;

import com.hmdp.dto.Result;

/**
 * 秒杀下单投递入口。
 * 两个实现由 hmdp.mq.type 决定装配哪一个：
 * stream  → StreamSeckillOrderSender，保持原有 Redis Stream 行为
 * rocketmq → RocketMqSeckillOrderSender，走事务消息
 */
public interface SeckillOrderSender {

    /**
     * 校验秒杀资格并投递订单
     *
     * @param voucherId 代金券 id
     * @return 成功时返回订单 id
     */
    Result send(Long voucherId);
}
