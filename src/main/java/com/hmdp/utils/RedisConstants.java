package com.hmdp.utils;

public class RedisConstants {
    public static final String LOGIN_CODE_KEY = "login:code:";
    public static final Long LOGIN_CODE_TTL = 2L;
    public static final String LOGIN_USER_KEY = "login:token:";
    public static final Long LOGIN_USER_TTL = 36000L;

    public static final Long CACHE_NULL_TTL = 2L;

    public static final String CACHE_SHOP_TYPE_KEY = "cache:shop:type:";
    public static final Long CACHE_SHOP_TYPE_TTL = 30L;

    public static final Long CACHE_SHOP_TTL = 30L;
    public static final String CACHE_SHOP_KEY = "cache:shop:";

    public static final String LOCK_SHOP_KEY = "lock:shop:";
    public static final Long LOCK_SHOP_TTL = 10L;

    public static final String SECKILL_STOCK_KEY = "seckill:stock:";
    public static final String SECKILL_ORDER_KEY = "seckill:order:";
    // RocketMQ 事务消息的受理标记：本地事务（Lua）执行成功后才写入，Broker 回查时用它判定是否提交
    public static final String SECKILL_REQ_KEY = "seckill:req:";
    public static final Long SECKILL_REQ_TTL = 172800L;
    public static final String BLOG_LIKED_KEY = "blog:liked:";
    public static final String LOCK_BLOG_LIKE_KEY = "lock:blog:like:";
    public static final String FEED_KEY = "feed:";
    public static final String USER_SIGN_KEY = "sign:";
    public static final String ICR_KEY_PREFIX = "icr:";

    public static final String AI_CHAT_SESSION_KEY = "ai:chat:session:";
    public static final Long AI_CHAT_SESSION_TTL = 30L;
    public static final String AI_RATE_LIMIT_KEY = "ai:rate:limit:";
    public static final Long AI_RATE_LIMIT_TTL = 60L;
}
