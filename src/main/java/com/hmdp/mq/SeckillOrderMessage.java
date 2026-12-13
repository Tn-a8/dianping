package com.hmdp.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 秒杀订单消息体。
 * 只带三个必要字段，库存与一人一单的判定已经在 Lua 里完成，
 * 消费端只负责把订单落库。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SeckillOrderMessage implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 订单 id，由 RedisIdWorker 生成，同时作为消息 KEYS 便于追溯
     */
    private Long orderId;

    /**
     * 下单用户 id
     */
    private Long userId;

    /**
     * 代金券 id
     */
    private Long voucherId;
}
