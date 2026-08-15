package com.apm.demo.service;

import org.springframework.stereotype.Service;

/**
 * 可控慢方法 —— 用于验证 APM 自动诊断（耗时 > 阈值即触发 Arthas trace）。
 */
@Service
public class SlowService {

    /**
     * 模拟耗时业务逻辑（sleep 指定毫秒数）
     */
    public String run(int millis) {
        long start = System.currentTimeMillis();
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return "slow-done-" + millis + "-cost-" + (System.currentTimeMillis() - start) + "ms";
    }
}