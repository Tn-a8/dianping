package com.hmdp.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.entity.Voucher;
import com.hmdp.mapper.VoucherMapper;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.annotation.Resource;
import java.util.List;

import static com.hmdp.utils.RedisConstants.SECKILL_STOCK_KEY;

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
public class VoucherServiceImpl extends ServiceImpl<VoucherMapper, Voucher> implements IVoucherService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private ISeckillVoucherService seckillVoucherService;

    @Override
    public Result queryVoucherOfShop(Long shopId) {
        // 查询优惠券信息
        List<Voucher> vouchers = getBaseMapper().queryVoucherOfShop(shopId);
        // 返回结果
        return Result.ok(vouchers);
    }

    /**
     * 新增秒杀优惠券：校验库存与时间参数，事务提交后再将库存写入 Redis
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result addSeckillVoucher(Voucher voucher) {
        if (voucher == null) {
            return Result.fail("优惠券信息不能为空");
        }
        if (voucher.getStock() == null || voucher.getStock() < 0) {
            return Result.fail("秒杀库存不能为空且不能小于0");
        }
        if (voucher.getBeginTime() != null && voucher.getEndTime() != null
                && !voucher.getEndTime().isAfter(voucher.getBeginTime())) {
            return Result.fail("秒杀结束时间必须晚于开始时间");
        }
        // 保存优惠券
        save(voucher);
        // 保存秒杀信息
        SeckillVoucher seckillVoucher = new SeckillVoucher();
        seckillVoucher.setVoucherId(voucher.getId());
        seckillVoucher.setStock(voucher.getStock());
        seckillVoucher.setBeginTime(voucher.getBeginTime());
        seckillVoucher.setEndTime(voucher.getEndTime());
        seckillVoucherService.save(seckillVoucher);

        // 事务提交后再写 Redis 库存，避免 DB 回滚导致 Redis 残留脏库存
        Long voucherId = voucher.getId();
        String stockStr = voucher.getStock().toString();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    writeSeckillStockToRedis(voucherId, stockStr);
                }
            });
        } else {
            writeSeckillStockToRedis(voucherId, stockStr);
        }
        return Result.ok(voucherId);
    }

    /**
     * 将秒杀库存写入 Redis；失败时仅记告警日志，不影响已提交的数据库事务返回
     */
    private void writeSeckillStockToRedis(Long voucherId, String stockStr) {
        try {
            stringRedisTemplate.opsForValue().set(SECKILL_STOCK_KEY + voucherId, stockStr);
        } catch (Exception e) {
            log.error("秒杀券库存写入 Redis 失败，voucherId={}, stock={}", voucherId, stockStr, e);
        }
    }
}
