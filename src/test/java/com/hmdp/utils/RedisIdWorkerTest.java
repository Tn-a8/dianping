package com.hmdp.utils;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("RedisIdWorker 全局唯一 ID 生成单元测试")
class RedisIdWorkerTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @InjectMocks
    private RedisIdWorker redisIdWorker;

    @BeforeEach
    void setUp() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    @DisplayName("Redis 计数 key 使用 icr:{prefix}:{yyyy:MM:dd} 按天分桶格式（MM 月份非 mm 分钟）")
    void nextId_usesValidDailyKeyFormat() {
        when(valueOperations.increment(anyString())).thenReturn(1L);

        redisIdWorker.nextId("order");

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOperations).increment(keyCaptor.capture());
        String expectedDate = LocalDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy:MM:dd"));
        assertEquals("icr:order:" + expectedDate, keyCaptor.getValue());
    }

    @Test
    @DisplayName("高 32 位编码合法 UTC epoch 时间戳差，低 32 位编码序列号且连续调用严格递增")
    void nextId_encodesValidEpochTimestampAndStrictlyIncreases() {
        when(valueOperations.increment(anyString())).thenReturn(42L, 43L, 44L);
        long beforeEpoch = LocalDateTime.now(ZoneOffset.UTC).toEpochSecond(ZoneOffset.UTC);

        long id1 = redisIdWorker.nextId("order");
        long id2 = redisIdWorker.nextId("order");
        long id3 = redisIdWorker.nextId("order");

        long afterEpoch = LocalDateTime.now(ZoneOffset.UTC).toEpochSecond(ZoneOffset.UTC);

        assertTrue(id1 > 0);
        assertEquals(42L, id1 & 0xFFFFFFFFL);
        long decodedEpoch = (id1 >>> 32) + RedisIdWorker.BEGIN_TIMESTAMP;
        assertTrue(decodedEpoch >= beforeEpoch && decodedEpoch <= afterEpoch + 2,
                "解码出的 epoch 时间戳异常: " + decodedEpoch);
        assertTrue(id1 < id2 && id2 < id3);
    }
}
