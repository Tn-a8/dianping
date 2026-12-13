package com.hmdp.mq;

import cn.hutool.json.JSONUtil;
import com.hmdp.utils.RedisConstants;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionState;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.messaging.Message;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/**
 * 事务消息监听器：本地事务就是执行 seckill_mq.lua。
 * 关键约定：catch 块一律返回 UNKNOWN，让 Broker 下个周期继续回查；
 * 只有「确定读到」或「确定没读到」时才给出 COMMIT / ROLLBACK。
 */
@Slf4j
@Component
@RocketMQTransactionListener
@ConditionalOnProperty(name = "hmdp.mq.type", havingValue = "rocketmq")
public class SeckillTxListener implements RocketMQLocalTransactionListener {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource(name = "seckillMqScript")
    private DefaultRedisScript<Long> seckillMqScript;

    /**
     * 执行本地事务：扣 Redis 库存 + 一人一单 + 写受理标记
     */
    @Override
    public RocketMQLocalTransactionState executeLocalTransaction(Message msg, Object arg) {
        TxContext ctx = (TxContext) arg;
        SeckillOrderMessage order = ctx.getMessage();
        try {
            Long result = stringRedisTemplate.execute(seckillMqScript, Collections.emptyList(),
                    order.getVoucherId().toString(),
                    order.getUserId().toString(),
                    order.getOrderId().toString());

            if (result == null) {
                return RocketMQLocalTransactionState.UNKNOWN;
            }
            ctx.setLuaCode(result.intValue());
            return result == 0
                    ? RocketMQLocalTransactionState.COMMIT
                    : RocketMQLocalTransactionState.ROLLBACK;
        } catch (Exception e) {
            // Redis 超时等异常：状态未知，交给回查，不能直接 ROLLBACK
            log.error("本地事务执行异常, orderId={}", order.getOrderId(), e);
            return RocketMQLocalTransactionState.UNKNOWN;
        }
    }

    /**
     * Broker 回查：Redis 里有受理标记说明 Lua 执行过，提交消息；否则回滚。
     * 注意 arg 在回查时必然为 null，只能从 payload 还原消息。
     */
    @Override
    public RocketMQLocalTransactionState checkLocalTransaction(Message msg) {
        SeckillOrderMessage order = parsePayload(msg);
        if (order == null) {
            return RocketMQLocalTransactionState.UNKNOWN;
        }
        try {
            Boolean exists = stringRedisTemplate.hasKey(
                    RedisConstants.SECKILL_REQ_KEY + order.getOrderId());
            return Boolean.TRUE.equals(exists)
                    ? RocketMQLocalTransactionState.COMMIT
                    : RocketMQLocalTransactionState.ROLLBACK;
        } catch (Exception e) {
            // 判定依据本身不可用，不能当成「没执行」，否则订单会被静默丢弃
            log.error("回查异常, orderId={}", order.getOrderId(), e);
            return RocketMQLocalTransactionState.UNKNOWN;
        }
    }

    private SeckillOrderMessage parsePayload(Message msg) {
        try {
            Object payload = msg.getPayload();
            String json = payload instanceof byte[]
                    ? new String((byte[]) payload, StandardCharsets.UTF_8)
                    : String.valueOf(payload);
            return JSONUtil.toBean(json, SeckillOrderMessage.class);
        } catch (Exception e) {
            log.error("回查消息反序列化失败", e);
            return null;
        }
    }
}
