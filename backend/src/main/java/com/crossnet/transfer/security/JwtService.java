package com.crossnet.transfer.security;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

@Component
public class JwtService {

    @Value("${app.jwt.secret}")
    private String secret;

    @Value("${app.jwt.expire-hours:12}")
    private long expireHours;

    private SecretKey key;

    @PostConstruct
    public void init() throws NoSuchAlgorithmException {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(secret.getBytes(StandardCharsets.UTF_8));
        this.key = Keys.hmacShaKeyFor(digest);
    }

    public String generateToken(User user) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(user.getUsername())
                .claim("uid", user.getId())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofHours(expireHours))))
                .signWith(key)
                .compact();
    }

    public String parseUsername(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .getSubject();
    }

    public boolean isValid(String token) {
        try {
            parseUsername(token);
            return true;
        } catch (JwtException | IllegalArgumentException ex) {
            return false;
        }
    }

    /** 断点续传下载令牌载荷：绑定任务与用户，10 分钟有效，不可当作登录令牌使用。 */
    public record DownloadToken(Long taskId, Long userId) {
    }

    public static final long DOWNLOAD_TOKEN_MINUTES = 10;
    private static final String TYPE_DOWNLOAD = "download";

    public String generateDownloadToken(Long taskId, Long userId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject("download:" + taskId)
                .claim("tid", taskId)
                .claim("uid", userId)
                .claim("typ", TYPE_DOWNLOAD)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofMinutes(DOWNLOAD_TOKEN_MINUTES))))
                .signWith(key)
                .compact();
    }

    /** 校验并解析下载令牌；无效/过期/类型不符统一 403。 */
    public DownloadToken parseDownloadToken(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            if (!TYPE_DOWNLOAD.equals(claims.get("typ", String.class))) {
                throw ApiException.forbidden("下载令牌无效或已过期");
            }
            Number taskId = claims.get("tid", Number.class);
            Number userId = claims.get("uid", Number.class);
            if (taskId == null || userId == null) {
                throw ApiException.forbidden("下载令牌无效或已过期");
            }
            return new DownloadToken(taskId.longValue(), userId.longValue());
        } catch (JwtException | IllegalArgumentException ex) {
            throw ApiException.forbidden("下载令牌无效或已过期");
        }
    }
}