package campus.reservation.common.utils;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * JWT 工具（改进版）
 * 1. 密钥从配置读取（jwt.secret -> 环境变量 JWT_SECRET），不再硬编码；
 * 2. AccessToken 有效期 30 分钟，不再是 7 天；
 * 3. 带 jti（唯一ID，便于将来做黑名单）和 ver（令牌版本号，实现"改密码即失效"）；
 * 4. 解析只做一次，避免同一 Token 被 parse 两遍。
 */

@Component
public class JwtUtil {

    /*// 密钥（必须至少 32 个字符，否则启动会报错）
    private static final String SECRET_STRING = "CampusReservationSystemSecretKey2026!!";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(SECRET_STRING.getBytes(StandardCharsets.UTF_8));

    // 过期时间：7 天
    private static final long EXPIRATION_TIME = 7 * 24 * 60 * 60 * 1000L;

    *//**
     * 生成 Token (只存 userId)
     *//*
    public String generateToken(Long userId) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + EXPIRATION_TIME);

        return Jwts.builder()
                .subject(String.valueOf(userId)) // 把 userId 作为 subject
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(KEY)
                .compact();
    }

    *//**
     * 解析 Token，获取 userId
     *//*
    public Long getUserIdFromToken(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(KEY)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        return Long.valueOf(claims.getSubject());
    }

    *//**
     * 校验 Token 是否有效（返回 true/false）
     *//*
    public boolean validateToken(String token) {
        try {
            Jwts.parser().verifyWith(KEY).build().parseSignedClaims(token);
            return true;
        } catch (Exception e) {
            return false; // 解析失败或过期
        }
    }*/

    private final SecretKey key;
    private final Duration ttl;

    public JwtUtil(@Value("${jwt.secret:${mybatis-plus.jwt.secret:}}") String secret,
                   @Value("${jwt.access-token-minutes:${mybatis-plus.jwt.access-token-minutes:30}}") long accessTokenMinutes) {
        if (secret == null || secret.trim().isEmpty()) {
            throw new IllegalStateException(
                    "JWT 密钥未配置：请设置 jwt.secret 或 JWT_SECRET（至少 32 个字符）");
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("JWT 密钥长度不足 32 字节，HS256 要求至少 256 bit");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        this.ttl = Duration.ofMinutes(accessTokenMinutes);
    }

    public String generateToken(Long userId, int tokenVersion) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .id(UUID.randomUUID().toString())   // jti
                .claim("ver", tokenVersion)         // 令牌版本
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key)
                .compact();
    }

    /** 解析并验签，失败会抛 JwtException，由拦截器统一处理 */
    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public Long getUserId(Claims claims) {
        return Long.valueOf(claims.getSubject());
    }

    public int getTokenVersion(Claims claims) {
        Integer ver = claims.get("ver", Integer.class);
        return ver == null ? 0 : ver;
    }

    public long getExpiresInSeconds() {
        return ttl.getSeconds();
    }
}


