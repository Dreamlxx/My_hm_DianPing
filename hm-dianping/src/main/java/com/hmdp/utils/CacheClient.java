package com.hmdp.utils;


import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.entity.Shop;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * redis工具类
 */
@Component
@Slf4j
public class CacheClient {
    private StringRedisTemplate stringRedisTemplate;

    public  CacheClient(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public void set(String key, Object value,Long time, TimeUnit timeUnit) {
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(value), time, timeUnit);
    }
    public void setWithLogicExpire(String key, Object value, Long time, TimeUnit timeUnit) {
        //设置逻辑过期
        RedisData redisData = new RedisData();
        redisData.setData(value);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(timeUnit.toSeconds(time)));
        //写入redis
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(redisData));
    }





    /**
     * 缓存穿透方法
     */
    public <R,ID> R queryWithPassThrough(
            String keyPrefix, ID id, Class<R>type, Function<ID,R> dbFallBack,Long time, TimeUnit timeUnit
    ){
        String key = keyPrefix + id;
        //1.从Redis查询店铺数据
        String json = stringRedisTemplate.opsForValue().get(key);
        //2.判断是否存在
        if (StrUtil.isNotBlank(json)){
            //3.如果存在，则返回
            return JSONUtil.toBean(json, type);
        }
        //判断查询Redis命中的是否为空值
        if (json!=null){
            return null;
        }

        /*
        4.如果不存在，查询数据库
            5.数据库存在，调用并存入redis
            6.数据库不存在，返回错误
         */
        R r = dbFallBack.apply(id);
        if (r==null) {
            //将空值传入Redis中
            stringRedisTemplate.opsForValue().set(key, "", 2L, TimeUnit.MINUTES);
            return null;
        }
        //存在写入redis
        this.set(key, r, time, timeUnit);
        return r;
    }
}
