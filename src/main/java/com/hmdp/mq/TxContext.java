package com.hmdp.mq;

import lombok.Data;

/**
 * 事务消息的本地事务上下文。
 * sendMessageInTransaction 的 arg 只在发送进程内有效，用它把 Lua 返回码
 * 从监听器回传给生产者，才能把「库存不足」和「重复下单」区分开返回给前端。
 * 注意：Broker 回查时 arg 为 null，所以回查逻辑不能依赖这个对象。
 */
@Data
public class TxContext {

    private SeckillOrderMessage message;

    /**
     * Lua 返回值：0 成功、1 库存不足、2 重复下单，-1 表示尚未执行
     */
    private int luaCode = -1;

    public TxContext(SeckillOrderMessage message) {
        this.message = message;
    }
}
