--如果id和线程标识相同，则删除锁
if (redis.call("get",KEYS[1])==ARGV[1]) then
    --删除锁 del key
    return redis.call("del",KEYS[1])
    
end
    return 0