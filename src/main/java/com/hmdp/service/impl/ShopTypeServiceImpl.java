package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.collection.ListUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.ShopType;
import com.hmdp.mapper.ShopTypeMapper;
import com.hmdp.service.IShopTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.*;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Override
    public Result queryShopType() {

        String shopTypeKey = CACHE_SHOP_TYPE_KEY;
        //1.查询redis所有店铺类型
        String shopTypes = stringRedisTemplate.opsForValue().get(shopTypeKey);
        //2.存在
        if(shopTypes != null && !shopTypes.isEmpty()){
            List<ShopType> shopTypesList = JSONUtil.toList(shopTypes, ShopType.class);
            return Result.ok(shopTypesList);
        }
        //3.不存在，查询数据库
        List<ShopType> shopTypeList = query().orderByAsc("sort").list();
        //4.判断是否存在
        if(shopTypeList != null && !shopTypeList.isEmpty()){
            //5.存在
            stringRedisTemplate.opsForValue().set(shopTypeKey, JSONUtil.toJsonStr(shopTypeList), CACHE_SHOP_TYPE_TTL, TimeUnit.MINUTES);
            return Result.ok(shopTypeList);
        }
        return Result.fail("店铺类型未设置");
    }
}
