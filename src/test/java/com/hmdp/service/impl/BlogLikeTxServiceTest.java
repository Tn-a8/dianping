package com.hmdp.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.hmdp.dto.Result;
import com.hmdp.entity.Blog;
import com.hmdp.mapper.BlogMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("BlogLikeTxService 点赞事务一致性单元测试")
class BlogLikeTxServiceTest {

    @Mock
    private BlogMapper blogMapper;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ZSetOperations<String, String> zSetOperations;

    @InjectMocks
    private BlogLikeTxService blogLikeTxService;

    @Test
    @DisplayName("笔记不存在时返回失败，不更新 DB 也不写 Redis")
    void toggleLike_nonExistentBlog_returnsFail() {
        when(blogMapper.selectById(9999L)).thenReturn(null);

        Result result = blogLikeTxService.toggleLike(9999L, 101L);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        assertEquals("探店笔记不存在", result.getErrorMsg());
        verify(blogMapper, never()).update(any(), any());
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    @DisplayName("未点赞时 DB liked+1 且写入 ZSet；已点赞时 DB liked-1(带 liked>0) 且移除 ZSet")
    @SuppressWarnings("unchecked")
    void toggleLike_likeAndUnlike_updatesDbAndZset() {
        when(blogMapper.selectById(5L)).thenReturn(new Blog().setId(5L));
        when(stringRedisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.score("blog:liked:5", "101")).thenReturn(null);
        when(blogMapper.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        Result likeRes = blogLikeTxService.toggleLike(5L, 101L);
        assertTrue(Boolean.TRUE.equals(likeRes.getSuccess()));
        verify(zSetOperations).add(eq("blog:liked:5"), eq("101"), anyDouble());

        // 取消点赞
        when(zSetOperations.score("blog:liked:5", "101")).thenReturn(1700000000000.0);
        Result unlikeRes = blogLikeTxService.toggleLike(5L, 101L);
        assertTrue(Boolean.TRUE.equals(unlikeRes.getSuccess()));
        verify(zSetOperations).remove("blog:liked:5", "101");

        ArgumentCaptor<UpdateWrapper<Blog>> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(blogMapper, times(2)).update(isNull(), captor.capture());
        assertTrue(captor.getAllValues().get(1).getSqlSegment().contains("liked >"));
    }

    @Test
    @DisplayName("DB 更新 0 行受影响时不触碰 Redis ZSet")
    @SuppressWarnings("unchecked")
    void toggleLike_dbUpdateZeroRows_doesNotTouchRedis() {
        when(blogMapper.selectById(5L)).thenReturn(new Blog().setId(5L));
        when(stringRedisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.score("blog:liked:5", "101")).thenReturn(null);
        when(blogMapper.update(isNull(), any(UpdateWrapper.class))).thenReturn(0);

        Result res = blogLikeTxService.toggleLike(5L, 101L);
        assertTrue(Boolean.TRUE.equals(res.getSuccess()));
        verify(zSetOperations, never()).add(anyString(), anyString(), anyDouble());
        verify(zSetOperations, never()).remove(anyString(), any());
    }

    @Test
    @DisplayName("Redis 写入异常向外抛出，且 toggleLike 声明了 @Transactional(rollbackFor=Exception.class) 以回滚 DB")
    @SuppressWarnings("unchecked")
    void toggleLike_redisException_propagatesAndHasTransactionalRollback() throws Exception {
        Method method = BlogLikeTxService.class.getMethod("toggleLike", Long.class, Long.class);
        Transactional tx = method.getAnnotation(Transactional.class);
        assertNotNull(tx);
        assertArrayEquals(new Class<?>[]{Exception.class}, tx.rollbackFor());

        when(blogMapper.selectById(5L)).thenReturn(new Blog().setId(5L));
        when(stringRedisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.score("blog:liked:5", "101")).thenReturn(null);
        when(blogMapper.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);
        when(zSetOperations.add(eq("blog:liked:5"), eq("101"), anyDouble()))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThrows(RedisConnectionFailureException.class, () -> blogLikeTxService.toggleLike(5L, 101L));
    }
}
