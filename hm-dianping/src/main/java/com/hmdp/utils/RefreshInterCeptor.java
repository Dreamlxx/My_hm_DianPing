package com.hmdp.utils;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.hmdp.dto.UserDTO;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.LOGIN_USER_KEY;



    public class RefreshInterCeptor implements HandlerInterceptor {

        private StringRedisTemplate stringRedisTemplate;

        public RefreshInterCeptor(StringRedisTemplate stringRedisTemplate) {
            this.stringRedisTemplate = stringRedisTemplate;
        }

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
            //1.获取到请求头token
            String token = request.getHeader("authorization");
            if (StrUtil.isBlank(token)){
                return true;
            }
            //2. 根据token获取redis中的用户
            String key=LOGIN_USER_KEY + token;
            Map<Object, Object> user = stringRedisTemplate.opsForHash().entries(key);
            //3.判断用户是否存在
            if (user.isEmpty()){
                return true;
            }
            //4.存在，将map对象转回至UserDTO
            UserDTO userDTO = BeanUtil.fillBeanWithMap(user, new UserDTO(), false);
            //5.将USERDTO放进线程池
            UserHolder.saveUser(userDTO);
            //6.刷新token有效期
            stringRedisTemplate.expire(key,RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
            //7.放行
            return true;
        }

        @Override
        public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, @Nullable Exception ex) throws Exception {
            UserHolder.removeUser();
        }
    }
