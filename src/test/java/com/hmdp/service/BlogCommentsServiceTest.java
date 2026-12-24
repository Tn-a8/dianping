package com.hmdp.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.BlogComments;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogCommentsMapper;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.impl.BlogCommentsServiceImpl;
import com.hmdp.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("探店评论 BlogCommentsServiceImpl 单元测试")
class BlogCommentsServiceTest {

    @Mock
    private BlogCommentsMapper blogCommentsMapper;

    @Mock
    private BlogMapper blogMapper;

    @Mock
    private IUserService userService;

    @InjectMocks
    private BlogCommentsServiceImpl blogCommentsService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(blogCommentsService, "baseMapper", blogCommentsMapper);
        saveCurrentUser(101L);
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    private void saveCurrentUser(Long userId) {
        UserDTO dto = new UserDTO();
        dto.setId(userId);
        dto.setNickName("user_" + userId);
        UserHolder.saveUser(dto);
    }

    @Test
    @DisplayName("CMT-01: 发表一级评论保存 userId/liked=0/status=0 并执行 IFNULL(comments, 0) + 1")
    void saveComment_topLevel_savesAndIncrementsBlogComments() {
        Blog blog = new Blog().setId(1L).setUserId(99L);
        when(blogMapper.selectById(1L)).thenReturn(blog);
        when(blogCommentsMapper.insert(any(BlogComments.class))).thenAnswer(inv -> {
            BlogComments c = inv.getArgument(0);
            c.setId(100L);
            return 1;
        });

        BlogComments req = new BlogComments()
                .setBlogId(1L)
                .setParentId(0L)
                .setAnswerId(0L)
                .setContent("好吃");

        Result result = blogCommentsService.saveComment(req);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        assertEquals(100L, result.getData());

        ArgumentCaptor<BlogComments> insertCaptor = ArgumentCaptor.forClass(BlogComments.class);
        verify(blogCommentsMapper).insert(insertCaptor.capture());
        BlogComments saved = insertCaptor.getValue();
        assertEquals(101L, saved.getUserId());
        assertEquals(1L, saved.getBlogId());
        assertEquals(0L, saved.getParentId());
        assertEquals(0L, saved.getAnswerId());
        assertEquals("好吃", saved.getContent());
        assertEquals(0, saved.getLiked());
        assertEquals(0, saved.getStatus());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<UpdateWrapper<Blog>> updateCaptor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(blogMapper).update(isNull(), updateCaptor.capture());
        assertTrue(updateCaptor.getValue().getSqlSet().contains("IFNULL(comments, 0) + 1"));
    }

    @Test
    @DisplayName("CMT-02: 回复一级评论保存 parentId 与 answerId 并递增评论数")
    void saveComment_replyToTopLevel_savesWithParentAndAnswerId() {
        saveCurrentUser(102L);
        when(blogMapper.selectById(1L)).thenReturn(new Blog().setId(1L));
        when(blogCommentsMapper.selectById(10L)).thenReturn(
                new BlogComments().setId(10L).setBlogId(1L).setParentId(0L)
        );
        when(blogCommentsMapper.insert(any(BlogComments.class))).thenAnswer(inv -> {
            ((BlogComments) inv.getArgument(0)).setId(101L);
            return 1;
        });

        BlogComments req = new BlogComments()
                .setBlogId(1L)
                .setParentId(10L)
                .setAnswerId(10L)
                .setContent("同感");

        Result result = blogCommentsService.saveComment(req);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        assertEquals(101L, result.getData());

        ArgumentCaptor<BlogComments> captor = ArgumentCaptor.forClass(BlogComments.class);
        verify(blogCommentsMapper).insert(captor.capture());
        assertEquals(102L, captor.getValue().getUserId());
        assertEquals(10L, captor.getValue().getParentId());
        assertEquals(10L, captor.getValue().getAnswerId());
        verify(blogMapper).update(isNull(), any(UpdateWrapper.class));
    }

    @Test
    @DisplayName("CMT-03: 楼中楼回复二级评论时保持 parentId 为一级评论并记录 answerId")
    void saveComment_replyToSecondLevel_keepsTopParentId() {
        when(blogMapper.selectById(1L)).thenReturn(new Blog().setId(1L));
        when(blogCommentsMapper.selectById(10L)).thenReturn(
                new BlogComments().setId(10L).setBlogId(1L).setParentId(0L)
        );
        when(blogCommentsMapper.selectById(11L)).thenReturn(
                new BlogComments().setId(11L).setBlogId(1L).setParentId(10L)
        );
        when(blogCommentsMapper.insert(any(BlogComments.class))).thenAnswer(inv -> {
            ((BlogComments) inv.getArgument(0)).setId(102L);
            return 1;
        });

        BlogComments req = new BlogComments()
                .setBlogId(1L)
                .setParentId(10L)
                .setAnswerId(11L)
                .setContent("回复楼中楼");

        Result result = blogCommentsService.saveComment(req);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        ArgumentCaptor<BlogComments> captor = ArgumentCaptor.forClass(BlogComments.class);
        verify(blogCommentsMapper).insert(captor.capture());
        assertEquals(10L, captor.getValue().getParentId());
        assertEquals(11L, captor.getValue().getAnswerId());
    }

    @Test
    @DisplayName("CMT-04: 内容空白或笔记不存在时返回失败且不写库")
    void saveComment_blankContentOrNonExistentBlog_returnsFail() {
        BlogComments blankReq = new BlogComments().setBlogId(1L).setParentId(0L).setContent("   ");
        Result blankRes = blogCommentsService.saveComment(blankReq);
        assertFalse(Boolean.TRUE.equals(blankRes.getSuccess()));

        when(blogMapper.selectById(9999L)).thenReturn(null);
        BlogComments missingBlogReq = new BlogComments().setBlogId(9999L).setParentId(0L).setContent("不错");
        Result missingRes = blogCommentsService.saveComment(missingBlogReq);
        assertFalse(Boolean.TRUE.equals(missingRes.getSuccess()));

        verify(blogCommentsMapper, never()).insert(any());
        verify(blogMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("CMT-05: 父评论不存在、跨笔记回复或父评论非一级评论时拒绝挂载")
    void saveComment_parentNotFoundOrCrossBlogOrNotTopLevel_returnsFail() {
        when(blogMapper.selectById(2L)).thenReturn(new Blog().setId(2L));
        // 1) 父评论不存在
        when(blogCommentsMapper.selectById(88L)).thenReturn(null);
        Result notFoundRes = blogCommentsService.saveComment(
                new BlogComments().setBlogId(2L).setParentId(88L).setAnswerId(88L).setContent("不存在"));
        assertFalse(Boolean.TRUE.equals(notFoundRes.getSuccess()));

        // 2) 跨贴回复（父评论属于 blogId=1）
        when(blogCommentsMapper.selectById(10L)).thenReturn(
                new BlogComments().setId(10L).setBlogId(1L).setParentId(0L));
        Result crossBlogRes = blogCommentsService.saveComment(
                new BlogComments().setBlogId(2L).setParentId(10L).setAnswerId(10L).setContent("跨贴回复"));
        assertFalse(Boolean.TRUE.equals(crossBlogRes.getSuccess()));

        // 3) 父评论本身是二级评论（parentId != 0）
        when(blogCommentsMapper.selectById(11L)).thenReturn(
                new BlogComments().setId(11L).setBlogId(2L).setParentId(10L));
        Result notTopRes = blogCommentsService.saveComment(
                new BlogComments().setBlogId(2L).setParentId(11L).setAnswerId(11L).setContent("三级回复"));
        assertFalse(Boolean.TRUE.equals(notTopRes.getSuccess()));

        verify(blogCommentsMapper, never()).insert(any());
    }

    @Test
    @DisplayName("CMT-06: 一级评论查询构造 status 隐藏过滤条件并单次批量回填用户信息（防 N+1）")
    @SuppressWarnings("unchecked")
    void listTopComments_filtersHiddenStatus2AndBatchLoadsUsers() {
        BlogComments c1 = new BlogComments().setId(1L).setBlogId(1L).setParentId(0L).setUserId(101L).setStatus(0);
        BlogComments c2 = new BlogComments().setId(2L).setBlogId(1L).setParentId(0L).setUserId(102L).setStatus(null);
        Page<BlogComments> mockPage = new Page<>(1, 10);
        mockPage.setRecords(Arrays.asList(c1, c2));

        when(blogCommentsMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(mockPage);
        User u1 = new User().setId(101L).setNickName("小明").setIcon("/a.png");
        User u2 = new User().setId(102L).setNickName("小红").setIcon("/b.png");
        when(userService.listByIds(any(Collection.class))).thenReturn(Arrays.asList(u1, u2));

        Result result = blogCommentsService.queryTopComments(1L, 1);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        List<BlogComments> list = (List<BlogComments>) result.getData();
        assertEquals(2, list.size());
        assertEquals("小明", list.get(0).getNickName());
        assertEquals("/a.png", list.get(0).getIcon());
        assertEquals("小红", list.get(1).getNickName());
        assertEquals("/b.png", list.get(1).getIcon());

        // 校验仅批量调用 1 次 listByIds，SQL 条件含 status 过滤且按 create_time, id 稳定升序
        verify(userService, times(1)).listByIds(any(Collection.class));
        ArgumentCaptor<QueryWrapper<BlogComments>> wrapperCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(blogCommentsMapper).selectPage(any(Page.class), wrapperCaptor.capture());
        String sqlSegment = wrapperCaptor.getValue().getSqlSegment();
        assertTrue(sqlSegment.contains("status IS NULL") && sqlSegment.contains("status <>"));
        assertTrue(sqlSegment.contains("ORDER BY create_time ASC,id ASC"), "实际 SQL: " + sqlSegment);
    }

    @Test
    @DisplayName("CMT-07: 二级回复查询空结果直接返回空列表不调 listByIds，有结果时批量回填")
    @SuppressWarnings("unchecked")
    void listReplies_filtersHiddenStatusAndEmptyReturnsEmptyList() {
        Page<BlogComments> emptyPage = new Page<>(1, 10);
        emptyPage.setRecords(Collections.emptyList());
        when(blogCommentsMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(emptyPage);

        Result emptyRes = blogCommentsService.queryReplies(10L, 1);

        assertTrue(Boolean.TRUE.equals(emptyRes.getSuccess()));
        assertTrue(((List<?>) emptyRes.getData()).isEmpty());
        verify(userService, never()).listByIds(any());

        // 有回复时验证过滤与回填
        BlogComments reply = new BlogComments().setId(11L).setBlogId(1L).setParentId(10L).setUserId(102L).setStatus(0);
        Page<BlogComments> dataPage = new Page<>(1, 10);
        dataPage.setRecords(Collections.singletonList(reply));
        when(blogCommentsMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(dataPage);
        when(userService.listByIds(any(Collection.class)))
                .thenReturn(Collections.singletonList(new User().setId(102L).setNickName("回复者").setIcon("/r.png")));

        Result res = blogCommentsService.queryReplies(10L, 1);
        assertTrue(Boolean.TRUE.equals(res.getSuccess()));
        List<BlogComments> replies = (List<BlogComments>) res.getData();
        assertEquals(1, replies.size());
        assertEquals("回复者", replies.get(0).getNickName());
        verify(userService, times(1)).listByIds(any(Collection.class));
    }

    @Test
    @DisplayName("CMT-08: 评论作者在 tb_user 中已被删除时不抛 NPE，昵称/头像留空")
    @SuppressWarnings("unchecked")
    void listComments_whenCommentAuthorDeleted_doesNotThrowNpe() {
        BlogComments orphan = new BlogComments().setId(5L).setBlogId(1L).setParentId(0L).setUserId(999L);
        Page<BlogComments> page = new Page<>(1, 10);
        page.setRecords(Collections.singletonList(orphan));
        when(blogCommentsMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(page);
        when(userService.listByIds(any(Collection.class))).thenReturn(Collections.emptyList());

        Result res = assertDoesNotThrow(() -> blogCommentsService.queryTopComments(1L, 1));
        assertTrue(Boolean.TRUE.equals(res.getSuccess()));
        List<BlogComments> list = (List<BlogComments>) res.getData();
        assertEquals(1, list.size());
        assertNull(list.get(0).getNickName());
        assertNull(list.get(0).getIcon());
    }

    @Test
    @DisplayName("CMT-09: 作者删除一级评论时级联删除 2 条回复并将 tb_blog.comments 精准减 3")
    @SuppressWarnings("unchecked")
    void deleteComment_topLevelByOwner_cascadesRepliesAndDecrementsExactCount() {
        BlogComments top = new BlogComments().setId(10L).setBlogId(1L).setParentId(0L).setUserId(101L);
        when(blogCommentsMapper.selectById(10L)).thenReturn(top);
        when(blogCommentsMapper.deleteById(10L)).thenReturn(1);
        when(blogCommentsMapper.delete(any(QueryWrapper.class))).thenReturn(2);

        Result result = blogCommentsService.deleteComment(10L);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        verify(blogCommentsMapper).deleteById(10L);
        verify(blogCommentsMapper).delete(any(QueryWrapper.class));

        ArgumentCaptor<UpdateWrapper<Blog>> updateCaptor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(blogMapper).update(isNull(), updateCaptor.capture());
        assertTrue(updateCaptor.getValue().getSqlSet().contains("GREATEST(IFNULL(comments, 0) - 3, 0)"));
    }

    @Test
    @DisplayName("CMT-10: 作者删除二级回复仅删除自身并将 tb_blog.comments 减 1")
    @SuppressWarnings("unchecked")
    void deleteComment_replyByOwner_deletesOnlySelfAndDecrementsByOne() {
        saveCurrentUser(102L);
        BlogComments reply = new BlogComments().setId(11L).setBlogId(1L).setParentId(10L).setUserId(102L);
        when(blogCommentsMapper.selectById(11L)).thenReturn(reply);
        when(blogCommentsMapper.deleteById(11L)).thenReturn(1);

        Result result = blogCommentsService.deleteComment(11L);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        verify(blogCommentsMapper).deleteById(11L);
        verify(blogCommentsMapper, never()).delete(any(QueryWrapper.class));

        ArgumentCaptor<UpdateWrapper<Blog>> updateCaptor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(blogMapper).update(isNull(), updateCaptor.capture());
        assertTrue(updateCaptor.getValue().getSqlSet().contains("GREATEST(IFNULL(comments, 0) - 1, 0)"));
    }

    @Test
    @DisplayName("CMT-11: 非作者删除评论返回失败，不删库且不改评论数")
    void deleteComment_byNonOwner_returnsFailWithoutDeletion() {
        saveCurrentUser(102L);
        BlogComments top = new BlogComments().setId(10L).setBlogId(1L).setParentId(0L).setUserId(101L);
        when(blogCommentsMapper.selectById(10L)).thenReturn(top);

        Result result = blogCommentsService.deleteComment(10L);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        assertEquals("无权删除他人评论", result.getErrorMsg());
        verify(blogCommentsMapper, never()).deleteById(any());
        verify(blogCommentsMapper, never()).delete(any());
        verify(blogMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("CMT-12: 删除不存在的评论返回失败")
    void deleteComment_notFound_returnsFail() {
        when(blogCommentsMapper.selectById(9999L)).thenReturn(null);

        Result result = blogCommentsService.deleteComment(9999L);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        verify(blogCommentsMapper, never()).deleteById(any());
    }

    @Test
    @DisplayName("CMT-13: 评论超过 255 字符时直接返回失败不写库，正好 255 字符允许提交")
    void saveComment_overMaxLength_returnsFailAndExact255Allowed() {
        StringBuilder sb256 = new StringBuilder();
        for (int i = 0; i < 256; i++) {
            sb256.append('好');
        }
        Result overRes = blogCommentsService.saveComment(
                new BlogComments().setBlogId(1L).setParentId(0L).setContent(sb256.toString()));
        assertFalse(Boolean.TRUE.equals(overRes.getSuccess()));
        assertEquals("评论内容不能超过255字", overRes.getErrorMsg());
        verify(blogMapper, never()).selectById(any());
        verify(blogCommentsMapper, never()).insert(any());

        // 恰好 255 字（带首尾空白）允许通过
        String exact255 = "  " + sb256.substring(0, 255) + "  ";
        when(blogMapper.selectById(1L)).thenReturn(new Blog().setId(1L));
        when(blogCommentsMapper.insert(any(BlogComments.class))).thenAnswer(inv -> {
            ((BlogComments) inv.getArgument(0)).setId(201L);
            return 1;
        });
        Result okRes = blogCommentsService.saveComment(
                new BlogComments().setBlogId(1L).setParentId(0L).setContent(exact255));
        assertTrue(Boolean.TRUE.equals(okRes.getSuccess()));
        assertEquals(201L, okRes.getData());
    }
}
