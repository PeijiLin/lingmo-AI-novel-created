package com.linpj.novel.create.module.user.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.user.pojo.UserChangePasswordRequest;
import com.linpj.novel.create.module.user.pojo.UserLoginRequest;
import com.linpj.novel.create.module.user.pojo.UserProfileUpdateRequest;
import com.linpj.novel.create.module.user.pojo.UserDeleteAccountRequest;
import com.linpj.novel.create.module.user.pojo.UserRegisterRequest;
import com.linpj.novel.create.module.user.pojo.UserProfileVo;
import com.linpj.novel.create.module.user.service.UserInfoService;
import com.linpj.novel.create.common.utils.CommonHandle;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * @author HL
 */
@RestController
@RequestMapping("/user")
public class UserController {

    /** 用户信息服务 */
    @Resource
    private UserInfoService userInfoService;

    /**
     * 用户注册
     * @param userRegisterRequest 注册参数
     * @return 用户 id
     */
    @PostMapping("/register")
    public BaseResponse<Long> userRegister(@Valid @RequestBody UserRegisterRequest userRegisterRequest) {
        ThrowsUtils.throwIf(CommonHandle.isNull(userRegisterRequest), ErrorCode.PARAMS_ERROR);
        return ResultUtils.success( userInfoService.userRegister(userRegisterRequest));
    }

    /**
     * 用户登录
     * @param userLoginRequest 登录参数
     * @return jwt
     */
    @PostMapping("/login")
    public BaseResponse<Map<String,Object>> userLogin(@RequestBody UserLoginRequest userLoginRequest) {
        ThrowsUtils.throwIf(CommonHandle.isNull(userLoginRequest), ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(userInfoService.userLogin(userLoginRequest));
    }

    /**
     * 刷新token
     * @param payload
     * @return
     */
    @PostMapping("/refresh-token")
    public BaseResponse<Map<String, String>> refreshToken(@RequestBody Map<String, String> payload) {
        return ResultUtils.success(userInfoService.refreshToken(payload));
    }

    /** 退出登录 */
    @PostMapping("/logout")
    public BaseResponse<?> logout(@RequestHeader("Authorization") String authHeader) {
        userInfoService.logout(authHeader);
        return ResultUtils.success(null, "登出成功");
    }

    /**
     * 当前登录用户资料（个人主页）
     * @return 用户资料（不含密码）
     */
    @GetMapping("/me")
    public BaseResponse<UserProfileVo> getCurrentUserProfile() {
        return ResultUtils.success(userInfoService.getCurrentUserProfile());
    }

    /**
     * 更新当前登录用户资料（昵称 / 性别）
     * @param request 可空字段表示不变更
     * @return 更新后资料
     */
    @PutMapping("/update")
    public BaseResponse<UserProfileVo> updateUserProfile(@RequestBody UserProfileUpdateRequest request) {
        ThrowsUtils.throwIf(CommonHandle.isNull(request), ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(userInfoService.updateUserProfile(request));
    }

    /**
     * 登录态修改密码（A6）：旧密码校验与强度规则在服务层；成功后全部 Refresh Token 已撤销，
     * 前端应强制重新登录。未登录由拦截器/服务层 NOT_LOGIN 拒绝。
     */
    @PutMapping("/password")
    public BaseResponse<?> changePassword(@Valid @RequestBody UserChangePasswordRequest request,
                                          @RequestHeader(value = "Authorization", required = false) String authHeader) {
        ThrowsUtils.throwIf(CommonHandle.isNull(request), ErrorCode.PARAMS_ERROR);
        userInfoService.changePassword(request, authHeader);
        return ResultUtils.success(null, "密码已修改，请重新登录");
    }

    /** 上传/替换头像（C5）：multipart 字段 file，jpg/png/webp ≤2MB */
    @PutMapping("/avatar")
    public BaseResponse<UserProfileVo> uploadAvatar(@RequestParam("file") org.springframework.web.multipart.MultipartFile file) {
        return ResultUtils.success(userInfoService.uploadAvatar(file), "头像已更新");
    }

    /** 注销账号（C5）：须以当前密码确认；成功后账号匿名化且全部登录态已撤销 */
    @DeleteMapping("/account")
    public BaseResponse<?> deleteAccount(@Valid @RequestBody UserDeleteAccountRequest request,
                                         @RequestHeader(value = "Authorization", required = false) String authHeader) {
        ThrowsUtils.throwIf(CommonHandle.isNull(request), ErrorCode.PARAMS_ERROR);
        userInfoService.deleteAccount(request.getPassword(), authHeader);
        return ResultUtils.success(null, "账号已注销");
    }

}
