package com.hmdp.mq;

import cn.hutool.json.JSONUtil;
import com.hmdp.utils.RedisConstants;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SeckillTxListener 单元测试")
class SeckillTxListenerTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    private DefaultRedisScript<Long> seckillMqScript;

    private SeckillTxListener listener;

    @BeforeEach
    void setUp() {
        seckillMqScript = new DefaultRedisScript<>();
        seckillMqScript.setResultType(Long.class);
        listener = new SeckillTxListener();
        ReflectionTestUtils.setField(listener, "stringRedisTemplate", stringRedisTemplate);
        ReflectionTestUtils.setField(listener, "seckillMqScript", seckillMqScript);
    }

    @Test
    @DisplayName("executeLocalTransaction: Lua 返回 0 时 COMMIT 并回写 luaCode=0")
    void executeLocalTransaction_luaZero_commits() {
        SeckillOrderMessage payload = new SeckillOrderMessage(10001L, 101L, 201L);
        TxContext ctx = new TxContext(payload);
        Message<SeckillOrderMessage> msg = MessageBuilder.withPayload(payload).build();

        when(stringRedisTemplate.execute(eq(seckillMqScript), eq(Collections.emptyList()),
                eq("201"), eq("101"), eq("10001"))).thenReturn(0L);

        RocketMQLocalTransactionState state = listener.executeLocalTransaction(msg, ctx);

        assertEquals(RocketMQLocalTransactionState.COMMIT, state);
        assertEquals(0, ctx.getLuaCode());
    }

    @Test
    @DisplayName("executeLocalTransaction: Lua 返回 1（库存不足）时 ROLLBACK 并回写 luaCode=1")
    void executeLocalTransaction_luaOne_rollbacks() {
        SeckillOrderMessage payload = new SeckillOrderMessage(10002L, 101L, 201L);
        TxContext ctx = new TxContext(payload);
        Message<SeckillOrderMessage> msg = MessageBuilder.withPayload(payload).build();

        when(stringRedisTemplate.execute(eq(seckillMqScript), eq(Collections.emptyList()),
                eq("201"), eq("101"), eq("10002"))).thenReturn(1L);

        RocketMQLocalTransactionState state = listener.executeLocalTransaction(msg, ctx);

        assertEquals(RocketMQLocalTransactionState.ROLLBACK, state);
        assertEquals(1, ctx.getLuaCode());
    }

    @Test
    @DisplayName("executeLocalTransaction: Lua 返回 2（重复下单）时 ROLLBACK 并回写 luaCode=2")
    void executeLocalTransaction_luaTwo_rollbacks() {
        SeckillOrderMessage payload = new SeckillOrderMessage(10003L, 101L, 201L);
        TxContext ctx = new TxContext(payload);
        Message<SeckillOrderMessage> msg = MessageBuilder.withPayload(payload).build();

        when(stringRedisTemplate.execute(eq(seckillMqScript), eq(Collections.emptyList()),
                eq("201"), eq("101"), eq("10003"))).thenReturn(2L);

        RocketMQLocalTransactionState state = listener.executeLocalTransaction(msg, ctx);

        assertEquals(RocketMQLocalTransactionState.ROLLBACK, state);
        assertEquals(2, ctx.getLuaCode());
    }

    @Test
    @DisplayName("executeLocalTransaction: Lua 返回 null 时返回 UNKNOWN 交由回查")
    void executeLocalTransaction_luaNull_unknown() {
        SeckillOrderMessage payload = new SeckillOrderMessage(10004L, 101L, 201L);
        TxContext ctx = new TxContext(payload);
        Message<SeckillOrderMessage> msg = MessageBuilder.withPayload(payload).build();

        when(stringRedisTemplate.execute(eq(seckillMqScript), eq(Collections.emptyList()),
                eq("201"), eq("101"), eq("10004"))).thenReturn(null);

        RocketMQLocalTransactionState state = listener.executeLocalTransaction(msg, ctx);

        assertEquals(RocketMQLocalTransactionState.UNKNOWN, state);
        assertEquals(-1, ctx.getLuaCode());
    }

    @Test
    @DisplayName("executeLocalTransaction: Redis 抛异常时返回 UNKNOWN 不误回滚")
    void executeLocalTransaction_redisThrows_unknown() {
        SeckillOrderMessage payload = new SeckillOrderMessage(10005L, 101L, 201L);
        TxContext ctx = new TxContext(payload);
        Message<SeckillOrderMessage> msg = MessageBuilder.withPayload(payload).build();

        when(stringRedisTemplate.execute(eq(seckillMqScript), eq(Collections.emptyList()),
                eq("201"), eq("101"), eq("10005"))).thenThrow(new RuntimeException("Redis timeout"));

        RocketMQLocalTransactionState state = listener.executeLocalTransaction(msg, ctx);

        assertEquals(RocketMQLocalTransactionState.UNKNOWN, state);
    }

    @Test
    @DisplayName("checkLocalTransaction: byte[] 消息且受理标记存在时 COMMIT")
    void checkLocalTransaction_bytesPayloadAndReqKeyExists_commits() {
        SeckillOrderMessage order = new SeckillOrderMessage(20001L, 102L, 202L);
        byte[] body = JSONUtil.toJsonStr(order).getBytes(StandardCharsets.UTF_8);
        Message<byte[]> msg = MessageBuilder.withPayload(body).build();

        when(stringRedisTemplate.hasKey(RedisConstants.SECKILL_REQ_KEY + "20001")).thenReturn(Boolean.TRUE);

        RocketMQLocalTransactionState state = listener.checkLocalTransaction(msg);

        assertEquals(RocketMQLocalTransactionState.COMMIT, state);
        verify(stringRedisTemplate).hasKey(RedisConstants.SECKILL_REQ_KEY + "20001");
    }

    @Test
    @DisplayName("checkLocalTransaction: String 消息且受理标记不存在时 ROLLBACK")
    void checkLocalTransaction_stringPayloadAndReqKeyMissing_rollbacks() {
        SeckillOrderMessage order = new SeckillOrderMessage(20002L, 102L, 202L);
        String body = JSONUtil.toJsonStr(order);
        Message<String> msg = MessageBuilder.withPayload(body).build();

        when(stringRedisTemplate.hasKey(RedisConstants.SECKILL_REQ_KEY + "20002")).thenReturn(Boolean.FALSE);

        RocketMQLocalTransactionState state = listener.checkLocalTransaction(msg);

        assertEquals(RocketMQLocalTransactionState.ROLLBACK, state);
    }

    @Test
    @DisplayName("checkLocalTransaction: hasKey 返回 null 时 ROLLBACK")
    void checkLocalTransaction_hasKeyNull_rollbacks() {
        SeckillOrderMessage order = new SeckillOrderMessage(20003L, 102L, 202L);
        Message<String> msg = MessageBuilder.withPayload(JSONUtil.toJsonStr(order)).build();

        when(stringRedisTemplate.hasKey(RedisConstants.SECKILL_REQ_KEY + "20003")).thenReturn(null);

        RocketMQLocalTransactionState state = listener.checkLocalTransaction(msg);

        assertEquals(RocketMQLocalTransactionState.ROLLBACK, state);
    }

    @Test
    @DisplayName("checkLocalTransaction: 消息体无法反序列化时返回 UNKNOWN")
    void checkLocalTransaction_invalidJson_unknown() {
        Message<byte[]> msg = MessageBuilder.withPayload("{not-valid-json".getBytes(StandardCharsets.UTF_8)).build();

        RocketMQLocalTransactionState state = listener.checkLocalTransaction(msg);

        assertEquals(RocketMQLocalTransactionState.UNKNOWN, state);
    }

    @Test
    @DisplayName("checkLocalTransaction: Redis 查询抛异常时返回 UNKNOWN")
    void checkLocalTransaction_redisThrows_unknown() {
        SeckillOrderMessage order = new SeckillOrderMessage(20004L, 102L, 202L);
        Message<String> msg = MessageBuilder.withPayload(JSONUtil.toJsonStr(order)).build();

        when(stringRedisTemplate.hasKey(RedisConstants.SECKILL_REQ_KEY + "20004"))
                .thenThrow(new RuntimeException("Redis unreachable"));

        RocketMQLocalTransactionState state = listener.checkLocalTransaction(msg);

        assertEquals(RocketMQLocalTransactionState.UNKNOWN, state);
    }
}
