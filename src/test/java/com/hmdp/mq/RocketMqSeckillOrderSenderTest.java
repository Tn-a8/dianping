package com.hmdp.mq;

import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.utils.RedisIdWorker;
import com.hmdp.utils.UserHolder;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("RocketMqSeckillOrderSender 单元测试")
class RocketMqSeckillOrderSenderTest {

    @Mock
    private RocketMQTemplate rocketMQTemplate;

    @Mock
    private RedisIdWorker redisIdWorker;

    @InjectMocks
    private RocketMqSeckillOrderSender sender;

    @BeforeEach
    void setUp() {
        UserDTO user = new UserDTO();
        user.setId(1001L);
        user.setNickName("tester");
        UserHolder.saveUser(user);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    @Test
    @DisplayName("本地事务 COMMIT 时返回成功及订单 id，且消息头携带 KEYS")
    void send_commit_returnsOkWithOrderId() {
        when(redisIdWorker.nextId("order")).thenReturn(90001L);
        TransactionSendResult txResult = new TransactionSendResult();
        txResult.setLocalTransactionState(LocalTransactionState.COMMIT_MESSAGE);

        when(rocketMQTemplate.sendMessageInTransaction(eq(RocketMqSeckillOrderSender.TOPIC), any(Message.class), any()))
                .thenAnswer(invocation -> {
                    TxContext ctx = invocation.getArgument(2);
                    ctx.setLuaCode(0);
                    return txResult;
                });

        Result result = sender.send(200L);

        assertTrue(result.getSuccess());
        assertEquals(90001L, result.getData());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Message<SeckillOrderMessage>> msgCaptor = ArgumentCaptor.forClass(Message.class);
        ArgumentCaptor<Object> argCaptor = ArgumentCaptor.forClass(Object.class);
        verify(rocketMQTemplate).sendMessageInTransaction(
                eq(RocketMqSeckillOrderSender.TOPIC), msgCaptor.capture(), argCaptor.capture());

        Message<SeckillOrderMessage> sentMsg = msgCaptor.getValue();
        assertEquals("90001", sentMsg.getHeaders().get(RocketMQHeaders.KEYS));
        assertEquals(90001L, sentMsg.getPayload().getOrderId());
        assertEquals(1001L, sentMsg.getPayload().getUserId());
        assertEquals(200L, sentMsg.getPayload().getVoucherId());
        assertTrue(argCaptor.getValue() instanceof TxContext);
    }

    @Test
    @DisplayName("本地事务 ROLLBACK 且 luaCode=1 时返回库存不足")
    void send_rollbackStockInsufficient_returnsFailStock() {
        when(redisIdWorker.nextId("order")).thenReturn(90002L);
        TransactionSendResult txResult = new TransactionSendResult();
        txResult.setLocalTransactionState(LocalTransactionState.ROLLBACK_MESSAGE);

        when(rocketMQTemplate.sendMessageInTransaction(anyString(), any(Message.class), any()))
                .thenAnswer(invocation -> {
                    TxContext ctx = invocation.getArgument(2);
                    ctx.setLuaCode(1);
                    return txResult;
                });

        Result result = sender.send(200L);

        assertFalse(result.getSuccess());
        assertEquals("库存不足", result.getErrorMsg());
    }

    @Test
    @DisplayName("本地事务 ROLLBACK 且 luaCode=2 时返回不能重复下单")
    void send_rollbackDuplicateOrder_returnsFailDuplicate() {
        when(redisIdWorker.nextId("order")).thenReturn(90003L);
        TransactionSendResult txResult = new TransactionSendResult();
        txResult.setLocalTransactionState(LocalTransactionState.ROLLBACK_MESSAGE);

        when(rocketMQTemplate.sendMessageInTransaction(anyString(), any(Message.class), any()))
                .thenAnswer(invocation -> {
                    TxContext ctx = invocation.getArgument(2);
                    ctx.setLuaCode(2);
                    return txResult;
                });

        Result result = sender.send(200L);

        assertFalse(result.getSuccess());
        assertEquals("不能重复下单", result.getErrorMsg());
    }

    @Test
    @DisplayName("本地事务 UNKNOW（交由回查）时返回确认中提示，避免虚假下单成功")
    void send_unknownState_returnsFailPendingConfirmation() {
        when(redisIdWorker.nextId("order")).thenReturn(90004L);
        TransactionSendResult txResult = new TransactionSendResult();
        txResult.setLocalTransactionState(LocalTransactionState.UNKNOW);

        when(rocketMQTemplate.sendMessageInTransaction(anyString(), any(Message.class), any()))
                .thenReturn(txResult);

        Result result = sender.send(200L);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        assertEquals("下单结果确认中，请稍后查询订单", result.getErrorMsg());
    }

    @Test
    @DisplayName("事务发送返回 null 时返回确认中提示")
    void send_nullResult_returnsFailPendingConfirmation() {
        when(redisIdWorker.nextId("order")).thenReturn(90006L);
        when(rocketMQTemplate.sendMessageInTransaction(anyString(), any(Message.class), any()))
                .thenReturn(null);

        Result result = sender.send(200L);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        assertEquals("下单结果确认中，请稍后查询订单", result.getErrorMsg());
    }

    @Test
    @DisplayName("半消息发送抛异常时返回系统繁忙提示")
    void send_brokerException_returnsFailBusy() {
        when(redisIdWorker.nextId("order")).thenReturn(90005L);
        when(rocketMQTemplate.sendMessageInTransaction(anyString(), any(Message.class), any()))
                .thenThrow(new RuntimeException("broker timeout"));

        Result result = sender.send(200L);

        assertFalse(result.getSuccess());
        assertEquals("系统繁忙，请稍后重试", result.getErrorMsg());
    }
}
