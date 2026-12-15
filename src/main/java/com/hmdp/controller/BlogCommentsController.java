package com.hmdp.controller;


import com.hmdp.dto.Result;
import com.hmdp.entity.BlogComments;
import com.hmdp.service.IBlogCommentsService;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;

/**
 * <p>
 *  前端控制器
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@RestController
@RequestMapping("/blog-comments")
public class BlogCommentsController {

    @Resource
    private IBlogCommentsService blogCommentsService;

    /**
     * 发表探店评论（支持一级评论与二级回复）
     */
    @PostMapping
    public Result saveComment(@RequestBody BlogComments comment) {
        return blogCommentsService.saveComment(comment);
    }

    /**
     * 分页查询探店笔记的一级评论列表
     */
    @GetMapping("/{blogId}")
    public Result queryTopComments(
            @PathVariable("blogId") Long blogId,
            @RequestParam(value = "current", defaultValue = "1") Integer current) {
        return blogCommentsService.queryTopComments(blogId, current);
    }

    /**
     * 分页查询某条一级评论下的二级回复列表
     */
    @GetMapping("/replies/{parentId}")
    public Result queryReplies(
            @PathVariable("parentId") Long parentId,
            @RequestParam(value = "current", defaultValue = "1") Integer current) {
        return blogCommentsService.queryReplies(parentId, current);
    }

    /**
     * 删除本人评论（删除一级评论时级联删除其下二级回复）
     */
    @DeleteMapping("/{id}")
    public Result deleteComment(@PathVariable("id") Long id) {
        return blogCommentsService.deleteComment(id);
    }
}
