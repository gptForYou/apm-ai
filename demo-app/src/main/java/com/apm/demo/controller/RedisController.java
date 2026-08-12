package com.apm.demo.controller;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * Redis 测试控制器 —— 验证 APM Agent 的 Redis/Jedis 插件。
 * <p>
 * 通过 Spring Data Redis（Jedis 客户端）执行 GET/SET/HGET/HSET/LPUSH 等命令，
 * 覆盖 CACHE 层 Exit Span 的采集。
 */
@RestController
@RequestMapping("/api/redis")
public class RedisController {

    private final StringRedisTemplate stringRedisTemplate;

    public RedisController(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /** SET + GET 简单键值 */
    @GetMapping("/setget")
    public Map<String, Object> setGet(@RequestParam(defaultValue = "apm:test:key") String key,
                                      @RequestParam(defaultValue = "hello-apm") String value) {
        Map<String, Object> result = new HashMap<>();
        stringRedisTemplate.opsForValue().set(key, value);
        String got = stringRedisTemplate.opsForValue().get(key);
        result.put("key", key);
        result.put("value", got);
        result.put("setget", true);
        return result;
    }

    /** 简单 GET */
    @GetMapping("/get")
    public Map<String, Object> get(@RequestParam(defaultValue = "apm:test:key") String key) {
        Map<String, Object> result = new HashMap<>();
        result.put("key", key);
        result.put("value", stringRedisTemplate.opsForValue().get(key));
        return result;
    }

    /** 哈希 HSET + HGET */
    @GetMapping("/hash")
    public Map<String, Object> hash(@RequestParam(defaultValue = "apm:test:hash") String key) {
        Map<String, Object> result = new HashMap<>();
        stringRedisTemplate.opsForHash().put(key, "field1", "value1");
        result.put("hash", stringRedisTemplate.opsForHash().entries(key));
        return result;
    }

    /** 列表 LPUSH */
    @GetMapping("/list")
    public Map<String, Object> list(@RequestParam(defaultValue = "apm:test:list") String key) {
        Map<String, Object> result = new HashMap<>();
        stringRedisTemplate.opsForList().leftPush(key, "item-1");
        stringRedisTemplate.opsForList().leftPush(key, "item-2");
        result.put("size", stringRedisTemplate.opsForList().size(key));
        return result;
    }

    /** 删除 */
    @GetMapping("/del")
    public Map<String, Object> del(@RequestParam(defaultValue = "apm:test:key") String key) {
        Map<String, Object> result = new HashMap<>();
        result.put("deleted", stringRedisTemplate.delete(key));
        return result;
    }
}