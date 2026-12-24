package com.hmdp.utils;

import cn.hutool.json.JSONUtil;
import com.hmdp.entity.Shop;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("CacheClient 互斥锁缓存重建单元测试")
class CacheClientTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private CacheClient cacheClient;

    @BeforeEach
    void setUp() {
        cacheClient = new CacheClient(stringRedisTemplate);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    @DisplayName("获取锁失败后重试命中缓存：绝不释放他人持有的锁，也不回源 DB")
    void queryWithMutex_lockFailedThenCacheHit_neverUnlocksOthersLock() {
        Shop cached = new Shop().setId(1L).setName("命中缓存店");
        when(valueOperations.get("cache:shop:1"))
                .thenReturn(null)
                .thenReturn(JSONUtil.toJsonStr(cached));
        when(valueOperations.setIfAbsent(eq("lock:shop:1"), anyString(), eq(10L), eq(TimeUnit.SECONDS)))
                .thenReturn(false);

        AtomicInteger dbCalls = new AtomicInteger(0);
        Shop result = cacheClient.queryWithMutex("cache:shop:", 1L, Shop.class, id -> {
            dbCalls.incrementAndGet();
            return new Shop().setId(id);
        }, 30L, TimeUnit.MINUTES);

        assertNotNull(result);
        assertEquals("命中缓存店", result.getName());
        assertEquals(0, dbCalls.get());
        verify(stringRedisTemplate, never()).delete(anyString());
        verify(stringRedisTemplate, never()).execute(any(RedisScript.class), anyList(), any());
    }

    @Test
    @DisplayName("锁持续被占时达到重试上限安全返回 null，无栈溢出且不误删锁")
    void queryWithMutex_lockAlwaysHeld_stopsAtMaxRetriesAndReturnsNull() {
        when(valueOperations.get("cache:shop:2")).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("lock:shop:2"), anyString(), eq(10L), eq(TimeUnit.SECONDS)))
                .thenReturn(false);

        AtomicInteger dbCalls = new AtomicInteger(0);
        Shop result = cacheClient.queryWithMutex("cache:shop:", 2L, Shop.class, id -> {
            dbCalls.incrementAndGet();
            return new Shop().setId(id);
        }, 30L, TimeUnit.MINUTES);

        assertNull(result);
        assertEquals(0, dbCalls.get());
        verify(valueOperations, times(CacheClient.MAX_MUTEX_RETRIES))
                .setIfAbsent(eq("lock:shop:2"), anyString(), eq(10L), eq(TimeUnit.SECONDS));
        verify(stringRedisTemplate, never()).delete(anyString());
        verify(stringRedisTemplate, never()).execute(any(RedisScript.class), anyList(), any());
    }

    @Test
    @DisplayName("拿锁成功且 Double Check 命中缓存时，不查 DB 并通过 Lua 释放自己的锁 1 次")
    void queryWithMutex_doubleCheckHit_skipsDbAndUnlocksOnce() {
        Shop cached = new Shop().setId(3L).setName("双检命中");
        when(valueOperations.get("cache:shop:3"))
                .thenReturn(null)
                .thenReturn(JSONUtil.toJsonStr(cached));
        when(valueOperations.setIfAbsent(eq("lock:shop:3"), anyString(), eq(10L), eq(TimeUnit.SECONDS)))
                .thenReturn(true);

        AtomicInteger dbCalls = new AtomicInteger(0);
        Shop result = cacheClient.queryWithMutex("cache:shop:", 3L, Shop.class, id -> {
            dbCalls.incrementAndGet();
            return new Shop().setId(id);
        }, 30L, TimeUnit.MINUTES);

        assertNotNull(result);
        assertEquals("双检命中", result.getName());
        assertEquals(0, dbCalls.get());
        verify(stringRedisTemplate, times(1)).execute(any(RedisScript.class), eq(java.util.Collections.singletonList("lock:shop:3")), anyString());
    }

    @Test
    @DisplayName("拿锁成功回源未命中时写入空值缓存并释放锁；DB 抛异常时仍释放锁")
    void queryWithMutex_dbMissOrException_stillUnlocksOwnLock() {
        when(valueOperations.get("cache:shop:4")).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("lock:shop:4"), anyString(), eq(10L), eq(TimeUnit.SECONDS)))
                .thenReturn(true);

        Shop miss = cacheClient.queryWithMutex("cache:shop:", 4L, Shop.class, id -> null, 30L, TimeUnit.MINUTES);
        assertNull(miss);
        verify(valueOperations).set("cache:shop:4", "", RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
        verify(stringRedisTemplate, times(1)).execute(any(RedisScript.class), eq(java.util.Collections.singletonList("lock:shop:4")), anyString());

        when(valueOperations.get("cache:shop:5")).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("lock:shop:5"), anyString(), eq(10L), eq(TimeUnit.SECONDS)))
                .thenReturn(true);
        assertThrows(RuntimeException.class, () -> cacheClient.queryWithMutex("cache:shop:", 5L, Shop.class, id -> {
            throw new RuntimeException("db error");
        }, 30L, TimeUnit.MINUTES));
        verify(stringRedisTemplate, times(1)).execute(any(RedisScript.class), eq(java.util.Collections.singletonList("lock:shop:5")), anyString());
    }
}
