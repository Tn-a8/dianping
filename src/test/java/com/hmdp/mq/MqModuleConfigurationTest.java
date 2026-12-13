package com.hmdp.mq;

import com.hmdp.config.RedisScriptConfig;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.impl.VoucherOrderTxService;
import com.hmdp.utils.RedisIdWorker;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@DisplayName("MQ 模块脚本与条件装配单元测试")
class MqModuleConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(
                    RedisScriptConfig.class,
                    StreamSeckillOrderSender.class,
                    RocketMqSeckillOrderSender.class,
                    SeckillTxListener.class,
                    SeckillOrderConsumer.class
            )
            .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
            .withBean(RedisIdWorker.class, () -> mock(RedisIdWorker.class))
            .withBean(RocketMQTemplate.class, () -> mock(RocketMQTemplate.class))
            .withBean(VoucherOrderTxService.class, () -> mock(VoucherOrderTxService.class))
            .withBean(ISeckillVoucherService.class, () -> mock(ISeckillVoucherService.class))
            .withBean(VoucherOrderMapper.class, () -> mock(VoucherOrderMapper.class))
            .withBean(RedissonClient.class, () -> mock(RedissonClient.class));

    @Test
    @DisplayName("RedisScriptConfig 正确加载 seckill.lua 与 seckill_mq.lua")
    void redisScriptConfig_loadsBothScripts() {
        RedisScriptConfig config = new RedisScriptConfig();
        DefaultRedisScript<Long> streamScript = config.seckillScript();
        DefaultRedisScript<Long> mqScript = config.seckillMqScript();

        assertEquals(Long.class, streamScript.getResultType());
        assertEquals(Long.class, mqScript.getResultType());

        String streamLua = streamScript.getScriptAsString();
        String mqLua = mqScript.getScriptAsString();
        assertTrue(streamLua.contains("redis.call('xadd'"), "seckill.lua 应包含 xadd 调用");
        assertFalse(mqLua.contains("redis.call('xadd'"), "seckill_mq.lua 不应包含 xadd 调用");
        assertTrue(mqLua.contains("seckill:req:"), "seckill_mq.lua 应写入事务受理标记");
        assertTrue(mqLua.contains("or '0'"), "seckill_mq.lua 应对缺失库存键做容错");
    }

    @Test
    @DisplayName("未配置 hmdp.mq.type 时默认装配 Stream 实现")
    void defaultProperty_loadsStreamSenderOnly() {
        contextRunner.run(ctx -> {
            assertTrue(ctx.containsBean("streamSeckillOrderSender"));
            assertFalse(ctx.containsBean("rocketMqSeckillOrderSender"));
            assertFalse(ctx.containsBean("seckillTxListener"));
            assertFalse(ctx.containsBean("seckillOrderConsumer"));
            assertTrue(ctx.getBean(SeckillOrderSender.class) instanceof StreamSeckillOrderSender);
        });
    }

    @Test
    @DisplayName("hmdp.mq.type=stream 时仅装配 Stream 实现")
    void streamProperty_loadsStreamSenderOnly() {
        contextRunner.withPropertyValues("hmdp.mq.type=stream").run(ctx -> {
            assertTrue(ctx.containsBean("streamSeckillOrderSender"));
            assertFalse(ctx.containsBean("rocketMqSeckillOrderSender"));
            assertFalse(ctx.containsBean("seckillTxListener"));
            assertFalse(ctx.containsBean("seckillOrderConsumer"));
        });
    }

    @Test
    @DisplayName("hmdp.mq.type=rocketmq 时装配 RocketMQ 生产者、事务监听器与消费者，不装配 Stream")
    void rocketmqProperty_loadsRocketMqBeansOnly() {
        contextRunner.withPropertyValues("hmdp.mq.type=rocketmq").run(ctx -> {
            assertFalse(ctx.containsBean("streamSeckillOrderSender"));
            assertTrue(ctx.containsBean("rocketMqSeckillOrderSender"));
            assertTrue(ctx.containsBean("seckillTxListener"));
            assertTrue(ctx.containsBean("seckillOrderConsumer"));
            assertTrue(ctx.getBean(SeckillOrderSender.class) instanceof RocketMqSeckillOrderSender);
        });
    }
}
