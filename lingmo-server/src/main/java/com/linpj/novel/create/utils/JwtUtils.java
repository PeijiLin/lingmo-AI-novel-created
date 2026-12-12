package com.linpj.novel.create.utils;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.Map;

/**
 * JWT 工具（实例 Bean，密钥与过期时间由外部配置注入，禁止硬编码）
 *
 * 配置项（application.yml）：
 *   novel.jwt.secret-key    HS256 签名密钥，长度须 >= 32 字节；生产环境通过环境变量覆盖
 *   novel.jwt.expire-millis access token 有效期（毫秒），默认 30 分钟
 *
 * @author HL
 */
@Slf4j
@Component
public class JwtUtils {

    private final String signKey;
    private final long expireMillis;

    public JwtUtils(@Value("${novel.jwt.secret-key}") String signKey,
                    @Value("${novel.jwt.expire-millis:1800000}") long expireMillis) {
        this.signKey = signKey;
        this.expireMillis = expireMillis;
    }

    /** 登出黑名单校验（终审 Minor：可选解析须与拦截器同一不变量；setter 注入，存量构造不受影响）。 */
    private StringRedisTemplate stringRedisTemplate;

    @Autowired(required = false)
    public void setStringRedisTemplate(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /**
     * 生成JWT令牌
     * @param claims 用户标识
     * @return 令牌
     */
    public String generateJwt(Map<String, Object> claims) {
        return Jwts.builder()
                .setClaims(claims)
                .signWith(SignatureAlgorithm.HS256, signKey)
                .setExpiration(new Date(System.currentTimeMillis() + expireMillis))
                .compact();
    }

    /**
     * 解析JWT令牌
     * @param jwt 令牌
     * @return JWT第二部分负载payload中存储的内容
     */
    public Claims parseJwt(String jwt) {
        return Jwts.parser()
                .setSigningKey(signKey)
                .parseClaimsJws(jwt)
                .getBody();
    }

    public String getUserIdFromToken(String accessToken) {
        Claims claims = parseJwt(accessToken);
        return String.valueOf(claims.get("userId"));
    }

    /**
     * 可选解析登录用户（T20 公开白名单路径专用）：无令牌/格式不对/令牌非法一律回 null 不抛异常。
     * 白名单路径不走 AuthInterceptor，登录用户仍需凭请求头拿到上下文（如评论的 mine 标记、未发布作品的作者校验）。
     */
    public Long getOptionalUserId(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return null;
        }
        String token = authHeader.substring("Bearer ".length()).trim();
        if (token.isEmpty()) return null;
        // 登出黑名单（与拦截器同一键、同一 fail-open 策略）：已登出令牌在白名单路径上也不认登录态
        if (stringRedisTemplate != null) {
            try {
                if (Boolean.TRUE.equals(stringRedisTemplate.hasKey("blacklist:access_token:" + token))) {
                    return null;
                }
            } catch (Exception e) {
                log.warn("可选登录黑名单校验失败，放行本次解析: {}", e.getMessage());
            }
        }
        try {
            String userId = getUserIdFromToken(token);
            return Long.valueOf(userId);
        } catch (Exception e) {
            return null;
        }
    }
}
