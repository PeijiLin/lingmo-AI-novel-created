package com.linpj.novel.create.module.user.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.linpj.novel.create.module.user.pojo.UserChangePasswordRequest;
import com.linpj.novel.create.module.user.pojo.UserLoginRequest;
import com.linpj.novel.create.module.user.pojo.UserProfileUpdateRequest;
import com.linpj.novel.create.module.user.pojo.UserRegisterRequest;
import com.linpj.novel.create.module.user.pojo.UserInfo;
import com.linpj.novel.create.module.user.pojo.UserProfileVo;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
* @author HL
* @description 针对表【user_info(用户信息)】的数据库操作Service
* @createDate 2025-08-28 23:28:05
*/
public interface UserInfoService extends IService<UserInfo> {

    /** 用户登录 */
    Map<String, Object> userLogin(UserLoginRequest userLoginRequest);

    /**
     * 用户注册
     * @param userRegisterRequest 注册参数
     * @return 用户 id
     */
    Long userRegister(UserRegisterRequest userRegisterRequest);

    /** 刷新令牌 */
    Map<String, String> refreshToken(Map<String, String> payload);

    /** 退出登录 */
    void logout(String authHeader);

    /**
     * 查询当前登录用户资料（个人主页）
     * @return 用户资料（不含密码）
     */
    UserProfileVo getCurrentUserProfile();

    /**
     * 更新当前登录用户资料（昵称 / 性别）
     * @param request 可空字段表示不变更
     * @return 更新后资料
     */
    UserProfileVo updateUserProfile(UserProfileUpdateRequest request);

    /**
     * 登录态修改密码（A6）：验证旧密码后更新新密码，撤销全部 Refresh Token 并拉黑当前
     * access token（所有设备须重新登录，前端改密成功后应跳登录页）。
     *
     * @param request    旧密码 / 新密码 / 确认新密码
     * @param authHeader 当前请求的 Authorization 头（用于拉黑当前 access token，可空）
     */
    void changePassword(UserChangePasswordRequest request, String authHeader);

    /**
     * 上传/替换头像（C5）：jpg/png/webp ≤2MB，复用封面存储链路；替换后清理旧对象。
     */
    UserProfileVo uploadAvatar(MultipartFile file);

    /**
     * 注销账号（C5，匿名化而非物理删除）：密码确认后将账号名/昵称/笔名匿名、头像与联系方式清空、
     * 余额清零、密码重置为随机哈希并撤销全部 Refresh Token；已发布作品保留公开（挂匿名作者名下）。
     */
    void deleteAccount(String password, String authHeader);
}
