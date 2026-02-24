package com.hmdp.utils;

public interface Ilock {

    /**
     * 尝试获取锁
     * @param TimeoutSec
     * @return
     */
    boolean tryLock(Long TimeoutSec);

    /**
     *  关闭锁
     */
    void unLock();
}
