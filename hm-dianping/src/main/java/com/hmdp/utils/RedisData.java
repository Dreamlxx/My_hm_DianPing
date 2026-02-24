package com.hmdp.utils;

import lombok.Data;

import java.time.LocalDateTime;


//组合优于继承
@Data
public class RedisData {
    //逻辑过期时间
    private LocalDateTime expireTime;
    //万能存储数据的对象
    private Object data;
}
