package com.hmdp.config;

import com.hmdp.utils.LoginInterCeptor;
import com.hmdp.utils.RefreshInterCeptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class MVCconfig implements WebMvcConfigurer {
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new LoginInterCeptor())
                .excludePathPatterns(//排除路径
                        "/user/code",
                        "/shop-type/**",
                        "/voucher/**",
                        "/upload/**",
                        "/user/login",
                        "/blog/hot",
                        "/shop/**"
                )
                        .order(1);
        registry.addInterceptor(new RefreshInterCeptor(stringRedisTemplate))
                .addPathPatterns("/**")
                .order(0);
    }
}
