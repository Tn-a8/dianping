package com.hmdp.service;

import com.hmdp.controller.BlogCommentsController;
import com.hmdp.controller.BlogController;
import com.hmdp.controller.UserController;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.impl.UserServiceImpl;
import com.hmdp.utils.LoginInterceptor;
import com.hmdp.utils.RefreshTokenInterceptor;
import com.hmdp.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("用户登出与登录拦截单元测试")
class UserLogoutServiceTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private HashOperations<String, Object, Object> hashOperations;

    @Mock
    private UserMapper userMapper;

    @Mock
    private IUserService mockUserService;

    @Mock
    private IBlogCommentsService mockBlogCommentsService;

    @Mock
    private IBlogService mockBlogService;

    @InjectMocks
    private UserServiceImpl userService;

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    @Test
    @DisplayName("USER-01: 携带有效 token 登出时删除 Redis key 并清理 UserHolder")
    void logout_validToken_deletesRedisAndRemovesHolder() {
        UserDTO user = new UserDTO();
        user.setId(101L);
        user.setNickName("测试用户");
        UserHolder.saveUser(user);

        Result result = userService.logout("userTok");

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        verify(stringRedisTemplate).delete("login:token:userTok");
        assertNull(UserHolder.getUser());
    }

    @Test
    @DisplayName("USER-02: 未携带 token 访问登出、评论及笔记写接口均被 LoginInterceptor 拦截返回 401 且无响应体")
    void logout_withoutToken_blockedByLoginInterceptor401() throws Exception {
        UserController userController = new UserController();
        ReflectionTestUtils.setField(userController, "userService", mockUserService);
        BlogCommentsController commentsController = new BlogCommentsController();
        ReflectionTestUtils.setField(commentsController, "blogCommentsService", mockBlogCommentsService);
        BlogController blogController = new BlogController();
        ReflectionTestUtils.setField(blogController, "blogService", mockBlogService);

        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(userController, commentsController, blogController)
                .addInterceptors(new RefreshTokenInterceptor(stringRedisTemplate), new LoginInterceptor())
                .build();

        mockMvc.perform(post("/user/logout"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));

        mockMvc.perform(get("/blog-comments/1").param("current", "1"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));

        mockMvc.perform(delete("/blog/5"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));

        verifyNoInteractions(mockUserService, mockBlogCommentsService, mockBlogService);
    }

    @Test
    @DisplayName("USER-03: 短信验证码登录成功后立即删除 Redis 验证码，防止 2 分钟内重复使用")
    void login_success_deletesVerificationCodeFromRedis() {
        ReflectionTestUtils.setField(userService, "baseMapper", userMapper);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(stringRedisTemplate.opsForHash()).thenReturn(hashOperations);
        when(valueOperations.get("login:code:13800138000")).thenReturn("123456");

        User existingUser = new User().setId(101L).setPhone("13800138000").setNickName("tester").setIcon("/a.png");
        when(userMapper.selectOne(any())).thenReturn(existingUser);

        LoginFormDTO form = new LoginFormDTO();
        form.setPhone("13800138000");
        form.setCode("123456");

        Result res = userService.login(form, null);

        assertTrue(Boolean.TRUE.equals(res.getSuccess()));
        assertNotNull(res.getData());
        verify(hashOperations).putAll(startsWith("login:token:"), anyMap());
        verify(stringRedisTemplate).expire(startsWith("login:token:"), eq(36000L), eq(TimeUnit.MINUTES));
        verify(stringRedisTemplate).delete("login:code:13800138000");
    }
}
