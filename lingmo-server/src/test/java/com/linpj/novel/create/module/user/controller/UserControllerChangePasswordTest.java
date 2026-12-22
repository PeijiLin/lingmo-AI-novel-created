package com.linpj.novel.create.module.user.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.user.pojo.UserChangePasswordRequest;
import com.linpj.novel.create.module.user.service.UserInfoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A6 控制器测试：登录态改密入口委托与空请求拒绝（强度/旧密校验在服务层）。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserControllerChangePasswordTest {

    @Mock
    private UserInfoService userInfoService;

    private UserController controller;

    @BeforeEach
    void setUp() {
        controller = new UserController();
        ReflectionTestUtils.setField(controller, "userInfoService", userInfoService);
    }

    @Test
    void 改密请求委托服务层() {
        UserChangePasswordRequest request = new UserChangePasswordRequest();
        request.setOldPassword("OldPass123!");
        request.setNewPassword("NewPass456!");
        request.setCheckPassword("NewPass456!");

        controller.changePassword(request, "Bearer current-token");

        verify(userInfoService).changePassword(request, "Bearer current-token");
    }

    @Test
    void 空请求被拒且不触达服务层() {
        assertThrows(BusinessException.class, () -> controller.changePassword(null, "Bearer current-token"));
        verify(userInfoService, never()).changePassword(any(), any());
    }

    /* ---------------- C5：头像与注销 ---------------- */

    @Test
    void 头像上传委托服务层() {
        org.springframework.web.multipart.MultipartFile file =
                new org.springframework.mock.web.MockMultipartFile("file", "me.jpg", "image/jpeg", new byte[10]);
        when(userInfoService.uploadAvatar(file)).thenReturn(new com.linpj.novel.create.module.user.pojo.UserProfileVo());

        controller.uploadAvatar(file);

        verify(userInfoService).uploadAvatar(file);
    }

    @Test
    void 注销委托服务层并在空体时拒绝() {
        com.linpj.novel.create.module.user.pojo.UserDeleteAccountRequest request =
                new com.linpj.novel.create.module.user.pojo.UserDeleteAccountRequest();
        request.setPassword("OldPass123!");

        controller.deleteAccount(request, "Bearer current-token");
        verify(userInfoService).deleteAccount("OldPass123!", "Bearer current-token");

        assertThrows(BusinessException.class, () -> controller.deleteAccount(null, "Bearer current-token"));
    }
}
