package com.hmdp.service;

import com.hmdp.dto.Result;
import com.hmdp.entity.BlogComments;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface IBlogCommentsService extends IService<BlogComments> {

    /**
     * 发表探店评论或回复
     */
    Result saveComment(BlogComments comment);

    /**
     * 分页查询指定笔记的一级评论
     */
    Result queryTopComments(Long blogId, Integer current);

    /**
     * 分页查询指定一级评论的二级回复
     */
    Result queryReplies(Long parentId, Integer current);

    /**
     * 删除本人评论
     */
    Result deleteComment(Long id);
}
