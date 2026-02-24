package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisIdUtil;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.aop.framework.AopContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Slf4j
@Service
    public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {
        //优惠卷
        @Resource
        private ISeckillVoucherService iSeckillVoucherService;
        @Resource
        private RedisIdUtil redisIdUtil;
        @Resource
        private StringRedisTemplate stringRedisTemplate;
        @Resource
        private RedissonClient redissonClient;


        /**
         * 基于lua脚本做的改造,实现秒杀方法
         * @param voucherId
         * @return
         */

        private static final DefaultRedisScript<Long> lua;
        static {
            lua=new DefaultRedisScript<>();
            lua.setLocation(new ClassPathResource("seckill.lua"));
            lua.setResultType(Long.class);
        }
        /// 创建阻塞队列
        private BlockingQueue<VoucherOrder> blockingQueue=new ArrayBlockingQueue<>(1024*1024);

        /// 创建线程池
        private static final ExecutorService SECKILL_ORDER_EXECUTOR= Executors.newSingleThreadExecutor();

        @PostConstruct
        private void init(){
            SECKILL_ORDER_EXECUTOR.submit(new VoucherOrederHandler());
        }

        /// 创建线程任务
        private class VoucherOrederHandler implements Runnable{

            @Override
            public void run() {
                while (true){
                    try {
                        //1.获取消息队列中的订单信息,并判断消息获取是否成功
                        List<MapRecord<String, Object, Object>> read = stringRedisTemplate.opsForStream().
                                read(
                                        Consumer.from("g1", "c1"),
                                        StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)),
                                        StreamOffset.create("stream.orders", ReadOffset.lastConsumed())
                                );
                        //2.判断消息是否成功获取
                            if (read == null || read.isEmpty()){
                                //获取失败，直接进行下一次循环
                                continue;
                            }
                            //3.解析消息中的订单信息
                        MapRecord<String, Object, Object> record = read.get(0);
                        Map<Object, Object> value = record.getValue();

                        VoucherOrder voucherOrder =
                                BeanUtil.fillBeanWithMap(value, new VoucherOrder(), true);

                        //4.创建订单
                            handelVoucherOrder(voucherOrder);

                            //5.确认订单,ACK确认
                        stringRedisTemplate.opsForStream()
                                .acknowledge("stream.orders","g1",record.getId());

                    } catch (Exception e) {
                        log.error(" 处理订单异常", e);
                        againList();
                    }
                }
            }
        }

    private void againList() {
        while (true){
            try {
                //1.获取pending-list中的订单信息,并判断消息获取是否成功
                List<MapRecord<String, Object, Object>> read = stringRedisTemplate.opsForStream().
                        read(
                                Consumer.from("g1", "c1"),
                                StreamReadOptions.empty().count(1),
                                StreamOffset.create("stream.orders", ReadOffset.from("0"))
                        );
                //2.判断消息是否成功获取
                if (read == null || read.isEmpty()){
                    //获取失败，说明pending-list中没有消息,结束循环
                    break;
                }
                //3.解析消息中的订单信息
                MapRecord<String, Object, Object> record = read.get(0);
                Map<Object, Object> value = record.getValue();

                VoucherOrder voucherOrder =
                        BeanUtil.fillBeanWithMap(value, new VoucherOrder(), true);

                //4.创建订单
                handelVoucherOrder(voucherOrder);

                //5.确认订单,ACK确认
                stringRedisTemplate.opsForStream()
                        .acknowledge("stream.orders","g1",record.getId());

            } catch (Exception e) {
                log.error(" 处理订单异常", e);
            }
        }
    }

    private void handelVoucherOrder(VoucherOrder voucherOrder) {
        Long userId = voucherOrder.getId();
        Long voucherId = voucherOrder.getVoucherId();
        //创建锁对象
            RLock simpleRedisLock = redissonClient.getLock("lock:order:" + userId);
            //获取锁
            boolean lock = simpleRedisLock.tryLock();
                if (!lock){
                    //获取锁失败,返回错误或者重试
                    return;
                }

            try{
            //获取代理对象(事务)
///IVoucherOrderService object = (IVoucherOrderService) AopContext.currentProxy();
            /// 这里是子线程，无法直接获取事务，需要在主线程内获取
                object.createVoucherOrder(voucherOrder);
            }
            //删除锁
            finally {
                simpleRedisLock.unlock();
            }
    }

    private IVoucherOrderService object;

    @Override
        public Result seckillVoucher(Long voucherId) {
            //获取用户
            Long userId = UserHolder.getUser().getId();
            //订单id
            Long orderId = redisIdUtil.nextId("order");


        //1.执行lua脚本
            Long result = stringRedisTemplate.execute(
                    lua,
                    Collections.emptyList(),//现在没有key，先传一个空
                    voucherId.toString(),
                    userId.toString(),
                    String.valueOf(orderId)
            );
            //2.判断结果是否为0
                //2.1 不为0，代表没有购买资格
            if (result!=0) {
                if (result == 1) return Result.fail("库存不足");
                if (result == 2) return Result.fail("重复下单");
            }
                //2.2 为0，把下单用户信息保存到阻塞队列中，后期异步处理
                    //3.创建订单
                    VoucherOrder voucherOrder = new VoucherOrder();
                    /*
                    *3.1订单id
                    * 3.2用户id(上面用了)
                    * 3.3代金卷id
                    */
                    voucherOrder.setId(orderId);
                    voucherOrder.setUserId(userId);
                    voucherOrder.setVoucherId(voucherId);//代金卷id

                    //3.4 创建阻塞队列,并且放入
                    blockingQueue.add(voucherOrder);


                    //4.获取代理对象（事务）
                    object = (IVoucherOrderService) AopContext.currentProxy();




                    //5.返回订单id
            return Result.ok();
        }



        /*
        实现秒杀方法
        */
//        @Override
//        public Result seckillVoucher(Long voucherId) {
//            //1.查询优惠卷
//            SeckillVoucher voucher = iSeckillVoucherService.getById(voucherId);
//            //2.判断秒杀是否开始
//            boolean after = voucher.getBeginTime().isAfter(LocalDateTime.now());
//            if (after){
//                return Result.fail("秒杀尚未开始");
//            }
//            //3.判断秒杀是否已经结束
//            after = voucher.getEndTime().isBefore(LocalDateTime.now());
//            if (after){
//                return Result.fail("秒杀已经结束");
//            }
//            //4.判断库存是是否充足
//            if(voucher.getStock()<=0){
//                return Result.fail("秒杀卷库存不足");
//            }
//
//            Long userId = UserHolder.getUser().getId();
////            synchronized (userId.toString().intern()){
//                //创建锁对象
////            SimpleRedisLock simpleRedisLock = new SimpleRedisLock("order" + userId, stringRedisTemplate);
//            RLock simpleRedisLock = redissonClient.getLock("lock:order:" + userId);
//            //获取锁
//            boolean lock = simpleRedisLock.tryLock();
//                if (!lock){
//                    //获取锁失败,返回错误或者重试
//                    return Result.fail("不允许重复下单");
//                }
//
//            try{
//            //获取代理对象(事务)
//                IVoucherOrderService object = (IVoucherOrderService) AopContext.currentProxy();
//                return object.createVoucherOrder(voucherId);
//            }
//            //删除锁
//            finally {
//                simpleRedisLock.unlock();
//            }
/// /            }
//    }




    @Transactional
    public void createVoucherOrder(VoucherOrder voucherOrder){
        /*
         * 一人一单功能
         */
        Long userId = voucherOrder.getId();//用户id
            //查询订单
            int count = query().eq("user_id", userId).eq("voucher_id", voucherOrder).count();
            if (count > 1) {
                //用户下过单
                return;
            }

            //5.扣减库存
            boolean success = iSeckillVoucherService.update()
                    .setSql("stock=stock-1")
                    .eq("voucher_id", voucherOrder)
                    .gt("stock", 0)
                    .update();
            if (!success) {
                //扣减失败哦
                return;
            }

            //保存带数据库
            save(voucherOrder);
        }
    }
