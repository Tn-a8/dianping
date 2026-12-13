package com.hmdp.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * 秒杀 Lua 脚本注册。
 * 抽成 Bean 而不是在每个类里写 static 块，是因为 Stream 投递与 RocketMQ 事务回查
 * 需要用到不同的脚本（一个含 xadd，一个不含），必须能按需注入。
 */
@Configuration
public class RedisScriptConfig {

    /**
     * Redis Stream 版：校验 + 扣库存 + 一人一单 + xadd
     */
    @Bean
    public DefaultRedisScript<Long> seckillScript() {
        return buildScript("seckill.lua");
    }

    /**
     * RocketMQ 版：校验 + 扣库存 + 一人一单 + 写受理标记，不投递消息
     */
    @Bean
    public DefaultRedisScript<Long> seckillMqScript() {
        return buildScript("seckill_mq.lua");
    }

    private DefaultRedisScript<Long> buildScript(String location) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(location));
        script.setResultType(Long.class);
        return script;
    }
}
