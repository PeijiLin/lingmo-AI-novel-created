package com.linpj.novel.create.module.user.service.impl;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.user.pojo.UserLoginRequest;
import com.linpj.novel.create.module.user.pojo.UserRegisterRequest;
import com.linpj.novel.create.module.user.pojo.UserInfo;
import com.linpj.novel.create.common.utils.JwtUtils;
import com.linpj.novel.create.common.utils.PasswordUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.TimeUnit;

/** 登录失败提示不能区分“账号不存在”和“密码错误”；重复注册不能把 SQL 异常抛给前端。 */
class UserInfoRegistrationAndLoginTest {

    private UserInfoServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new UserInfoServiceImpl(mock(JwtUtils.class)));
    }

    private UserLoginRequest login(String account, String password) {
        UserLoginRequest request = new UserLoginRequest();
        request.setAccount(account);
        request.setPassword(password);
        return request;
    }

    private UserRegisterRequest register(String account, String password) {
        UserRegisterRequest request = new UserRegisterRequest();
        org.springframework.test.util.ReflectionTestUtils.setField(request, "account", account);
        org.springframework.test.util.ReflectionTestUtils.setField(request, "password", password);
        org.springframework.test.util.ReflectionTestUtils.setField(request, "checkPassword", password);
        return request;
    }

    @Test
    void unknownAccountAndWrongPasswordLookTheSame() {
        UserInfo existing = new UserInfo();
        existing.setId(6L);
        existing.setUsername("alice");
        existing.setPassword(PasswordUtil.encryptPassword("RightPass123!"));
        doReturn(existing).when(service).getOne(any());

        BusinessException wrongPassword = assertThrows(BusinessException.class,
                () -> service.userLogin(login("alice", "WrongPass123!")));

        doReturn(null).when(service).getOne(any());
        BusinessException unknownAccount = assertThrows(BusinessException.class,
                () -> service.userLogin(login("nobody", "WrongPass123!")));

        assertEquals(wrongPassword.getCode(), unknownAccount.getCode());
        assertEquals(wrongPassword.getMessage(), unknownAccount.getMessage());
    }

    @Test
    void duplicateAccountRegistrationReturnsBusinessError() {
        UserInfo existing = new UserInfo();
        existing.setId(6L);
        existing.setUsername("qa_dup_user");
        doReturn(existing).when(service).getOne(any());

        BusinessException e = assertThrows(BusinessException.class,
                () -> service.userRegister(register("qa_dup_user", "RightPass123!")));

        assertEquals("注册失败，请更换账号或稍后重试", e.getMessage());
    }

    @Test
    void uniqueRaceIsTranslatedToBusinessError() {
        doReturn(null).when(service).getOne(any());
        doThrow(new DuplicateKeyException("duplicate key ... user_info_username_key"))
                .when(service).save(any());

        BusinessException e = assertThrows(BusinessException.class,
                () -> service.userRegister(register("qa_race_user", "RightPass123!")));

        assertEquals("注册失败，请更换账号或稍后重试", e.getMessage());
        verify(service).save(any());
    }

    @Test
    void weakPasswordRegistrationIsRejected() {
        // DEF-05：常见弱口令与纯数字不得注册（123456 被接受即回归）
        doReturn(null).when(service).getOne(any());

        BusinessException weak = assertThrows(BusinessException.class,
                () -> service.userRegister(register("qa_weak_user", "123456")));
        assertEquals(40000, weak.getCode());
        BusinessException digits = assertThrows(BusinessException.class,
                () -> service.userRegister(register("qa_weak_user", "20261215")));
        assertEquals(40000, digits.getCode());
    }

    @Test
    void numericPasswordInJsonIsRejected() {
        // QA D7：数字型密码不得被 Jackson 强转成字符串蒙混注册
        ObjectMapper mapper = new ObjectMapper();

        assertThrows(JsonProcessingException.class, () -> mapper.readValue(
                "{\"account\":\"alice\",\"password\":12345678,\"checkPassword\":12345678}",
                UserRegisterRequest.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void lockedAccountRejectedBeforePasswordCheck() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        ReflectionTestUtils.setField(service, "redisTemplate", redis);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get("loginfail:alice")).thenReturn("5");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.userLogin(login("alice", "WrongPass123!")));

        assertEquals(42900, ex.getCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void wrongPasswordIncrementsFailureCounter() {
        UserInfo existing = new UserInfo();
        existing.setId(6L);
        existing.setUsername("alice");
        existing.setPassword(PasswordUtil.encryptPassword("RightPass123!"));
        doReturn(existing).when(service).getOne(any());

        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        ReflectionTestUtils.setField(service, "redisTemplate", redis);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.increment("loginfail:alice")).thenReturn(1L);

        assertThrows(BusinessException.class,
                () -> service.userLogin(login("alice", "WrongPass123!")));

        verify(ops).increment("loginfail:alice");
        verify(redis).expire("loginfail:alice", 15L, TimeUnit.MINUTES);
    }
}
