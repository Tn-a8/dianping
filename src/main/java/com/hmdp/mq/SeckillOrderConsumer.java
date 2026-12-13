package com.hmdp.mq;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.impl.VoucherOrderTxService;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.ConsumeMode;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

/**
 * 秒杀订单消费者。
 * 事务消息不支持发送端顺序分片，所以这里是并发消费，
 * 幂等由「Redisson 用户锁 + DB 快速查重 + ui_user_voucher 唯一索引」三层保证。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "hmdp.mq.type", havingValue = "rocketmq")
@RocketMQMessageListener(
        topic = RocketMqSeckillOrderSender.TOPIC,
        consumerGroup = "seckill-order-consumer-group",
        consumeMode = ConsumeMode.CONCURRENTLY,
        consumeThreadMax = 32,
        maxReconsumeTimes = 16
)
public class SeckillOrderConsumer implements RocketMQListener<SeckillOrderMessage> {

    @Resource
    private VoucherOrderTxService voucherOrderTxService;

    @Resource
    private VoucherOrderMapper voucherOrderMapper;

    @Resource
    private RedissonClient redissonClient;

    @Override
    public void onMessage(SeckillOrderMessage message) {
        Long userId = message.getUserId();
        RLock lock = redissonClient.getLock("lock:order:" + userId);
        boolean locked = lock.tryLock();
        if (!locked) {
            // 锁竞争是瞬时状态，不是业务终态，抛异常让 RocketMQ 退避重试
            throw new IllegalStateException("获取用户锁失败, orderId=" + message.getOrderId());
        }
        try {
            int count = voucherOrderMapper.selectCount(new QueryWrapper<VoucherOrder>()
                    .eq("user_id", userId)
                    .eq("voucher_id", message.getVoucherId()));
            if (count > 0) {
                log.warn("用户已购买过该优惠券, orderId={}", message.getOrderId());
                return;
            }

            VoucherOrder order = new VoucherOrder()
                    .setId(message.getOrderId())
                    .setUserId(userId)
                    .setVoucherId(message.getVoucherId());
            try {
                voucherOrderTxService.createOrder(order);
            } catch (DuplicateKeyException e) {
                // 唯一索引兜底：重复消息，DB 库存已随事务回滚，正常 ACK
                log.warn("唯一索引拦截重复下单, orderId={}", message.getOrderId());
            } catch (IllegalStateException e) {
                // 库库存不足属于业务终态，重试无意义，正常 ACK
                log.warn("库存不足，订单丢弃, orderId={}", message.getOrderId());
            }
        } finally {
            lock.unlock();
        }
    }
}
