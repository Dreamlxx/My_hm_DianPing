package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.RandomUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RegexUtils;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import javax.servlet.http.HttpSession;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;
import static com.hmdp.utils.SystemConstants.USER_NICK_NAME_PREFIX;
@Service
@Slf4j
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;


    /**
     * 验证码
     * @param phone
     * @param session
     * @return
     */
    @Override
    public Result sendCode(String phone, HttpSession session) {
        //1.检验手机号是否合规
        if (RegexUtils.isPhoneInvalid(phone)){
            //2.如果不符合，返回错误信息
            return Result.fail("手机号输入有点问题");
        }
        //3.手机号存在，生成验证码(hutool包)
        String code = RandomUtil.randomNumbers(6);
//        //4.保存验证码到seesion
//        session.setAttribute("code",code);


        //4.保存验证码保存redis中,并设置有效期,set key value ex 120.
        stringRedisTemplate.opsForValue().set(LOGIN_CODE_KEY+phone,code, LOGIN_CODE_TTL,TimeUnit.MINUTES);
        //5.发送验证码(模拟)
        log.debug("发送短信验证码成功：{}",code);
        //6.返回ok
        return Result.ok();
    }


    /**
     * 登录
     * @param loginForm
     * @param session
     * @return
     */
    /**
     *使用redis改造
     */
    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        //1.判断手机号是否合规
        String phone = loginForm.getPhone();
        if (RegexUtils.isPhoneInvalid(phone)){
            return Result.fail("手机号格式错误");
        }
        //2.判断验证码是否合规
        String code = loginForm.getCode();
        String trueCode =stringRedisTemplate.opsForValue().get(LOGIN_CODE_KEY+phone);
            //3.验证码不一致，报错
        if (RegexUtils.isCodeInvalid(code)){
            return Result.fail("验证码格式错误");
        }
        else if (!trueCode.equals(code))
        /**
         * 这里用equals就正常，匹配的是内容
         * 用！=就不正常，会报错，因为匹配的是地址
         */
        {
            return Result.fail("验证码输入错误");
        }
            //4.验证码一致，去数据库查询用户
                /**
                *   使用mybatisPlus
                */
        User user = query().eq("phone", phone).one();

        //5.若数据库不存在这个用户
        if (user==null){
            //6.创建用户
            user= createUserWithPhone(phone);
        }

//        //7.保存用户到session
//        session.setAttribute("user", BeanUtil.copyProperties(user, UserDTO.class));

        /*
         * 7.保存用户到Redis中
         */
                //7.1 生成token作为登录令牌
                String token = UUID.randomUUID().toString(false);//不带中划线
                //7.2 将USER对象转化为hashMap存储
                UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);
                Map<String, Object> stringObjectMap = BeanUtil.beanToMap(userDTO,new HashMap<>(), CopyOptions.create()
                        .setIgnoreNullValue(true)
                        .setFieldValueEditor((fieldName,fieldValue)->fieldValue.toString()));
                String trueToken =LOGIN_USER_KEY+token;
                stringRedisTemplate.opsForHash().putAll(trueToken,stringObjectMap);
                //7.3设置有效期
                stringRedisTemplate.expire(trueToken,CACHE_SHOP_TTL,TimeUnit.MINUTES);
                return Result.ok(token);
    }


    private  User createUserWithPhone(String phone) {
        User user=new User();
            user.setPhone(phone);
            user.setNickName(USER_NICK_NAME_PREFIX+RandomUtil.randomString(10));
            user.setCreateTime(LocalDateTime.now());
            user.setPassword("123456");

            //mybatisPlus，没毛
            save(user);
            return user;
    }
}
