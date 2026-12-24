package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.entity.Blog;
import com.hmdp.entity.BlogComments;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogCommentsMapper;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogCommentsService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class BlogCommentsServiceImpl extends ServiceImpl<BlogCommentsMapper, BlogComments> implements IBlogCommentsService {

    @Resource
    private BlogMapper blogMapper;

    @Resource
    private IUserService userService;

    private static final int MAX_COMMENT_LENGTH = 255;

    /**
     * 发表探店评论（一级评论 parentId=0，二级回复 parentId>0 且维持两级结构）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result saveComment(BlogComments comment) {
        if (comment == null || comment.getBlogId() == null) {
            return Result.fail("探店笔记id不能为空");
        }
        if (StrUtil.isBlank(comment.getContent())) {
            return Result.fail("评论内容不能为空");
        }
        String trimmedContent = comment.getContent().trim();
        if (trimmedContent.length() > MAX_COMMENT_LENGTH) {
            return Result.fail("评论内容不能超过255字");
        }
        // 1. 校验笔记存在
        Blog blog = blogMapper.selectById(comment.getBlogId());
        if (blog == null) {
            return Result.fail("探店笔记不存在");
        }
        // 2. 校验一级/二级评论层级关系
        Long parentId = comment.getParentId() == null ? 0L : comment.getParentId();
        if (parentId < 0L) {
            return Result.fail("父评论参数非法");
        }
        Long answerId;
        if (parentId == 0L) {
            answerId = 0L;
        } else {
            BlogComments parent = baseMapper.selectById(parentId);
            if (parent == null) {
                return Result.fail("父评论不存在");
            }
            if (!comment.getBlogId().equals(parent.getBlogId())) {
                return Result.fail("不能跨笔记回复评论");
            }
            if (parent.getParentId() == null || parent.getParentId() != 0L) {
                return Result.fail("仅支持在二级结构内回复一级评论");
            }
            Long reqAnswerId = comment.getAnswerId();
            if (reqAnswerId == null || reqAnswerId <= 0L || reqAnswerId.equals(parentId)) {
                answerId = parentId;
            } else {
                BlogComments target = baseMapper.selectById(reqAnswerId);
                if (target == null
                        || !comment.getBlogId().equals(target.getBlogId())
                        || !parentId.equals(target.getParentId())) {
                    return Result.fail("回复的目标评论不存在或归属不匹配");
                }
                answerId = reqAnswerId;
            }
        }
        // 3. 保存评论（服务端受控写入 userId/liked/status）
        Long userId = UserHolder.getUser().getId();
        BlogComments toSave = new BlogComments();
        toSave.setUserId(userId);
        toSave.setBlogId(comment.getBlogId());
        toSave.setParentId(parentId);
        toSave.setAnswerId(answerId);
        toSave.setContent(trimmedContent);
        toSave.setLiked(0);
        toSave.setStatus(0);
        baseMapper.insert(toSave);

        // 4. 同事务维护 tb_blog.comments 计数（兼容默认 NULL）
        UpdateWrapper<Blog> updateWrapper = new UpdateWrapper<>();
        updateWrapper.eq("id", comment.getBlogId())
                .setSql("comments = IFNULL(comments, 0) + 1");
        blogMapper.update(null, updateWrapper);

        return Result.ok(toSave.getId());
    }

    /**
     * 分页查询指定笔记的一级评论（过滤 status = 2 禁止查看）
     */
    @Override
    public Result queryTopComments(Long blogId, Integer current) {
        if (blogId == null) {
            return Result.fail("探店笔记id不能为空");
        }
        int pageNo = (current == null || current < 1) ? 1 : current;
        QueryWrapper<BlogComments> wrapper = new QueryWrapper<>();
        wrapper.eq("blog_id", blogId)
                .eq("parent_id", 0L)
                .and(w -> w.isNull("status").or().ne("status", 2))
                .orderByAsc("create_time", "id");
        Page<BlogComments> page = baseMapper.selectPage(new Page<>(pageNo, SystemConstants.MAX_PAGE_SIZE), wrapper);
        List<BlogComments> records = page.getRecords();
        if (records == null || records.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }
        fillUserInfo(records);
        return Result.ok(records);
    }

    /**
     * 分页查询指定一级评论下的二级回复（过滤 status = 2 禁止查看）
     */
    @Override
    public Result queryReplies(Long parentId, Integer current) {
        if (parentId == null) {
            return Result.fail("父评论id不能为空");
        }
        int pageNo = (current == null || current < 1) ? 1 : current;
        QueryWrapper<BlogComments> wrapper = new QueryWrapper<>();
        wrapper.eq("parent_id", parentId)
                .and(w -> w.isNull("status").or().ne("status", 2))
                .orderByAsc("create_time", "id");
        Page<BlogComments> page = baseMapper.selectPage(new Page<>(pageNo, SystemConstants.MAX_PAGE_SIZE), wrapper);
        List<BlogComments> records = page.getRecords();
        if (records == null || records.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }
        fillUserInfo(records);
        return Result.ok(records);
    }

    /**
     * 删除本人评论：一级评论级联删除全部二级回复，并精准扣减 tb_blog.comments
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result deleteComment(Long id) {
        if (id == null) {
            return Result.fail("评论id不能为空");
        }
        BlogComments comment = baseMapper.selectById(id);
        if (comment == null) {
            return Result.fail("评论不存在");
        }
        Long currentUserId = UserHolder.getUser().getId();
        if (!currentUserId.equals(comment.getUserId())) {
            return Result.fail("无权删除他人评论");
        }
        int deletedCount = baseMapper.deleteById(id);
        if (deletedCount <= 0) {
            return Result.fail("评论不存在");
        }
        // 若为一级评论，连带删除其下所有二级回复并累计删除条数
        if (comment.getParentId() == null || comment.getParentId() == 0L) {
            QueryWrapper<BlogComments> replyWrapper = new QueryWrapper<>();
            replyWrapper.eq("parent_id", id);
            deletedCount += baseMapper.delete(replyWrapper);
        }
        if (comment.getBlogId() != null) {
            UpdateWrapper<Blog> updateWrapper = new UpdateWrapper<>();
            updateWrapper.eq("id", comment.getBlogId())
                    .setSql("comments = GREATEST(IFNULL(comments, 0) - " + deletedCount + ", 0)");
            blogMapper.update(null, updateWrapper);
        }
        return Result.ok();
    }

    /**
     * 批量查询并回填评论作者的昵称与头像（防 N+1 与用户不存在 NPE）
     */
    private void fillUserInfo(List<BlogComments> records) {
        Set<Long> userIds = records.stream()
                .map(BlogComments::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (userIds.isEmpty()) {
            return;
        }
        List<User> users = userService.listByIds(userIds);
        if (users == null || users.isEmpty()) {
            return;
        }
        Map<Long, User> userMap = users.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(User::getId, Function.identity(), (a, b) -> a));
        for (BlogComments record : records) {
            User user = userMap.get(record.getUserId());
            if (user != null) {
                record.setNickName(user.getNickName());
                record.setIcon(user.getIcon());
            }
        }
    }
}
