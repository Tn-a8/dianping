package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.dto.ScrollResult;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.BlogComments;
import com.hmdp.entity.Follow;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogCommentsMapper;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IFollowService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.FEED_KEY;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class BlogServiceImpl extends ServiceImpl<BlogMapper, Blog> implements IBlogService {
    @Resource
    private IUserService userService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private IFollowService followService;
    @Resource
    private BlogCommentsMapper blogCommentsMapper;
    @Resource
    private RedissonClient redissonClient;
    @Resource
    private BlogLikeTxService blogLikeTxService;

    @Override
    public Result queryHotBlog(Integer current) {
        // 根据用户查询
        Page<Blog> page = query()
                .orderByDesc("liked")
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
        // 获取当前页数据
        List<Blog> records = page.getRecords();
        // 查询用户
        records.forEach(blog -> {
            this.queryBlogUser(blog);
            this.BlogisLiked(blog);
        });
        return Result.ok(records);
    }

    @Override
    public Result queryBlogById(Long id) {
        //1. 获取博客数据
        Blog blog = getById(id);
        if (blog == null) {
            return Result.fail("博客不存在");
        }
        //2. 获取用户信息
        queryBlogUser(blog);
        //3. 判断用户是否已点赞
        BlogisLiked(blog);
        return Result.ok(blog);
    }

    private void BlogisLiked(Blog blog) {
        // 1.获取登录用户
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            // 未登录，无需判断是否点赞
            return;
        }
        Long userId = user.getId();
        // 2.判断用户是否已经点赞
        String key = RedisConstants.BLOG_LIKED_KEY + blog.getId();
        Double score = stringRedisTemplate.opsForZSet().score(key, userId.toString());
        blog.setIsLike(score != null);
    }

    /**
     * 切换笔记点赞状态：外层加用户+笔记维度 Redisson 锁防高频连点，内层走独立事务 Bean 保证 DB 与 Redis 一致性
     */
    @Override
    public Result likeBlog(Long id) {
        if (id == null) {
            return Result.fail("探店笔记id不能为空");
        }
        Long userId = UserHolder.getUser().getId();
        RLock lock = redissonClient.getLock(RedisConstants.LOCK_BLOG_LIKE_KEY + id + ":" + userId);
        boolean locked = lock.tryLock();
        if (!locked) {
            return Result.fail("操作过于频繁，请稍后重试");
        }
        try {
            return blogLikeTxService.toggleLike(id, userId);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Result queryBloglikes(Long id) {
        String key = RedisConstants.BLOG_LIKED_KEY + id;
        // 1.查询top5的点赞用户 zrange key 0 4
        Set<String> top5 = stringRedisTemplate.opsForZSet().range(key, 0, 4);
        if (top5 == null || top5.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }
        // 2.解析出其中的用户id
        List<Long> ids = top5.stream().map(Long::valueOf).collect(Collectors.toList());
        String idStr = StrUtil.join(",", ids);
        // 3.根据用户id查询用户
        List<UserDTO> userDTOS = userService.query()
                .in("id", ids).last("ORDER BY FIELD(id," + idStr + ")").list()
                .stream()
                .map(user -> BeanUtil.copyProperties(user, UserDTO.class))
                .collect(Collectors.toList());

        // 4.返回用户
        return Result.ok(userDTOS);
    }

    @Override
    public Result saveBlog(Blog blog) {
        if (blog == null) {
            return Result.fail("笔记内容不能为空");
        }
        if (blog.getShopId() == null) {
            return Result.fail("请选择关联商户");
        }
        if (StrUtil.isBlank(blog.getTitle())) {
            return Result.fail("笔记标题不能为空");
        }
        if (StrUtil.isBlank(blog.getContent())) {
            return Result.fail("笔记正文不能为空");
        }
        if (StrUtil.isBlank(blog.getImages())) {
            return Result.fail("请至少上传一张照片");
        }
        blog.setTitle(blog.getTitle().trim());
        blog.setContent(blog.getContent().trim());
        // 1.获取登录用户并服务端受控初始化点赞与评论计数
        UserDTO user = UserHolder.getUser();
        blog.setUserId(user.getId());
        blog.setLiked(0);
        blog.setComments(0);
        // 2.保存探店笔记
        boolean isSucess = save(blog);
        if (!isSucess) {
            return Result.fail("新增博客失败");
        }
        // 3.查询博主的所有粉丝 select * where follow_user_id = ?
        List<Follow> follows = followService.query().eq("follow_user_id", user.getId()).list();
        for (Follow follow : follows) {
            // 4.1.获取粉丝id
            Long userId = follow.getUserId();
            // 4.2.推送
            String key = FEED_KEY + userId;
            stringRedisTemplate.opsForZSet().add(key, blog.getId().toString(), System.currentTimeMillis());
        }
        return Result.ok(blog.getId());
    }

    /**
     * 修改本人探店笔记，仅允许通过字段白名单更新 title/content/images/shopId
     */
    @Override
    public Result updateBlog(Blog blog) {
        if (blog == null || blog.getId() == null) {
            return Result.fail("笔记id不能为空");
        }
        Blog existing = baseMapper.selectById(blog.getId());
        if (existing == null) {
            return Result.fail("探店笔记不存在");
        }
        Long currentUserId = UserHolder.getUser().getId();
        if (!currentUserId.equals(existing.getUserId())) {
            return Result.fail("无权修改他人笔记");
        }
        if (blog.getTitle() == null && blog.getContent() == null
                && blog.getImages() == null && blog.getShopId() == null) {
            return Result.fail("无可更新的笔记内容");
        }
        if (blog.getTitle() != null && StrUtil.isBlank(blog.getTitle())) {
            return Result.fail("笔记标题不能为空");
        }
        if (blog.getContent() != null && StrUtil.isBlank(blog.getContent())) {
            return Result.fail("笔记正文不能为空");
        }
        if (blog.getImages() != null && StrUtil.isBlank(blog.getImages())) {
            return Result.fail("请至少上传一张照片");
        }
        // 显式白名单构造更新对象，严禁覆盖 userId / liked / comments
        Blog updateEntity = new Blog();
        updateEntity.setId(existing.getId());
        updateEntity.setTitle(blog.getTitle() == null ? null : blog.getTitle().trim());
        updateEntity.setContent(blog.getContent() == null ? null : blog.getContent().trim());
        updateEntity.setImages(blog.getImages() == null ? null : blog.getImages().trim());
        updateEntity.setShopId(blog.getShopId());
        int updated = baseMapper.updateById(updateEntity);
        if (updated <= 0) {
            return Result.fail("修改笔记失败");
        }
        return Result.ok();
    }

    /**
     * 删除本人探店笔记，校验作者身份后调用公共级联删除
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result deleteBlog(Long id) {
        if (id == null) {
            return Result.fail("笔记id不能为空");
        }
        Blog existing = baseMapper.selectById(id);
        if (existing == null) {
            return Result.fail("探店笔记不存在");
        }
        Long currentUserId = UserHolder.getUser().getId();
        if (!currentUserId.equals(existing.getUserId())) {
            return Result.fail("无权删除他人笔记");
        }
        boolean removed = removeBlogCascade(id);
        if (!removed) {
            return Result.fail("探店笔记不存在");
        }
        return Result.ok();
    }

    /**
     * 公共笔记级联删除：同事务删除 tb_blog 与关联 tb_blog_comments，并清理 Redis 点赞集合
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeBlogCascade(Long blogId) {
        if (blogId == null) {
            return false;
        }
        int deleted = baseMapper.deleteById(blogId);
        if (deleted <= 0) {
            return false;
        }
        QueryWrapper<BlogComments> commentWrapper = new QueryWrapper<>();
        commentWrapper.eq("blog_id", blogId);
        blogCommentsMapper.delete(commentWrapper);
        // 清理该笔记对应的 Redis 点赞集合，不遍历清理粉丝 feed 收件箱
        stringRedisTemplate.delete(RedisConstants.BLOG_LIKED_KEY + blogId);
        return true;
    }

    @Override
    public Result queryBlogOfFollow(Long max, Integer offset) {
        // 1.获取当前用户
        Long userId = UserHolder.getUser().getId();
        // 2.查询用户收件箱 ZREVRANGEBYSCORE key Max Min LIMIT offset count
        String key = FEED_KEY + userId;
        Set<ZSetOperations.TypedTuple<String>> typedTuples = stringRedisTemplate.opsForZSet().reverseRangeByScoreWithScores(key, 0, max, offset, 2);
        // 3.非空判断
        if (typedTuples == null || typedTuples.isEmpty()){
            return Result.ok();
        }
        // 4.解析数据 blogId、minTime（时间戳）、offset
        long minTime = 0;
        int os = 1;
        List<Long> ids = new ArrayList<>(typedTuples.size());
        for(ZSetOperations.TypedTuple<String> tuple : typedTuples){
            if (tuple == null || tuple.getValue() == null || tuple.getScore() == null) {
                continue;
            }
            // 4.1.获取id
            ids.add(Long.valueOf(tuple.getValue()));
            // 4.2.获取分数(时间戳）
            long time = tuple.getScore().longValue();

            if (time == minTime){
                os++;
            }else{
                minTime = time;
                os = 1;
            }
        }
        os = minTime == max ? os + offset : os;
        if (ids.isEmpty()) {
            ScrollResult emptyResult = new ScrollResult();
            emptyResult.setList(Collections.emptyList());
            emptyResult.setOffset(os);
            emptyResult.setMinTime(minTime);
            return Result.ok(emptyResult);
        }
        // 5.根据id查询blog（兼容部分或全部笔记已被物理删除的情况）
        String idStr = StrUtil.join(",", ids);
        QueryWrapper<Blog> queryWrapper = new QueryWrapper<>();
        queryWrapper.in("id", ids).last("ORDER BY FIELD(id," + idStr + ")");
        List<Blog> blogs = baseMapper.selectList(queryWrapper);
        if (blogs == null || blogs.isEmpty()) {
            ScrollResult emptyResult = new ScrollResult();
            emptyResult.setList(Collections.emptyList());
            emptyResult.setOffset(os);
            emptyResult.setMinTime(minTime);
            return Result.ok(emptyResult);
        }
        for (Blog blog : blogs){
            // 5.1.查询blog有关的用户
            queryBlogUser(blog);
            // 5.2.查询blog是否被点赞
            BlogisLiked(blog);
        }

        // 6.返回结果
        ScrollResult r = new ScrollResult();
        r.setList(blogs);
        r.setOffset(os);
        r.setMinTime(minTime);
        return Result.ok(r);
    }

    private void queryBlogUser(Blog blog) {
        Long userId = blog.getUserId();
        User user = userService.getById(userId);
        if (user == null) {
            return;
        }
        blog.setName(user.getNickName());
        blog.setIcon(user.getIcon());
    }
}
