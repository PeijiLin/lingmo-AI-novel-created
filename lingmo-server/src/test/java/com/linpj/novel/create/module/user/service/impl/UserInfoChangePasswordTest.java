package com.linpj.novel.create.module.user.service.impl;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.user.dto.UserChangePasswordRequest;
import com.linpj.novel.create.module.user.entity.UserInfo;
import com.linpj.novel.create.common.utils.JwtUtils;
import com.linpj.novel.create.common.utils.PasswordUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A6 登录态改密：旧密码验证、新密码强度对齐注册、改密后撤销全部 Refresh Token。 */
class UserInfoChangePasswordTest {

    private UserInfoServiceImpl service;
    private RedisTemplate<String, Object> redis;
    private ValueOperations<String, Object> valueOps;
    private SetOperations<String, Object> setOps;
    private UserInfo alice;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        service = spy(new UserInfoServiceImpl(mock(JwtUtils.class)));
        redis = mock(RedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        setOps = mock(SetOperations.class);
        ReflectionTestUtils.setField(service, "redisTemplate", redis);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(redis.opsForSet()).thenReturn(setOps);
        when(valueOps.get("loginfail:alice")).thenReturn(null);

        alice = new UserInfo();
        alice.setId(6L);
        alice.setUsername("alice");
        alice.setPassword(PasswordUtil.encryptPassword("OldPass123!"));
        doReturn(alice).when(service).getById(6L);
        doReturn(true).when(service).updateById(any(UserInfo.class));
        UserStatusContext.set("userId", 6L);
    }

    @AfterEach
    void tearDown() {
        UserStatusContext.clear();
    }

    private UserChangePasswordRequest request(String oldPassword, String newPassword) {
        UserChangePasswordRequest request = new UserChangePasswordRequest();
        request.setOldPassword(oldPassword);
        request.setNewPassword(newPassword);
        request.setCheckPassword(newPassword);
        return request;
    }

    @Test
    void weakNewPasswordIsRejected() {
        // DEF-05：改密不得绕过弱口令策略（123456 / 纯数字一律拒绝）
        BusinessException weak = assertThrows(BusinessException.class,
                () -> service.changePassword(request("OldPass123!", "123456"), "Bearer t"));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), weak.getCode());
        BusinessException digits = assertThrows(BusinessException.class,
                () -> service.changePassword(request("OldPass123!", "20261215"), "Bearer t"));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), digits.getCode());
        verify(service, never()).updateById(any(UserInfo.class));
    }

    @Test
    void 成功改密后新密码落库且全部RefreshToken被撤销() {
        when(setOps.members("user:refresh_tokens:6")).thenReturn(Set.of("tok1", "tok2"));

        service.changePassword(request("OldPass123!", "NewPass456!"), "Bearer current-token");

        ArgumentCaptor<UserInfo> captor = ArgumentCaptor.forClass(UserInfo.class);
        verify(service).updateById(captor.capture());
        assertEquals(6L, captor.getValue().getId());
        assertTrue(PasswordUtil.verifyPassword("NewPass456!", captor.getValue().getPassword()));
        assertFalse(PasswordUtil.verifyPassword("OldPass123!", captor.getValue().getPassword()));
        verify(redis).delete("refresh_token:tok1");
        verify(redis).delete("refresh_token:tok2");
        verify(redis).delete("user:refresh_tokens:6");
        verify(valueOps).set("blacklist:access_token:current-token", "revoked", 30, java.util.concurrent.TimeUnit.MINUTES);
    }

    @Test
    void 旧密码错误被拒并计入登录失败限流且不落库() {
        when(valueOps.increment("loginfail:alice")).thenReturn(1L);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.changePassword(request("WrongPass123!", "NewPass456!"), "Bearer current-token"));

        assertEquals(ErrorCode.PASSWORD_ERROR.getCode(), error.getCode());
        verify(service, never()).updateById(any(UserInfo.class));
        verify(valueOps).increment("loginfail:alice");
    }

    @Test
    void 新密码长度须与注册规则一致() {
        assertThrows(BusinessException.class,
                () -> service.changePassword(request("OldPass123!", "短5位"), "Bearer current-token"));
        assertThrows(BusinessException.class,
                () -> service.changePassword(request("OldPass123!", "a".repeat(65)), "Bearer current-token"));
        verify(service, never()).updateById(any(UserInfo.class));
    }

    @Test
    void 新密码与旧密码相同被拒() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> service.changePassword(request("OldPass123!", "OldPass123!"), "Bearer current-token"));

        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), error.getCode());
        verify(service, never()).updateById(any(UserInfo.class));
    }

    @Test
    void 确认密码不一致被拒() {
        UserChangePasswordRequest request = request("OldPass123!", "NewPass456!");
        request.setCheckPassword("OtherPass789!");

        assertThrows(BusinessException.class, () -> service.changePassword(request, "Bearer current-token"));
        verify(service, never()).updateById(any(UserInfo.class));
    }

    @Test
    void 空字段被拒() {
        assertThrows(BusinessException.class,
                () -> service.changePassword(request("", "NewPass456!"), "Bearer current-token"));
        assertThrows(BusinessException.class,
                () -> service.changePassword(request("OldPass123!", ""), "Bearer current-token"));
        UserChangePasswordRequest nullCheck = request("OldPass123!", "NewPass456!");
        nullCheck.setCheckPassword(null);
        assertThrows(BusinessException.class, () -> service.changePassword(nullCheck, "Bearer current-token"));
        verify(service, never()).updateById(any(UserInfo.class));
    }

    @Test
    void 未登录改密被拒() {
        UserStatusContext.clear();

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.changePassword(request("OldPass123!", "NewPass456!"), "Bearer current-token"));

        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), error.getCode());
        verify(service, never()).updateById(any(UserInfo.class));
    }
}
