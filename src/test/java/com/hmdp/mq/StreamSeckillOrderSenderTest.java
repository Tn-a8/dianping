package com.hmdp.mq;

import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.utils.RedisIdWorker;
import com.hmdp.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("StreamSeckillOrderSender 单元测试")
class StreamSeckillOrderSenderTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private RedisIdWorker redisIdWorker;

    private DefaultRedisScript<Long> seckillScript;
    private StreamSeckillOrderSender sender;

    @BeforeEach
    void setUp() {
        UserDTO user = new UserDTO();
        user.setId(2001L);
        UserHolder.saveUser(user);

        seckillScript = new DefaultRedisScript<>();
        seckillScript.setResultType(Long.class);

        sender = new StreamSeckillOrderSender();
        ReflectionTestUtils.setField(sender, "stringRedisTemplate", stringRedisTemplate);
        ReflectionTestUtils.setField(sender, "redisIdWorker", redisIdWorker);
        ReflectionTestUtils.setField(sender, "seckillScript", seckillScript);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    @Test
    @DisplayName("Lua 返回 0 时返回订单 id")
    void send_luaZero_returnsOk() {
        when(redisIdWorker.nextId("order")).thenReturn(80001L);
        when(stringRedisTemplate.execute(eq(seckillScript), eq(Collections.emptyList()),
                eq("300"), eq("2001"), eq("80001"))).thenReturn(0L);

        Result result = sender.send(300L);

        assertTrue(result.getSuccess());
        assertEquals(80001L, result.getData());
    }

    @Test
    @DisplayName("Lua 返回 1 时返回库存不足")
    void send_luaOne_returnsStockInsufficient() {
        when(redisIdWorker.nextId("order")).thenReturn(80002L);
        when(stringRedisTemplate.execute(eq(seckillScript), eq(Collections.emptyList()),
                eq("300"), eq("2001"), eq("80002"))).thenReturn(1L);

        Result result = sender.send(300L);

        assertFalse(result.getSuccess());
        assertEquals("库存不足", result.getErrorMsg());
    }

    @Test
    @DisplayName("Lua 返回 2 时返回不能重复下单")
    void send_luaTwo_returnsDuplicate() {
        when(redisIdWorker.nextId("order")).thenReturn(80003L);
        when(stringRedisTemplate.execute(eq(seckillScript), eq(Collections.emptyList()),
                eq("300"), eq("2001"), eq("80003"))).thenReturn(2L);

        Result result = sender.send(300L);

        assertFalse(result.getSuccess());
        assertEquals("不能重复下单", result.getErrorMsg());
    }

    @Test
    @DisplayName("Lua 返回 null 时按失败处理")
    void send_luaNull_returnsFail() {
        when(redisIdWorker.nextId("order")).thenReturn(80004L);
        when(stringRedisTemplate.execute(eq(seckillScript), eq(Collections.emptyList()),
                eq("300"), eq("2001"), eq("80004"))).thenReturn(null);

        Result result = sender.send(300L);

        assertFalse(result.getSuccess());
        assertEquals("不能重复下单", result.getErrorMsg());
    }
}
