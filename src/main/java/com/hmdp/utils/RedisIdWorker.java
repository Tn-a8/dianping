package com.hmdp.utils;


import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

@Component
public class RedisIdWorker {
    /**
     * 开始时间戳（2022-01-01 00:00:00 UTC）
     */
    static final long BEGIN_TIMESTAMP = 1640995200L;
    /**
     * 序列号的位数
     */
    private static final int COUNT_BITS = 32;
    /**
     * 按天分桶的日期格式（MM 为月份，非 mm 分钟）
     */
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy:MM:dd");

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 生成全局唯一递增 ID：高位 31 位秒级时间戳差 + 低位 32 位按天自增序列号
     */
    public Long nextId(String keyPrefix) {
        // 1.生成时间戳（UTC）
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        long nowSecond = now.toEpochSecond(ZoneOffset.UTC);
        long timestamp = nowSecond - BEGIN_TIMESTAMP;

        // 2.生成按天自增序列号（icr:{keyPrefix}:{yyyy:MM:dd}）
        String date = now.format(DATE_FORMATTER);
        Long increment = stringRedisTemplate.opsForValue().increment(
                RedisConstants.ICR_KEY_PREFIX + keyPrefix + ":" + date);
        long seq = increment == null ? 0L : increment;

        // 3.合成全局唯一ID
        return (timestamp << COUNT_BITS) | seq;
    }
}
