package com.hmdp.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.impl.ShopServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ShopServiceImpl 分类商铺排序查询单元测试")
class ShopQueryServiceTest {

    @Mock
    private ShopMapper shopMapper;

    @InjectMocks
    private ShopServiceImpl shopService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(shopService, "baseMapper", shopMapper);
    }

    @SuppressWarnings("unchecked")
    private String captureSortSql(String sortBy) {
        Page<Shop> page = new Page<>(1, 5);
        page.setRecords(Collections.singletonList(new Shop().setId(1L).setName("测试店")));
        when(shopMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(page);

        Result res = shopService.queryShopByType(1, 1, sortBy);
        assertTrue(Boolean.TRUE.equals(res.getSuccess()));

        ArgumentCaptor<QueryWrapper<Shop>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(shopMapper, atLeastOnce()).selectPage(any(Page.class), captor.capture());
        return captor.getValue().getSqlSegment();
    }

    @Test
    @DisplayName("默认或空 sortBy 按 id 升序分页")
    void queryShopByType_defaultSortBy_ordersByIdAsc() {
        String sql = captureSortSql("");
        assertTrue(sql.contains("ORDER BY id ASC"), "实际 SQL: " + sql);
    }

    @Test
    @DisplayName("sortBy=comments 按 comments 降序、id 升序排列")
    void queryShopByType_sortByComments_ordersByCommentsDesc() {
        String sql = captureSortSql("comments");
        assertTrue(sql.contains("ORDER BY comments DESC,id ASC"), "实际 SQL: " + sql);
    }

    @Test
    @DisplayName("sortBy=score 按 score 降序、id 升序排列")
    void queryShopByType_sortByScore_ordersByScoreDesc() {
        String sql = captureSortSql("score");
        assertTrue(sql.contains("ORDER BY score DESC,id ASC"), "实际 SQL: " + sql);
    }

    @Test
    @DisplayName("非法或含 SQL 注入的 sortBy 被白名单拦截至默认排序")
    void queryShopByType_illegalSortBy_fallsBackToDefaultWithoutInjection() {
        String sql = captureSortSql("score DESC; DROP TABLE tb_shop--");
        assertTrue(sql.contains("ORDER BY id ASC"), "实际 SQL: " + sql);
        assertFalse(sql.toUpperCase().contains("DROP"));
    }
}
