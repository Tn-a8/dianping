package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.mq.SeckillOrderSender;
import com.hmdp.service.IVoucherOrderService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Slf4j
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {

    static final String STREAM_ORDERS_KEY = "stream.orders";
    static final String STREAM_GROUP = "g1";
    static final String STREAM_CONSUMER = "c1";
    static final int MAX_PENDING_RETRIES = 5;
    static final long PENDING_RETRY_DELAY_MS = 500L;

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private RedissonClient redissonClient;
    @Resource
    private VoucherOrderTxService voucherOrderTxService;
    @Resource
    private SeckillOrderSender seckillOrderSender;

    /**
     * 投递方式：stream（默认）| rocketmq。
     * rocketmq 模式下由 SeckillOrderConsumer 消费，本类的 Stream 消费线程不启动。
     */
    @Value("${hmdp.mq.type:stream}")
    private String mqType;

    private static final ExecutorService SECKILL_ORDER_EXECUTOR = Executors.newSingleThreadExecutor();

    //在类初始化之后执行，因为当这个类初始化好了之后，随时都是有可能要执行的
    @PostConstruct
    private void init() {
        if (!"stream".equalsIgnoreCase(mqType)) {
            log.info("当前投递方式为 {}，不启动 Redis Stream 消费线程", mqType);
            return;
        }
        ensureStreamGroupExists();
        SECKILL_ORDER_EXECUTOR.submit(new VoucherOrderHandler());
    }

    /**
     * 确保 Redis Stream 队列与消费者组存在（XGROUP CREATE stream.orders g1 0 MKSTREAM），
     * 已存在时忽略 BUSYGROUP 错误。
     */
    void ensureStreamGroupExists() {
        try {
            stringRedisTemplate.execute((RedisCallback<String>) connection ->
                    connection.streamCommands().xGroupCreate(
                            STREAM_ORDERS_KEY.getBytes(StandardCharsets.UTF_8),
                            STREAM_GROUP,
                            ReadOffset.from("0"),
                            true
                    ));
            log.info("初始化 Redis Stream 消费者组成功，stream={}, group={}", STREAM_ORDERS_KEY, STREAM_GROUP);
        } catch (Exception e) {
            if (isRedisError(e, "BUSYGROUP")) {
                log.debug("Redis Stream 消费者组已存在，stream={}, group={}", STREAM_ORDERS_KEY, STREAM_GROUP);
            } else {
                log.error("初始化 Redis Stream 消费者组失败，stream={}, group={}", STREAM_ORDERS_KEY, STREAM_GROUP, e);
            }
        }
    }

    /**
     * 处理单条 Stream 消息并在业务完成后执行 XACK；
     * 若 createVoucherOrder 抛出可重试异常（如获取用户锁失败），则跳过 XACK 留在 PEL 等待重试。
     */
    void processStreamRecord(MapRecord<String, Object, Object> record) {
        Map<Object, Object> values = record.getValue();
        VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(values, new VoucherOrder(), true);
        createVoucherOrder(voucherOrder);
        stringRedisTemplate.opsForStream().acknowledge(STREAM_ORDERS_KEY, STREAM_GROUP, record.getId());
    }

    /**
     * 处理单条 pending-list 重试消息，带单条重试次数上限防毒消息阻塞单线程消费。
     *
     * @return true 表示消费成功或已超限 ACK，无需本次退避；false 表示处理失败等待下次重试
     */
    boolean retryPendingRecord(MapRecord<String, Object, Object> record, Map<String, Integer> retryCounts) {
        String recordId = record.getId().getValue();
        try {
            processStreamRecord(record);
            retryCounts.remove(recordId);
            return true;
        } catch (Exception e) {
            if (isRedisError(e, "NOGROUP")) {
                throw e;
            }
            int retries = retryCounts.getOrDefault(recordId, 0) + 1;
            if (retries >= MAX_PENDING_RETRIES) {
                log.error("Stream 订单消息重试超过上限({}次)，执行 ACK 跳过防阻塞，recordId={}, values={}",
                        MAX_PENDING_RETRIES, recordId, record.getValue(), e);
                stringRedisTemplate.opsForStream().acknowledge(STREAM_ORDERS_KEY, STREAM_GROUP, record.getId());
                retryCounts.remove(recordId);
                return true;
            }
            retryCounts.put(recordId, retries);
            log.warn("处理 pending 订单消息失败，将退避重试({}/{})，recordId={}, values={}",
                    retries, MAX_PENDING_RETRIES, recordId, record.getValue(), e);
            return false;
        }
    }

    static boolean isRedisError(Throwable throwable, String keyword) {
        Throwable cur = throwable;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null && msg.contains(keyword)) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    // 用于线程池处理的任务
    // 当初始化完毕后，就会去从队列中去拿信息
    private class VoucherOrderHandler implements Runnable {
        private final Map<String, Integer> pendingRetryCounts = new HashMap<>();

        @Override
        public void run() {
            // 启动时先回扫上次未 ACK 的 pending 消息
            handlePendingList();
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    // 1.获取消息队列中的订单信息 XREADGROUP GROUP g1 c1 COUNT 1 BLOCK 2000 STREAMS stream.orders >
                    List<MapRecord<String, Object, Object>> list = stringRedisTemplate.opsForStream().read(
                            Consumer.from(STREAM_GROUP, STREAM_CONSUMER),
                            StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)),
                            StreamOffset.create(STREAM_ORDERS_KEY, ReadOffset.lastConsumed())
                    );
                    // 2.判断信息是否为空
                    if (list == null || list.isEmpty()) {
                        continue;
                    }
                    // 3.创建订单并确认消息 ACK
                    processStreamRecord(list.get(0));
                } catch (Exception e) {
                    if (isRedisError(e, "NOGROUP")) {
                        log.warn("检测到 Redis Stream 消费者组缺失，尝试重建，stream={}, group={}",
                                STREAM_ORDERS_KEY, STREAM_GROUP);
                        ensureStreamGroupExists();
                        sleepQuietly(PENDING_RETRY_DELAY_MS);
                        continue;
                    }
                    log.error("处理订单异常，转入 pending-list 重试", e);
                    handlePendingList();
                }
            }
        }

        private void handlePendingList() {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    // 1.获取pending-list中的订单信息 XREADGROUP GROUP g1 c1 COUNT 1 STREAMS stream.orders 0
                    List<MapRecord<String, Object, Object>> list = stringRedisTemplate.opsForStream().read(
                            Consumer.from(STREAM_GROUP, STREAM_CONSUMER),
                            StreamReadOptions.empty().count(1),
                            StreamOffset.create(STREAM_ORDERS_KEY, ReadOffset.from("0"))
                    );
                    // 2.判断信息是否为空
                    if (list == null || list.isEmpty()) {
                        // pending-list 中没有消息，直接结束返回
                        break;
                    }
                    // 3.带重试上限处理单条 pending 消息
                    boolean done = retryPendingRecord(list.get(0), pendingRetryCounts);
                    if (!done) {
                        sleepQuietly(PENDING_RETRY_DELAY_MS);
                    }
                } catch (Exception e) {
                    if (isRedisError(e, "NOGROUP")) {
                        log.warn("pending-list 检测到消费者组缺失，重建后退出 pending 循环");
                        ensureStreamGroupExists();
                        break;
                    }
                    log.error("读取 pending-list 异常", e);
                    sleepQuietly(PENDING_RETRY_DELAY_MS);
                }
            }
        }

        private void sleepQuietly(long millis) {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public Result seckillVoucher(Long voucherId) {
        // 具体投递方式由 SeckillOrderSender 的实现决定（stream / rocketmq）
        return seckillOrderSender.send(voucherId);
    }

    public void createVoucherOrder(VoucherOrder voucherOrder) {
        // 1.获取用户
        Long userId = voucherOrder.getUserId();
        // 2.创建锁对象
        RLock redisLock = redissonClient.getLock("lock:order:" + userId);
        // 3.尝试获取锁
        boolean isLock = redisLock.tryLock();
        // 4.判断是否获得锁成功
        if (!isLock) {
            // 锁竞争是瞬时状态，不能静默 ACK 丢单，抛异常跳过 ACK 交由 pending-list 重试
            log.warn("获取用户锁失败，等待重试，orderId={}, userId={}", voucherOrder.getId(), userId);
            throw new IllegalStateException("获取用户锁失败, orderId=" + voucherOrder.getId());
        }
        try {
            // 5.用户一人一单
            // 5.1 查询用户是否购买（快速路径，挡掉绝大多数重复，避免频繁抛异常）
            int count = query().eq("user_id", userId).eq("voucher_id", voucherOrder.getVoucherId()).count();
            // 5.2 判断是否购买
            if (count > 0) {
                log.warn("用户已购买过该优惠券");
                return;
            }
            // 6.扣减库存 + 写入订单（同一事务，唯一索引冲突时库存一起回滚）
            try {
                voucherOrderTxService.createOrder(voucherOrder);
            } catch (DuplicateKeyException e) {
                // 唯一索引兜底：并发下已有同 user+voucher 订单，库存已随事务回滚，不会少卖
                log.warn("唯一索引拦截重复下单，user={}, voucher={}", userId, voucherOrder.getVoucherId());
            } catch (IllegalStateException e) {
                // 库存不足，订单丢弃
                log.warn("库存不足，订单丢弃，user={}, voucher={}", userId, voucherOrder.getVoucherId());
            }
        } finally {
            redisLock.unlock();
        }
    }
}

/**@Override
public Result seckillVoucher(Long voucherId) {
Long userId = UserHolder.getUser().getId();
Long orderId = redisIdWorker.nextId("order");
//1 执行lua脚本
Long result = stringRedisTemplate.execute(SECKILL_SCRIPT,
Collections.emptyList(), voucherId.toString(), userId.toString(), orderId.toString());
int r = result.intValue();
//2 判断结果是否为0
if (r != 0) {
return Result.fail(r == 1 ? "库存不足" : "不能 重复下单");
}
VoucherOrder voucherOrder = new VoucherOrder();
// 2.3.订单id
voucherOrder.setId(orderId);
// 2.4.用户id
voucherOrder.setUserId(userId);
// 2.5.代金券id
voucherOrder.setVoucherId(voucherId);
// 2.6.放入阻塞队列
orderTasks.add(voucherOrder);
//3.获取代理对象
proxy = (IVoucherOrderService) AopContext.currentProxy();
//5 返回订单id
return Result.ok(orderId);
}
 */
