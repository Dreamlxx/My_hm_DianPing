package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisData;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
        //调用缓存穿透方法
        Shop shop= cacheClient.queryWithPassThrough(RedisConstants.CACHE_SHOP_KEY, id,
                Shop.class, this::getById, RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);

//        //互斥锁解决缓存击穿
//        Shop shop = queryWithMutex(id);

        return Result.ok(shop);
    }


    /**
     * 缓存击穿方法,利用互斥锁
     */
    public Shop queryWithMutex(Long id)  {
        //1.从Redis查询店铺数据
        String shop = stringRedisTemplate.opsForValue().get("cache:shop" + id);
        //2.判断是否存在
        if (StrUtil.isNotBlank(shop)) {
            //3.如果存在，则返回
            return JSONUtil.toBean(shop, Shop.class);
        }
        //判断查询Redis命中的是否为空值
        if (shop != null) {
            return null;
        }
        //4.实现缓存重建
            /*
                    1.获取互斥锁，这里的key是自己拼接，利用前缀加以区分
                    2.判断是否获取成功

             */
        Shop shop1=null;
        try {
            boolean lock = tryLock("lock:shop:" + id);
            if(!lock){
                Thread.sleep(50);
                //递归
                return queryWithMutex(id);
            }
            //获取锁成功，查询数据库
            shop1 = getById(id);
            if (shop1==null){
                //如果不存在，将空值写入Redis
                stringRedisTemplate.opsForValue().set("cache:shop" + id,"",RedisConstants.CACHE_NULL_TTL,TimeUnit.MINUTES);
                //返回错误信息
                return null;
            }
            //存在，直接存入Redis
            stringRedisTemplate.opsForValue().set("cache:shop" + id,JSONUtil.toJsonStr(shop1),RedisConstants.CACHE_SHOP_TTL,TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            //释放锁
            deLock("lock:shop:" + id);
        }
        return shop1;
    }



    //创建线程池
    private static final ExecutorService CACHE_REBUILD_EXECUTOR= Executors.newFixedThreadPool(10);

    /**
     * 利用逻辑时间外键解决缓存击穿
     */
    public Shop queryWithLogic(Long id){
        //1.从Redis查询店铺数据
        String JsonShop = stringRedisTemplate.opsForValue().get("cache:shop" + id);
        //2.判断是否存在
        if (StrUtil.isBlank(JsonShop)){
            //3.1如果不存在，则返回
            return null;
        }

            /*
                3.2 命中需要把JSON反序列为对象
                3.3 查询逻辑外键是否过期
                        3.4.1 未过期，返回店铺信息
                        3.4.2 过期了需要缓存重建 {
                            缓存重建{
                                获取互斥锁，判断锁是否获取成功。失败返回过期的店铺信息，
                                成功则开启独立线程，执行缓存重建的过程
                            }
                        }
            */

        RedisData redisData = JSONUtil.toBean(JsonShop, RedisData.class);
        Shop shop = JSONUtil.toBean((JSONObject) redisData.getData(), Shop.class);
        LocalDateTime expireTime = redisData.getExpireTime();
            if (expireTime.isAfter(LocalDateTime.now())){
                return shop;
            }
            //过期了，开始缓存重建
        String lockKey="lock:shop:"+id;
        boolean isLock = tryLock(lockKey);
        if (isLock){
            //成功，开启独立线程，利用线程池
            CACHE_REBUILD_EXECUTOR.submit(()->{
                try {
                    //重建缓存
                    this.saveShopToRedis(id,20L);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    //释放锁
                    deLock(lockKey);
                }
            });
        }
        return shop;
    }





    /**
     * 缓存穿透方法
     */

    public Shop queryWithPassThrough1(Long id){
        //1.从Redis查询店铺数据
        String shop = stringRedisTemplate.opsForValue().get("cache:shop" + id);
        //2.判断是否存在
        if (StrUtil.isNotBlank(shop)){
            //3.如果存在，则返回
            return JSONUtil.toBean(shop, Shop.class);
        }
        //判断查询Redis命中的是否为空值
        if (shop!=null){
            return null;
        }

        /*
        4.如果不存在，查询数据库
            5.数据库存在，调用并存入redis
            6.数据库不存在，返回错误
         */
        Shop shop1 = getById(id);
        if (shop1!=null){
            stringRedisTemplate.opsForValue().set("cache:shop" + id, JSONUtil.toJsonStr(shop1),30L, TimeUnit.MINUTES);
        } else{
            //将空值传入Redis中
            stringRedisTemplate.opsForValue().set("cache:shop"+id,"",2L,TimeUnit.MINUTES);
            return null;
        }
        return shop1;
    }






    /**
     * 获取锁
     */
    public boolean tryLock(String key){
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", 10, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }

    /**
     * 删除锁
     */
    public void deLock(String key){
        stringRedisTemplate.delete(key);
    }


    /**
     * 缓存店铺到Redis,缓存预热
     */
    public void saveShopToRedis(Long id,Long Time){
        //根据id查询到shop
        Shop shop = getById(id);
        //将shop存入RedisData,并设置逻辑过期时间
        RedisData  redisData=new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(Time));
        //存入Redis
        stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY+id, JSONUtil.toJsonStr(redisData));
    }



    @Override
    @Transactional//统一事务回滚,原子性
    public Result updateByShop(Shop shop) {
        boolean updateById = updateById(shop);
        Long id = shop.getId();
        if (id==null){
            return Result.fail("id is null");
        }
        stringRedisTemplate.delete("cache:shop" + id);
        return Result.ok();
    }
}
