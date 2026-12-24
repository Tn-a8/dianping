package com.hmdp.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.hmdp.dto.Result;
import com.hmdp.entity.Blog;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.utils.RedisConstants;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;

/**
 * 探店笔记点赞的事务边界：将 DB 点赞计数更新与 Redis ZSet 写入放在同一事务方法中。
 * 单独抽成 Bean 确保 @Transactional 走 Spring 代理，且外层 Redisson 锁包裹整个事务生命周期；
 * 若 Redis 写入抛出异常，事务自动回滚 DB 点赞计数，避免两边状态长期漂移。
 */
@Service
public class BlogLikeTxService {

    @Resource
    private BlogMapper blogMapper;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 切换用户对指定笔记的点赞状态（已点赞则取消，未点赞则新增）
     */
    @Transactional(rollbackFor = Exception.class)
    public Result toggleLike(Long blogId, Long userId) {
        Blog existing = blogMapper.selectById(blogId);
        if (existing == null) {
            return Result.fail("探店笔记不存在");
        }

        String key = RedisConstants.BLOG_LIKED_KEY + blogId;
        String member = userId.toString();
        Double score = stringRedisTemplate.opsForZSet().score(key, member);
        if (score == null) {
            // 未点赞：DB 点赞数 +1，影响行数 > 0 时再写入 Redis ZSet
            UpdateWrapper<Blog> updateWrapper = new UpdateWrapper<>();
            updateWrapper.eq("id", blogId)
                    .setSql("liked = IFNULL(liked, 0) + 1");
            int updated = blogMapper.update(null, updateWrapper);
            if (updated > 0) {
                stringRedisTemplate.opsForZSet().add(key, member, System.currentTimeMillis());
            }
        } else {
            // 已点赞：DB 点赞数 -1（限制 liked > 0 防扣成负值），影响行数 > 0 时再移除 ZSet 成员
            UpdateWrapper<Blog> updateWrapper = new UpdateWrapper<>();
            updateWrapper.eq("id", blogId)
                    .gt("liked", 0)
                    .setSql("liked = liked - 1");
            int updated = blogMapper.update(null, updateWrapper);
            if (updated > 0) {
                stringRedisTemplate.opsForZSet().remove(key, member);
            }
        }
        return Result.ok();
    }
}
