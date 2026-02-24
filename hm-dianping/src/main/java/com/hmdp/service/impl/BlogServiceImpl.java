package com.hmdp.service.impl;

import com.hmdp.dto.Result;
import com.hmdp.entity.Blog;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IUserService;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import javax.annotation.Resource;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class BlogServiceImpl extends ServiceImpl<BlogMapper, Blog> implements IBlogService {

    @Resource
    private IUserService userService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result queryBlogById(Long id) {
        //查询blog
        Blog byId = getById(id);
        if (byId==null){
            return Result.fail("没有这个用户");
        }
        //查询blog有关的用户
        Long userId = byId.getUserId();
        User user = userService.getById(userId);
        byId.setName( user.getNickName());
        byId.setIcon( user.getIcon());
        return Result.ok(byId);
    }


    /**
     * 保证一个用户只能点一个赞赞
     * @param id
     * @return
     */
    @Override
    public Result likeBlog(Long id) {
        //获取登录用户
        Long userId = UserHolder.getUser().getId();
        //判断是否已经点赞
        String key ="blog:liked"+id;

        /// 获取放入的时间戳
        Double score = stringRedisTemplate.opsForZSet().score(key, userId.toString());
        if (score == null){
            /*
             * 如果未点赞，那则可以点赞
             *  点完赞之后（数据库点赞数据加1），存入redis，剥夺点赞资格
             */
            boolean update = update().setSql("liked=liked+1")
                    .eq("id", id)
                    .update();
            if (update) {
                stringRedisTemplate.opsForZSet().add(key, userId.toString(),System.currentTimeMillis());
            }

        }else{
            /*
            点过赞了，说明用户现在是要删除点赞，数据库数据减1，从redis移除出去
             */
            boolean updated = update().setSql("liked=liked-1").eq("id", id).update();
            if (updated)stringRedisTemplate.opsForZSet().remove(key,userId.toString());
        }
        return Result.ok();
    }
}
