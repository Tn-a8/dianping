package com.hmdp.service;

import com.hmdp.dto.Result;
import com.hmdp.entity.Blog;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface IBlogService extends IService<Blog> {

    Result queryHotBlog(Integer current);

    Result queryBlogById(Long id);

    Result likeBlog(Long id);

    Result queryBloglikes(Long id);

    Result saveBlog(Blog blog);

    /**
     * 修改本人探店笔记
     */
    Result updateBlog(Blog blog);

    /**
     * 删除本人探店笔记
     */
    Result deleteBlog(Long id);

    /**
     * 无作者校验的公共笔记级联删除（供用户端本人删除与后台管理删除复用）
     */
    boolean removeBlogCascade(Long blogId);

    Result queryBlogOfFollow(Long max, Integer offset);
}
