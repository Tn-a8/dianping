package com.hmdp.mq;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.impl.VoucherOrderTxService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("SeckillOrderConsumer 单元测试")
class SeckillOrderConsumerTest {

    @Mock
    private VoucherOrderTxService voucherOrderTxService;

    @Mock
    private VoucherOrderMapper voucherOrderMapper;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RLock rLock;

    @InjectMocks
    private SeckillOrderConsumer consumer;

    @Test
    @DisplayName("正常消费：加锁 -> DB 查重通过 -> 事务落库 -> 释放锁")
    void onMessage_success_createsOrderAndUnlocks() {
        SeckillOrderMessage msg = new SeckillOrderMessage(30001L, 1001L, 501L);
        when(redissonClient.getLock("lock:order:1001")).thenReturn(rLock);
        when(rLock.tryLock()).thenReturn(true);
        when(voucherOrderMapper.selectCount(any(Wrapper.class))).thenReturn(0);

        consumer.onMessage(msg);

        ArgumentCaptor<VoucherOrder> orderCaptor = ArgumentCaptor.forClass(VoucherOrder.class);
        verify(voucherOrderTxService).createOrder(orderCaptor.capture());
        VoucherOrder created = orderCaptor.getValue();
        assertEquals(30001L, created.getId());
        assertEquals(1001L, created.getUserId());
        assertEquals(501L, created.getVoucherId());
        verify(rLock).unlock();
    }

    @Test
    @DisplayName("获取用户锁失败时抛出异常触发 RocketMQ 重试，且不释放未持有的锁")
    void onMessage_lockFailed_throwsForRetryAndDoesNotUnlock() {
        SeckillOrderMessage msg = new SeckillOrderMessage(30002L, 1001L, 501L);
        when(redissonClient.getLock("lock:order:1001")).thenReturn(rLock);
        when(rLock.tryLock()).thenReturn(false);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> consumer.onMessage(msg));
        assertTrue(ex.getMessage().contains("30002"));

        verify(voucherOrderMapper, never()).selectCount(any());
        verify(voucherOrderTxService, never()).createOrder(any());
        verify(rLock, never()).unlock();
    }

    @Test
    @DisplayName("DB 快速查重发现已下单时直接返回（正常 ACK）并释放锁")
    void onMessage_alreadyPurchased_returnsWithoutCreatingOrder() {
        SeckillOrderMessage msg = new SeckillOrderMessage(30003L, 1001L, 501L);
        when(redissonClient.getLock("lock:order:1001")).thenReturn(rLock);
        when(rLock.tryLock()).thenReturn(true);
        when(voucherOrderMapper.selectCount(any(Wrapper.class))).thenReturn(1);

        assertDoesNotThrow(() -> consumer.onMessage(msg));

        verify(voucherOrderTxService, never()).createOrder(any());
        verify(rLock).unlock();
    }

    @Test
    @DisplayName("唯一索引冲突抛 DuplicateKeyException 时吞掉异常（正常 ACK）并释放锁")
    void onMessage_duplicateKeyException_swallowedAndUnlocks() {
        SeckillOrderMessage msg = new SeckillOrderMessage(30004L, 1001L, 501L);
        when(redissonClient.getLock("lock:order:1001")).thenReturn(rLock);
        when(rLock.tryLock()).thenReturn(true);
        when(voucherOrderMapper.selectCount(any(Wrapper.class))).thenReturn(0);
        doThrow(new DuplicateKeyException("ui_user_voucher")).when(voucherOrderTxService).createOrder(any());

        assertDoesNotThrow(() -> consumer.onMessage(msg));

        verify(voucherOrderTxService).createOrder(any());
        verify(rLock).unlock();
    }

    @Test
    @DisplayName("DB 库存不足抛 IllegalStateException 时吞掉异常（正常 ACK）并释放锁")
    void onMessage_stockInsufficientException_swallowedAndUnlocks() {
        SeckillOrderMessage msg = new SeckillOrderMessage(30005L, 1001L, 501L);
        when(redissonClient.getLock("lock:order:1001")).thenReturn(rLock);
        when(rLock.tryLock()).thenReturn(true);
        when(voucherOrderMapper.selectCount(any(Wrapper.class))).thenReturn(0);
        doThrow(new IllegalStateException("库存不足")).when(voucherOrderTxService).createOrder(any());

        assertDoesNotThrow(() -> consumer.onMessage(msg));

        verify(voucherOrderTxService).createOrder(any());
        verify(rLock).unlock();
    }

    @Test
    @DisplayName("基础设施异常（非业务终态）向上抛出以便 RocketMQ 重试，同时释放锁")
    void onMessage_infrastructureException_rethrowsAndUnlocks() {
        SeckillOrderMessage msg = new SeckillOrderMessage(30006L, 1001L, 501L);
        when(redissonClient.getLock("lock:order:1001")).thenReturn(rLock);
        when(rLock.tryLock()).thenReturn(true);
        when(voucherOrderMapper.selectCount(any(Wrapper.class))).thenReturn(0);
        doThrow(new RuntimeException("DB connection lost")).when(voucherOrderTxService).createOrder(any());

        RuntimeException ex = assertThrows(RuntimeException.class, () -> consumer.onMessage(msg));
        assertEquals("DB connection lost", ex.getMessage());

        verify(rLock).unlock();
    }
}
