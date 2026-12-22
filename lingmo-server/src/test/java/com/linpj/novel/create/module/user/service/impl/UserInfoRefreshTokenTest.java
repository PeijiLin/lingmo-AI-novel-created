package com.linpj.novel.create.module.user.service.impl;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.utils.JwtUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 刷新接口必须返回可再次使用的 refresh token，而不是 Redis key。 */
class UserInfoRefreshTokenTest {

    private RedisTemplate<String, Object> redis;
    private ValueOperations<String, Object> values;
    private SetOperations<String, Object> sets;
    private JwtUtils jwt;
    private UserInfoServiceImpl service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(RedisTemplate.class);
        values = mock(ValueOperations.class);
        sets = mock(SetOperations.class);
        jwt = mock(JwtUtils.class);
        when(redis.opsForValue()).thenReturn(values);
        when(redis.opsForSet()).thenReturn(sets);
        when(jwt.generateJwt(anyMap())).thenReturn("new-access-token");
        service = new UserInfoServiceImpl(jwt);
        ReflectionTestUtils.setField(service, "redisTemplate", redis);
        when(values.getAndDelete("refresh_token:old-token")).thenReturn(6L);
    }

    @Test
    void returnsRawRefreshTokenThatCanBeUsedAgain() {
        Map<String, String> result = service.refreshToken(new HashMap<>(Map.of("refreshToken", "old-token")));

        String returned = result.get("refresh_token");
        assertThat(returned).isNotBlank();
        assertThat(returned).doesNotStartWith("refresh_token:");
        assertThat(result.get("access_token")).isEqualTo("new-access-token");
        verify(values).set("refresh_token:" + returned, 6L, 7, TimeUnit.DAYS);
        verify(sets).add("user:refresh_tokens:6", returned);
        verify(sets).remove("user:refresh_tokens:6", "old-token");
    }

    @Test
    void reusedOldRefreshTokenIsRejected() {
        // getAndDelete 第二次返回 null（已被首个并发请求消费）→ 必须拒绝，不得再铸新令牌
        assertThrows(BusinessException.class,
                () -> service.refreshToken(new HashMap<>(Map.of("refreshToken", "gone-token"))));
    }
}
