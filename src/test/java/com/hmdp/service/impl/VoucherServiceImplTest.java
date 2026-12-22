package com.hmdp.service.impl;

import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.Voucher;
import com.hmdp.mapper.VoucherMapper;
import com.hmdp.service.ISeckillVoucherService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("VoucherServiceImpl 秒杀券创建与事务后写 Redis 单元测试")
class VoucherServiceImplTest {

    @Mock
    private VoucherMapper voucherMapper;

    @Mock
    private ISeckillVoucherService seckillVoucherService;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @InjectMocks
    private VoucherServiceImpl voucherService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(voucherService, "baseMapper", voucherMapper);
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("stock 为空、为负数或结束时间早于开始时间时返回失败，不写库也不写 Redis")
    void addSeckillVoucher_invalidParams_returnsFail() {
        Result nullStock = voucherService.addSeckillVoucher(new Voucher().setTitle("测试券"));
        assertFalse(Boolean.TRUE.equals(nullStock.getSuccess()));
        assertEquals("秒杀库存不能为空且不能小于0", nullStock.getErrorMsg());

        Result negativeStock = voucherService.addSeckillVoucher(new Voucher().setStock(-1));
        assertFalse(Boolean.TRUE.equals(negativeStock.getSuccess()));
        assertEquals("秒杀库存不能为空且不能小于0", negativeStock.getErrorMsg());

        LocalDateTime now = LocalDateTime.now();
        Result badTime = voucherService.addSeckillVoucher(
                new Voucher().setStock(10).setBeginTime(now).setEndTime(now.minusHours(1)));
        assertFalse(Boolean.TRUE.equals(badTime.getSuccess()));
        assertEquals("秒杀结束时间必须晚于开始时间", badTime.getErrorMsg());

        verify(voucherMapper, never()).insert(any());
        verify(seckillVoucherService, never()).save(any());
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    @DisplayName("活跃事务中延迟到 afterCommit 才写 Redis；事务未提交（回滚）不写 Redis")
    void addSeckillVoucher_writesRedisOnlyAfterTransactionCommit() {
        TransactionSynchronizationManager.initSynchronization();
        when(voucherMapper.insert(any(Voucher.class))).thenAnswer(inv -> {
            ((Voucher) inv.getArgument(0)).setId(88L);
            return 1;
        });
        when(seckillVoucherService.save(any(SeckillVoucher.class))).thenReturn(true);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);

        LocalDateTime now = LocalDateTime.now();
        Voucher voucher = new Voucher()
                .setTitle("100元秒杀券")
                .setStock(50)
                .setBeginTime(now)
                .setEndTime(now.plusHours(2));

        Result result = voucherService.addSeckillVoucher(voucher);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        assertEquals(88L, result.getData());
        // 事务尚未提交前，不能提前写入 Redis
        verify(valueOperations, never()).set(anyString(), anyString());

        // 模拟事务提交触发 afterCommit
        List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
        assertEquals(1, syncs.size());
        syncs.forEach(TransactionSynchronization::afterCommit);

        verify(valueOperations, times(1)).set("seckill:stock:88", "50");
    }

    @Test
    @DisplayName("afterCommit 写 Redis 异常时捕获记录告警，不抛出破坏已提交事务")
    void addSeckillVoucher_redisFailureAfterCommit_doesNotThrow() {
        TransactionSynchronizationManager.initSynchronization();
        when(voucherMapper.insert(any(Voucher.class))).thenAnswer(inv -> {
            ((Voucher) inv.getArgument(0)).setId(89L);
            return 1;
        });
        when(seckillVoucherService.save(any(SeckillVoucher.class))).thenReturn(true);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        doThrow(new RuntimeException("redis down")).when(valueOperations).set("seckill:stock:89", "20");

        Result result = voucherService.addSeckillVoucher(new Voucher().setStock(20));
        assertTrue(Boolean.TRUE.equals(result.getSuccess()));

        List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
        assertDoesNotThrow(() -> syncs.forEach(TransactionSynchronization::afterCommit));
    }
}
