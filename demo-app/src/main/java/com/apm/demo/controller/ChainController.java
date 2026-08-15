package com.apm.demo.controller;

import com.apm.demo.service.SlowService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;

/**
 * 链路传播测试控制器 —— 调用本应用其他接口（走 RestTemplate + JDK HttpURLConnection），
 * 验证 APM Agent 跨进程上下文传播：注入 X-APM-TraceId / X-APM-SpanId / X-APM-Service，
 * 下游接口应沿用同一 traceId 并以上游 Exit Span 为父。
 */
@RestController
@RequestMapping("/api/chain")
public class ChainController {

    private static final Logger log = LoggerFactory.getLogger(ChainController.class);

    private final RestTemplate restTemplate = new RestTemplate();

    private final SlowService slowService;

    public ChainController(SlowService slowService) {
        this.slowService = slowService;
    }

    /** 调用自身其它接口，形成 A -> B 的 HTTP 调用链 */
    @GetMapping("/call")
    public Map<String, Object> call(@RequestParam(defaultValue = "http://localhost:8080/api/crud/users") String target) {
        log.info("[Chain] 发起 HTTP 调用: {}", target);
        Map<String, Object> result = new HashMap<>();
        result.put("target", target);
        result.put("code", restTemplate.getForObject(target, String.class));
        result.put("called", true);
        return result;
    }

    /** 回显收到的请求头（诊断 header 透传） */
    @GetMapping("/echo/headers")
    public Map<String, Object> echoHeaders(javax.servlet.http.HttpServletRequest request) {
        Map<String, Object> result = new HashMap<>();
        result.put("traceId", request.getHeader("X-APM-TraceId"));
        result.put("spanId", request.getHeader("X-APM-SpanId"));
        result.put("service", request.getHeader("X-APM-Service"));
        return result;
    }

    /** 模拟退出场景：调用一个不存在的端口，制造异常链路 */
    @GetMapping("/error")
    public Map<String, Object> errorCall() {
        Map<String, Object> result = new HashMap<>();
        try {
            result.put("code", restTemplate.getForObject("http://localhost:9999/none", String.class));
        } catch (Exception e) {
            log.warn("[Chain] 调用失败（预期）: {}", e.getMessage());
            result.put("error", e.getClass().getSimpleName());
        }
        result.put("called", true);
        return result;
    }

    /** 模拟慢方法：sleep 指定毫秒数，用于触发自动诊断（慢 Trace） */
    @GetMapping("/slow")
    public Map<String, Object> slow(@RequestParam(defaultValue = "3000") int millis) {
        log.info("[Chain] 模拟慢方法: {}ms", millis);
        Map<String, Object> result = new HashMap<>();
        result.put("slow", slowService.run(millis));
        result.put("called", true);
        return result;
    }
}
