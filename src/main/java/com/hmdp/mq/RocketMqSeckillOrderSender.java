package com.hmdp.mq;

import com.hmdp.dto.Result;
import com.hmdp.utils.RedisIdWorker;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

/**
 * RocketMQ 事务消息版投递。
 * 先发半消息（对消费者不可见），再执行本地事务（seckill_mq.lua），
 * 由监听器决定 commit 还是 rollback，从而消除「库存已扣、消息没发出」的窗口。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "hmdp.mq.type", havingValue = "rocketmq")
public class RocketMqSeckillOrderSender implements SeckillOrderSender {

    /**
     * 秒杀订单主题，消费者组见 SeckillOrderConsumer
     */
    public static final String TOPIC = "seckill-order-topic";

    @Resource
    private RocketMQTemplate rocketMQTemplate;

    @Resource
    private RedisIdWorker redisIdWorker;

    @Override
    public Result send(Long voucherId) {
        Long userId = UserHolder.getUser().getId();
        Long orderId = redisIdWorker.nextId("order");

        TxContext ctx = new TxContext(new SeckillOrderMessage(orderId, userId, voucherId));
        Message<SeckillOrderMessage> message = MessageBuilder.withPayload(ctx.getMessage())
                .setHeader(RocketMQHeaders.KEYS, orderId.toString())
                .build();

        TransactionSendResult sendResult;
        try {
            sendResult = rocketMQTemplate.sendMessageInTransaction(TOPIC, message, ctx);
        } catch (Exception e) {
            // 半消息没发出去，Lua 尚未执行，Redis 库存未扣，直接失败是安全的
            log.error("半消息发送失败, orderId={}", orderId, e);
            return Result.fail("系统繁忙，请稍后重试");
        }

        if (sendResult != null
                && sendResult.getLocalTransactionState() == LocalTransactionState.COMMIT_MESSAGE) {
            return Result.ok(orderId);
        }
        if (sendResult != null
                && sendResult.getLocalTransactionState() == LocalTransactionState.ROLLBACK_MESSAGE) {
            return Result.fail(ctx.getLuaCode() == 1 ? "库存不足" : "不能重复下单");
        }
        log.warn("秒杀事务消息状态未决，交由 Broker 回查, orderId={}, state={}",
                orderId, sendResult == null ? null : sendResult.getLocalTransactionState());
        return Result.fail("下单结果确认中，请稍后查询订单");
    }
}
