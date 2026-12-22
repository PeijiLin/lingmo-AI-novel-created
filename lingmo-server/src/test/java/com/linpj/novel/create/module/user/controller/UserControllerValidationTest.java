package com.linpj.novel.create.module.user.controller;

import com.linpj.novel.create.common.exception.ExceptionHandler;
import com.linpj.novel.create.module.user.service.UserInfoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * @Valid 生效回归：DTO 的 @NotNull 须在进入控制器前就拒绝（旧行为：无 validation starter 时注解全是摆设，
 * 空字段一路穿透到服务层）。期望统一参数错误信封（40000）且服务层零触达。
 */
class UserControllerValidationTest {

    private UserInfoService userInfoService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        userInfoService = mock(UserInfoService.class);
        UserController controller = new UserController();
        ReflectionTestUtils.setField(controller, "userInfoService", userInfoService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ExceptionHandler())
                .build();
    }

    @Test
    void registerWithMissingFieldsRejectedBeforeService() throws Exception {
        mockMvc.perform(post("/user/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"account\":\"alice\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"code\":40000")));

        verify(userInfoService, never()).userRegister(org.mockito.ArgumentMatchers.any());
    }
}
