package com.hmdp.service.impl;

import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.mq.SeckillOrderSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisStreamCommands;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("VoucherOrderServiceImpl Redis Stream 消费与自愈单元测试")
class VoucherOrderServiceStreamTest {

    @Mock
    private VoucherOrderMapper voucherOrderMapper;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private StreamOperations<String, Object, Object> streamOperations;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RLock rLock;

    @Mock
    private VoucherOrderTxService voucherOrderTxService;

    @Mock
    private SeckillOrderSender seckillOrderSender;

    @InjectMocks
    private VoucherOrderServiceImpl voucherOrderService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(voucherOrderService, "baseMapper", voucherOrderMapper);
    }

    private MapRecord<String, Object, Object> sampleRecord(String recordId) {
        Map<Object, Object> map = new HashMap<>();
        map.put("id", "90001");
        map.put("userId", "1001");
        map.put("voucherId", "12");
        return StreamRecords.newRecord()
                .in(VoucherOrderServiceImpl.STREAM_ORDERS_KEY)
                .withId(RecordId.of(recordId))
                .ofMap(map);
    }

    @Test
    @DisplayName("拿用户锁失败时抛出可重试异常，外层跳过 XACK 避免静默丢单")
    void processStreamRecord_lockFailed_throwsAndSkipsAck() {
        when(redissonClient.getLock("lock:order:1001")).thenReturn(rLock);
        when(rLock.tryLock()).thenReturn(false);

        MapRecord<String, Object, Object> record = sampleRecord("1700000000000-0");
        assertThrows(IllegalStateException.class, () -> voucherOrderService.processStreamRecord(record));

        verify(stringRedisTemplate, never()).opsForStream();
        verify(rLock, never()).unlock();
        verifyNoInteractions(voucherOrderTxService);
    }

    @Test
    @DisplayName("pending 重试前 4 次失败不 ACK，第 5 次达到上限后执行 XACK 并清理计数防毒消息阻塞")
    void retryPendingRecord_acksAfterMaxRetries() {
        when(redissonClient.getLock("lock:order:1001")).thenReturn(rLock);
        when(rLock.tryLock()).thenReturn(false);
        when(stringRedisTemplate.opsForStream()).thenReturn(streamOperations);

        MapRecord<String, Object, Object> record = sampleRecord("1700000000001-0");
        Map<String, Integer> retryCounts = new HashMap<>();

        for (int i = 1; i < VoucherOrderServiceImpl.MAX_PENDING_RETRIES; i++) {
            boolean done = voucherOrderService.retryPendingRecord(record, retryCounts);
            assertFalse(done);
            assertEquals(i, retryCounts.get("1700000000001-0"));
        }
        verify(streamOperations, never()).acknowledge(anyString(), anyString(), any(RecordId.class));

        boolean finalDone = voucherOrderService.retryPendingRecord(record, retryCounts);
        assertTrue(finalDone);
        assertFalse(retryCounts.containsKey("1700000000001-0"));
        verify(streamOperations, times(1)).acknowledge(
                VoucherOrderServiceImpl.STREAM_ORDERS_KEY,
                VoucherOrderServiceImpl.STREAM_GROUP,
                record.getId()
        );
    }

    @Test
    @DisplayName("ensureStreamGroupExists 调用 xGroupCreate(..., mkStream=true) 并忽略 BUSYGROUP")
    void ensureStreamGroupExists_createsWithMkStreamAndIgnoresBusyGroup() {
        RedisConnection connection = mock(RedisConnection.class);
        RedisStreamCommands streamCommands = mock(RedisStreamCommands.class);
        when(connection.streamCommands()).thenReturn(streamCommands);
        when(stringRedisTemplate.execute(any(RedisCallback.class))).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            RedisCallback<String> cb = inv.getArgument(0);
            return cb.doInRedis(connection);
        });

        assertDoesNotThrow(() -> voucherOrderService.ensureStreamGroupExists());
        verify(streamCommands).xGroupCreate(
                eq(VoucherOrderServiceImpl.STREAM_ORDERS_KEY.getBytes(StandardCharsets.UTF_8)),
                eq(VoucherOrderServiceImpl.STREAM_GROUP),
                eq(ReadOffset.from("0")),
                eq(true)
        );

        // 模拟已存在组返回 BUSYGROUP，不应抛异常
        when(stringRedisTemplate.execute(any(RedisCallback.class)))
                .thenThrow(new RuntimeException("BUSYGROUP Consumer Group name already exists"));
        assertDoesNotThrow(() -> voucherOrderService.ensureStreamGroupExists());
    }
}
