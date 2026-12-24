package com.hmdp.service.impl;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisData;
import com.hmdp.utils.SystemConstants;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private CacheClient cacheClient;
    @Override
    public Result queryById(Long id) {
        /**
         * 未封装类
         *
        缓存穿透
        //Shop shop = queryWithPassThrough(id);

        //缓存击穿,互斥锁
        /**Shop shop = queryWithMutex(id);
        if (shop == null){
            return Result.fail("店铺不存在");
        }


        //缓存击穿,逻辑过期
        //Shop shop = queryWithLogicExpire(id);

        //返回
        return Result.ok(shop);
        */
        // 解决缓存穿透
        Shop shop = cacheClient
                .queryWithPassThrough(CACHE_SHOP_KEY, id, Shop.class, this::getById, CACHE_SHOP_TTL, TimeUnit.MINUTES);

        // 互斥锁解决缓存击穿
        // Shop shop = cacheClient
        //         .queryWithMutex(CACHE_SHOP_KEY, id, Shop.class, this::getById, CACHE_SHOP_TTL, TimeUnit.MINUTES);

        // 逻辑过期解决缓存击穿
        // Shop shop = cacheClient
        //         .queryWithLogicalExpire(CACHE_SHOP_KEY, id, Shop.class, this::getById, 20L, TimeUnit.SECONDS);

        if (shop == null) {
            return Result.fail("店铺不存在！");
        }
        // 7.返回
        return Result.ok(shop);
    }
    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);
    private Shop queryWithLogicExpire(Long id){
        String key = CACHE_SHOP_KEY + id;
        //1.从Redis查询商铺信息
        String shopJson = stringRedisTemplate.opsForValue().get(key);
        //2.判断商铺是否存在
        if(StrUtil.isBlank(shopJson)){
            //3.不存在
            return null;
        }
        //4.命中，看是否过期
        RedisData redisData = JSONUtil.toBean(shopJson, RedisData.class);
        Shop shop = JSONUtil.toBean((JSONObject) redisData.getData(), Shop.class);
        LocalDateTime expireTime = redisData.getExpireTime();
        //5.未过期，返回商铺信息
        if(expireTime.isAfter(LocalDateTime.now())){
            return shop;
        }
        //6.过期，需要缓存重建
        //6.1获取互斥锁
        String lockKey = LOCK_SHOP_KEY + id;
        boolean isLocked = trylock(lockKey);
        // 6.2.判断是否获取锁成功
        if (isLocked){
            CACHE_REBUILD_EXECUTOR.submit( ()->{

                try{
                    //重建缓存
                    this.saveShop2Redis(id,20L);
                }catch (Exception e){
                    throw new RuntimeException(e);
                }finally {
                    unlock(lockKey);
                }
            });
        }
        return shop;
    }
    public void saveShop2Redis(Long id, Long expireSeconds) throws InterruptedException {
        //1.获取店铺信息
        Shop shop = getById(id);
        Thread.sleep(200);
        //2.写入逻辑过期时间
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(expireSeconds));
        //3.写入Redis
        stringRedisTemplate.opsForValue().set(CACHE_SHOP_KEY + id, JSONUtil.toJsonStr(redisData));
    }
    private Shop queryWithMutex(Long id){
        String key = CACHE_SHOP_KEY + id;
        //1.从Redis查询商铺信息
        String shopJson = stringRedisTemplate.opsForValue().get(key);
        //2.判断商铺是否存在
        if(StrUtil.isNotBlank(shopJson)){
            //3.存在，返回商铺信息
            return JSONUtil.toBean(shopJson, Shop.class);

        }
        //查询为空字符串，返回失败结果
        if (shopJson != null){
            return null;
        }
        //4.缓存重构
        //4.1获取互斥锁
        String lockKey = LOCK_SHOP_KEY + id;
        Shop shop = null;
        try {
            boolean isLocked = trylock(lockKey);
            if(!isLocked){
                //4.2获取锁失败
                Thread.sleep(50);
                return queryWithMutex(id);
            }
            //4.3获取锁成功
            //double check
            String shopJson2 = stringRedisTemplate.opsForValue().get(key);
            if(StrUtil.isNotBlank(shopJson2)){
                return JSONUtil.toBean(shopJson2, Shop.class);
            }
            //4.4查询数据库
            shop = getById(id);

            //5.数据库不存在
            if(shop == null){
                stringRedisTemplate.opsForValue().set(key, "", CACHE_NULL_TTL, TimeUnit.MINUTES);
                return null;
            }
            //6.存在，写入redis
            stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(shop), CACHE_SHOP_TTL, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            //7.释放锁
            unlock(lockKey);
        }
        //8.返回
        return shop;
    }
    private Shop queryWithPassThrough(Long id){
        String key = CACHE_SHOP_KEY + id;
        //1.从Redis查询商铺信息
        String shopJson = stringRedisTemplate.opsForValue().get(key);
        //2.判断商铺是否存在
        if(StrUtil.isNotBlank(shopJson)){
            //3.存在，返回商铺信息
            return JSONUtil.toBean(shopJson, Shop.class);

        }
        //查询为空字符串，返回失败结果
        if (shopJson != null){
            return null;
        }
        //4.redis不存在，查询数据库
        Shop shop = getById(id);
        //5.数据库不存在
        if(shop == null){
            stringRedisTemplate.opsForValue().set(key, "", CACHE_NULL_TTL, TimeUnit.MINUTES);
            return null;
        }
        //6.存在，写入redis
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(shop), CACHE_SHOP_TTL, TimeUnit.MINUTES);
        return shop;
    }
    private boolean trylock(String key){
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", 10, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }
    private void unlock(String key){
        stringRedisTemplate.delete(key);
    }
    @Override
    @Transactional
    public Result update(Shop shop) {
        Long id = shop.getId();
        if (id == null){
            return Result.fail("店铺id不能为空");
        }
        //1.更新数据库
        updateById(shop);
        //2.删除redis
        stringRedisTemplate.delete(CACHE_SHOP_KEY + id);
        return Result.ok();
    }

    /**
     * 根据商铺类型分页查询商铺，按白名单支持 comments（人气）/ score（评分）降序排序，其余退化为默认 id 升序
     */
    @Override
    public Result queryShopByType(Integer typeId, Integer current, String sortBy) {
        if (typeId == null) {
            return Result.fail("商铺类型不能为空");
        }
        int pageNo = (current == null || current < 1) ? 1 : current;
        QueryWrapper<Shop> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("type_id", typeId);
        if ("comments".equals(sortBy)) {
            queryWrapper.orderByDesc("comments").orderByAsc("id");
        } else if ("score".equals(sortBy)) {
            queryWrapper.orderByDesc("score").orderByAsc("id");
        } else {
            queryWrapper.orderByAsc("id");
        }
        Page<Shop> page = baseMapper.selectPage(new Page<>(pageNo, SystemConstants.DEFAULT_PAGE_SIZE), queryWrapper);
        return Result.ok(page.getRecords());
    }
}
