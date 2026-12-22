package com.linpj.novel.create.common.utils;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** JWT 工具（jjwt 0.12）：原始字节密钥、短密钥启动拒绝、篡改/过期令牌一律拒绝。 */
class JwtUtilsTest {

    private static final String SECRET = "test-secret-key-at-least-32-bytes!!";

    @Test
    void roundTripPreservesUserId() {
        JwtUtils jwt = new JwtUtils(SECRET, 1_800_000L);
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", 42L);

        String token = jwt.generateJwt(claims);

        assertEquals("42", jwt.getUserIdFromToken(token));
    }

    @Test
    void tamperedTokenRejected() {
        JwtUtils jwt = new JwtUtils(SECRET, 1_800_000L);
        String token = jwt.generateJwt(Map.of("userId", 42L));
        String forged = token.substring(0, token.length() - 2) + "xx";

        assertThrows(Exception.class, () -> jwt.getUserIdFromToken(forged));
    }

    @Test
    void expiredTokenRejected() {
        JwtUtils jwt = new JwtUtils(SECRET, -10_000L);
        String token = jwt.generateJwt(Map.of("userId", 42L));

        assertThrows(Exception.class, () -> jwt.getUserIdFromToken(token));
    }

    @Test
    void shortSecretRejectedAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new JwtUtils("short", 1_800_000L));
        assertThrows(IllegalArgumentException.class, () -> new JwtUtils(null, 1_800_000L));
    }

    @Test
    void foreignSecretRejected() {
        JwtUtils issuer = new JwtUtils(SECRET, 1_800_000L);
        JwtUtils other = new JwtUtils("another-secret-key-with-32plus-bytes!", 1_800_000L);
        String token = issuer.generateJwt(Map.of("userId", 42L));

        assertThrows(Exception.class, () -> other.getUserIdFromToken(token));
    }
}
