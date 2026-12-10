package com.hmdp.service.impl;

import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;

/**
 * 秒杀订单落库的事务边界：扣库存 + 写订单必须同生共死。
 * 单独抽成 Bean，是为了让 @Transactional 走 Spring 代理（同类内部调用注解不生效）。
 */
@Service
public class VoucherOrderTxService {

    @Resource
    private ISeckillVoucherService seckillVoucherService;
    @Resource
    private VoucherOrderMapper voucherOrderMapper;

    /**
     * 扣减库存并写入订单，任一步失败整体回滚。
     * 唯一索引冲突抛 DuplicateKeyException 时，stock-1 一并撤销，不会少卖。
     *
     * @param voucherOrder 待落库的订单
     */
    @Transactional(rollbackFor = Exception.class)
    public void createOrder(VoucherOrder voucherOrder) {
        // 1.扣减库存，stock > 0 保证不超卖
        boolean success = seckillVoucherService.update()
                .setSql("stock = stock - 1")
                .eq("voucher_id", voucherOrder.getVoucherId())
                .gt("stock", 0)
                .update();
        if (!success) {
            throw new IllegalStateException("库存不足");
        }
        // 2.写入订单，冲突由唯一索引兜底，异常向上抛给事务回滚
        voucherOrderMapper.insert(voucherOrder);
    }
}
