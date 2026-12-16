package com.tong.ziwen.common;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 存活探针端点：{@code GET /health} 固定返回 {@code {"status":"UP"}}。
 *
 * <p>路径刻意避开 /api/** 前缀：登录拦截器只拦 /api，探活请求没有 token
 * 也应当被应答——它只回答"进程活着没有"，不含任何业务信息。容器健康检查
 * （compose healthcheck）与部署后的人工确认都打这个口。</p>
 */
@RestController
public class HealthController {

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "UP");
    }
}
