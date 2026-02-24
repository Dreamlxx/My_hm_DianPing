package com.hmdp.utils;


import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

@Component
public class RedisIdUtil {

    private static final long beginTime=1771286400L;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    public Long nextId(String keyPrefix) {
        /*生成当前时间戳(当下时间戳减去开始时间戳)
         *生成序列号
         * 拼接并返回
         */
        LocalDateTime now = LocalDateTime.now();
        long nowTime = now.toEpochSecond(ZoneOffset.UTC);
        long time = nowTime - beginTime;


        //获取当前日期，精确到天，并以此作为自增长的key
        String date = now.format(DateTimeFormatter.ofPattern("yyyy:MM:dd"));//用冒号分开，在redis中会分级缓存
        Long idKey = stringRedisTemplate.opsForValue().increment("icr:" + keyPrefix + ":" + date);


        //拼接并返回
        /**
         * 现在时间戳要在高位，序列号在低位。使用位运算
         */
        return  time<<32|idKey;
    }


    public static void main(String[] args) {
        //生成现在的时间戳
        LocalDateTime localDateTime = LocalDateTime.of(
                2026, 2, 17, 0, 0, 0
        );
        long secondTime = localDateTime.toEpochSecond(ZoneOffset.UTC);
        System.out.println("second="+ secondTime);
    }
}
