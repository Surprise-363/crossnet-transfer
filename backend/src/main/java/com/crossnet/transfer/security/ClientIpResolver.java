package com.crossnet.transfer.security;

import com.crossnet.transfer.service.ConfigService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 解析请求的真实客户端 IP。
 * 仅当 remoteAddr 命中可信代理（app.security.trusted-proxies，可经 ConfigService 覆盖）时，
 * 才采信 X-Forwarded-For 的第一个值；否则直接使用 remoteAddr，防止伪造 XFF 绕过区域限制。
 */
@Component
public class ClientIpResolver {

    private final ConfigService configService;

    public ClientIpResolver(ConfigService configService) {
        this.configService = configService;
    }

    /** 从给定请求解析客户端 IP；request 为空返回 null。 */
    public String resolve(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String remoteAddr = request.getRemoteAddr();
        String trustedProxies = configService.get(ConfigService.SECURITY_TRUSTED_PROXIES);
        if (remoteAddr != null && IpUtil.matchesAny(remoteAddr, trustedProxies)) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                String first = forwarded.split(",")[0].trim();
                if (!first.isBlank()) {
                    return first;
                }
            }
        }
        return remoteAddr;
    }

    /** 从当前线程绑定的请求解析客户端 IP；无请求上下文（如定时任务）返回 null。 */
    public String resolveCurrent() {
        var attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            return resolve(servletAttributes.getRequest());
        }
        return null;
    }
}