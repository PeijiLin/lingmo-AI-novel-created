package com.linpj.novel.create.utils;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** T20：公开白名单路径的可选登录解析（无/坏令牌恒回 null，不抛异常）。 */
class JwtUtilsOptionalUserTest {

    private final JwtUtils jwtUtils = new JwtUtils("test-secret-key-at-least-32-bytes!!", 1_800_000L);

    @Test
    void 合法令牌解析出用户ID() {
        java.util.Map<String, Object> claims = new java.util.HashMap<>();
        claims.put("userId", 7L);
        String token = jwtUtils.generateJwt(claims);
        assertEquals(7L, jwtUtils.getOptionalUserId("Bearer " + token));
    }

    @Test
    void 缺失或非法令牌回null() {
        assertNull(jwtUtils.getOptionalUserId(null));
        assertNull(jwtUtils.getOptionalUserId(""));
        assertNull(jwtUtils.getOptionalUserId("tok"));
        assertNull(jwtUtils.getOptionalUserId("Bearer not-a-token"));
    }
}
