package com.linpj.novel.create.service.impl;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.pojo.dto.UserLoginRequest;
import com.linpj.novel.create.pojo.dto.UserRegisterRequest;
import com.linpj.novel.create.pojo.entity.UserInfo;
import com.linpj.novel.create.utils.JwtUtils;
import com.linpj.novel.create.utils.PasswordUtil;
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

        assertEquals("账号已存在", e.getMessage());
    }

    @Test
    void uniqueRaceIsTranslatedToBusinessError() {
        doReturn(null).when(service).getOne(any());
        doThrow(new DuplicateKeyException("duplicate key ... user_info_username_key"))
                .when(service).save(any());

        BusinessException e = assertThrows(BusinessException.class,
                () -> service.userRegister(register("qa_race_user", "RightPass123!")));

        assertEquals("账号已存在", e.getMessage());
        verify(service).save(any());
    }
}
