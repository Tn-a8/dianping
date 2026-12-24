package com.hmdp.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.dto.Result;
import com.hmdp.dto.ScrollResult;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogCommentsMapper;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.impl.BlogLikeTxService;
import com.hmdp.service.impl.BlogServiceImpl;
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
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("探店笔记删改与关注流容错 BlogServiceImpl 单元测试")
class BlogManageServiceTest {

    @Mock
    private BlogMapper blogMapper;

    @Mock
    private BlogCommentsMapper blogCommentsMapper;

    @Mock
    private IUserService userService;

    @Mock
    private IFollowService followService;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ZSetOperations<String, String> zSetOperations;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RLock rLock;

    @Mock
    private BlogLikeTxService blogLikeTxService;

    @InjectMocks
    private BlogServiceImpl blogService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(blogService, "baseMapper", blogMapper);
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
    @DisplayName("BLOG-01: 作者修改笔记仅更新白名单字段，不篡改 userId/liked/comments")
    void updateBlog_byOwner_updatesAllowedFieldsOnly() {
        when(blogMapper.selectById(5L)).thenReturn(new Blog().setId(5L).setUserId(101L));
        when(blogMapper.updateById(any(Blog.class))).thenReturn(1);

        Blog req = new Blog()
                .setId(5L)
                .setTitle("新标题")
                .setContent("新正文")
                .setImages("/a.jpg")
                .setShopId(2L)
                .setUserId(999L)
                .setLiked(9999)
                .setComments(888);

        Result result = blogService.updateBlog(req);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        ArgumentCaptor<Blog> captor = ArgumentCaptor.forClass(Blog.class);
        verify(blogMapper).updateById(captor.capture());
        Blog updated = captor.getValue();
        assertEquals(5L, updated.getId());
        assertEquals("新标题", updated.getTitle());
        assertEquals("新正文", updated.getContent());
        assertEquals("/a.jpg", updated.getImages());
        assertEquals(2L, updated.getShopId());
        assertNull(updated.getUserId());
        assertNull(updated.getLiked());
        assertNull(updated.getComments());
    }

    @Test
    @DisplayName("BLOG-02: 非作者修改笔记返回失败且不更新 DB")
    void updateBlog_byNonOwner_returnsFail() {
        saveCurrentUser(102L);
        when(blogMapper.selectById(5L)).thenReturn(new Blog().setId(5L).setUserId(101L));

        Result result = blogService.updateBlog(new Blog().setId(5L).setTitle("篡改"));

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        verify(blogMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("BLOG-03: 缺少 id 或笔记不存在时修改返回失败")
    void updateBlog_missingIdOrNotFound_returnsFail() {
        Result missingIdRes = blogService.updateBlog(new Blog().setTitle("无id"));
        assertFalse(Boolean.TRUE.equals(missingIdRes.getSuccess()));

        when(blogMapper.selectById(9999L)).thenReturn(null);
        Result notFoundRes = blogService.updateBlog(new Blog().setId(9999L).setTitle("不存在"));
        assertFalse(Boolean.TRUE.equals(notFoundRes.getSuccess()));

        verify(blogMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("BLOG-04: 作者删除笔记调用级联删除，清理 tb_blog、tb_blog_comments 与 Redis 点赞集合，不扫 feed:*")
    @SuppressWarnings("unchecked")
    void deleteBlog_byOwner_invokesCascadeAndCleansCommentsAndLikedZset() {
        when(blogMapper.selectById(5L)).thenReturn(new Blog().setId(5L).setUserId(101L));
        when(blogMapper.deleteById(5L)).thenReturn(1);
        when(blogCommentsMapper.delete(any(QueryWrapper.class))).thenReturn(3);

        Result result = blogService.deleteBlog(5L);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        verify(blogMapper).deleteById(5L);
        verify(blogCommentsMapper).delete(any(QueryWrapper.class));
        verify(stringRedisTemplate).delete("blog:liked:5");
        verifyNoMoreInteractions(stringRedisTemplate);
        verifyNoInteractions(followService);
    }

    @Test
    @DisplayName("BLOG-05: 非作者删除笔记返回失败，DB 与 Redis 无任何删除")
    void deleteBlog_byNonOwner_returnsFail() {
        saveCurrentUser(102L);
        when(blogMapper.selectById(5L)).thenReturn(new Blog().setId(5L).setUserId(101L));

        Result result = blogService.deleteBlog(5L);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        verify(blogMapper, never()).deleteById(any());
        verifyNoInteractions(blogCommentsMapper, stringRedisTemplate);
    }

    @Test
    @DisplayName("BLOG-06: 删除不存在的笔记返回失败")
    void deleteBlog_notFound_returnsFail() {
        when(blogMapper.selectById(9999L)).thenReturn(null);

        Result result = blogService.deleteBlog(9999L);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        verify(blogMapper, never()).deleteById(any());
    }

    @Test
    @DisplayName("BLOG-07: 关注流中部分笔记已被删除时跳过缺失项并保持游标正确")
    @SuppressWarnings("unchecked")
    void queryBlogOfFollow_partialDeletedIdsInFeed_skipsMissingAndPreservesCursor() {
        Set<ZSetOperations.TypedTuple<String>> tuples = new LinkedHashSet<>();
        tuples.add(new DefaultTypedTuple<>("5", 200.0));
        tuples.add(new DefaultTypedTuple<>("6", 100.0));

        when(stringRedisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.reverseRangeByScoreWithScores("feed:101", 0, 999L, 0, 2)).thenReturn(tuples);

        Blog blog6 = new Blog().setId(6L).setUserId(202L).setTitle("仍存在");
        when(blogMapper.selectList(any(QueryWrapper.class))).thenReturn(Collections.singletonList(blog6));
        when(userService.getById(202L)).thenReturn(new User().setId(202L).setNickName("博主").setIcon("/u.png"));
        when(zSetOperations.score("blog:liked:6", "101")).thenReturn(null);

        Result result = blogService.queryBlogOfFollow(999L, 0);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        ScrollResult scrollResult = (ScrollResult) result.getData();
        assertEquals(1, scrollResult.getList().size());
        assertEquals(6L, ((Blog) scrollResult.getList().get(0)).getId());
        assertEquals(100L, scrollResult.getMinTime());
        assertEquals(1, scrollResult.getOffset());
    }

    @Test
    @DisplayName("BLOG-08: 关注流当前页笔记全部被删除时返回空列表且游标前移避免死循环")
    @SuppressWarnings("unchecked")
    void queryBlogOfFollow_allIdsInPageDeleted_returnsEmptyListWithAdvancedCursor() {
        Set<ZSetOperations.TypedTuple<String>> tuples = new LinkedHashSet<>();
        tuples.add(new DefaultTypedTuple<>("5", 200.0));
        tuples.add(new DefaultTypedTuple<>("6", 100.0));

        when(stringRedisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.reverseRangeByScoreWithScores("feed:101", 0, 999L, 0, 2)).thenReturn(tuples);
        when(blogMapper.selectList(any(QueryWrapper.class))).thenReturn(Collections.emptyList());

        Result result = assertDoesNotThrow(() -> blogService.queryBlogOfFollow(999L, 0));

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        ScrollResult scrollResult = (ScrollResult) result.getData();
        assertNotNull(scrollResult.getList());
        assertTrue(scrollResult.getList().isEmpty());
        assertEquals(100L, scrollResult.getMinTime());
        assertEquals(1, scrollResult.getOffset());
    }

    @Test
    @DisplayName("BLOG-09: 发笔记缺少关联商户或标题/正文/图片空白时返回失败，不触发写库 500")
    void saveBlog_missingRequiredFields_returnsFailWithoutInsert() {
        Result noShop = blogService.saveBlog(new Blog().setTitle("标题").setContent("正文").setImages("/a.jpg"));
        assertFalse(Boolean.TRUE.equals(noShop.getSuccess()));
        assertEquals("请选择关联商户", noShop.getErrorMsg());

        Result noTitle = blogService.saveBlog(new Blog().setShopId(1L).setTitle("  ").setContent("正文").setImages("/a.jpg"));
        assertFalse(Boolean.TRUE.equals(noTitle.getSuccess()));
        assertEquals("笔记标题不能为空", noTitle.getErrorMsg());

        Result noContent = blogService.saveBlog(new Blog().setShopId(1L).setTitle("标题").setContent("").setImages("/a.jpg"));
        assertFalse(Boolean.TRUE.equals(noContent.getSuccess()));
        assertEquals("笔记正文不能为空", noContent.getErrorMsg());

        Result noImages = blogService.saveBlog(new Blog().setShopId(1L).setTitle("标题").setContent("正文").setImages(" "));
        assertFalse(Boolean.TRUE.equals(noImages.getSuccess()));
        assertEquals("请至少上传一张照片", noImages.getErrorMsg());

        verify(blogMapper, never()).insert(any());
    }

    @Test
    @DisplayName("BLOG-10: 新增笔记服务端强制初始化 liked=0 和 comments=0，避免前端显示空白")
    void saveBlog_initializesLikedAndCommentsToZero() {
        when(blogMapper.insert(any(Blog.class))).thenAnswer(inv -> {
            ((Blog) inv.getArgument(0)).setId(88L);
            return 1;
        });
        @SuppressWarnings("unchecked")
        com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper<com.hmdp.entity.Follow> chain =
                mock(com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper.class);
        when(followService.query()).thenReturn(chain);
        when(chain.eq("follow_user_id", 101L)).thenReturn(chain);
        when(chain.list()).thenReturn(Collections.emptyList());

        Blog req = new Blog()
                .setShopId(1L)
                .setTitle("  探店标题  ")
                .setContent("  正文内容  ")
                .setImages("/imgs/blogs/a.jpg")
                .setLiked(999)
                .setComments(null);

        Result result = blogService.saveBlog(req);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        assertEquals(88L, result.getData());
        ArgumentCaptor<Blog> captor = ArgumentCaptor.forClass(Blog.class);
        verify(blogMapper).insert(captor.capture());
        assertEquals(0, captor.getValue().getLiked());
        assertEquals(0, captor.getValue().getComments());
        assertEquals("探店标题", captor.getValue().getTitle());
    }

    @Test
    @DisplayName("BLOG-11: likeBlog 获锁成功委托 BlogLikeTxService 并解锁；获锁失败直接拒绝且不误解锁")
    void likeBlog_acquiresRedissonLockAndDelegatesToTxService() {
        when(redissonClient.getLock("lock:blog:like:5:101")).thenReturn(rLock);
        when(rLock.tryLock()).thenReturn(true);
        when(blogLikeTxService.toggleLike(5L, 101L)).thenReturn(Result.ok());

        Result okRes = blogService.likeBlog(5L);
        assertTrue(Boolean.TRUE.equals(okRes.getSuccess()));
        verify(blogLikeTxService).toggleLike(5L, 101L);
        verify(rLock, times(1)).unlock();

        // 获锁失败：返回频繁提示，不调用事务服务，绝不误解锁
        reset(rLock, blogLikeTxService);
        when(rLock.tryLock()).thenReturn(false);

        Result busyRes = blogService.likeBlog(5L);
        assertFalse(Boolean.TRUE.equals(busyRes.getSuccess()));
        assertEquals("操作过于频繁，请稍后重试", busyRes.getErrorMsg());
        verifyNoInteractions(blogLikeTxService);
        verify(rLock, never()).unlock();
    }

    @Test
    @DisplayName("BLOG-12: updateBlog 拒绝将标题/正文/图片改为空串，允许传 null 做部分字段更新")
    void updateBlog_blankFieldsRejectedAndNullPartialUpdateAllowed() {
        when(blogMapper.selectById(5L)).thenReturn(new Blog().setId(5L).setUserId(101L));

        Result blankTitle = blogService.updateBlog(new Blog().setId(5L).setTitle("   "));
        assertFalse(Boolean.TRUE.equals(blankTitle.getSuccess()));
        assertEquals("笔记标题不能为空", blankTitle.getErrorMsg());

        Result blankContent = blogService.updateBlog(new Blog().setId(5L).setContent(""));
        assertFalse(Boolean.TRUE.equals(blankContent.getSuccess()));
        assertEquals("笔记正文不能为空", blankContent.getErrorMsg());

        Result blankImages = blogService.updateBlog(new Blog().setId(5L).setImages("  "));
        assertFalse(Boolean.TRUE.equals(blankImages.getSuccess()));
        assertEquals("请至少上传一张照片", blankImages.getErrorMsg());
        verify(blogMapper, never()).updateById(any());

        // 仅更新正文（title/images 为 null 表示不修改）允许通过
        when(blogMapper.updateById(any(Blog.class))).thenReturn(1);
        Result partialRes = blogService.updateBlog(new Blog().setId(5L).setContent("  仅改正文  "));
        assertTrue(Boolean.TRUE.equals(partialRes.getSuccess()));
        ArgumentCaptor<Blog> captor = ArgumentCaptor.forClass(Blog.class);
        verify(blogMapper).updateById(captor.capture());
        assertNull(captor.getValue().getTitle());
        assertEquals("仅改正文", captor.getValue().getContent());
    }
}
