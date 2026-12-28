package com.linpj.novel.create.module.user.service.impl;

import cn.hutool.core.lang.UUID;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.linpj.novel.create.module.user.mapper.AuthorInfoMapper;
import com.linpj.novel.create.module.user.mapper.UserInfoMapper;
import com.linpj.novel.create.module.user.pojo.UserChangePasswordRequest;
import com.linpj.novel.create.module.user.pojo.UserLoginRequest;
import com.linpj.novel.create.module.user.pojo.UserProfileUpdateRequest;
import com.linpj.novel.create.module.user.pojo.UserRegisterRequest;
import com.linpj.novel.create.module.user.pojo.AuthorInfo;
import com.linpj.novel.create.module.user.pojo.UserInfo;
import com.linpj.novel.create.module.user.pojo.UserProfileVo;
import com.linpj.novel.create.module.user.service.UserInfoService;
import com.linpj.novel.create.common.utils.CommonHandle;
import com.linpj.novel.create.common.utils.FileUtil;
import com.linpj.novel.create.common.utils.JwtUtils;
import com.linpj.novel.create.common.utils.PasswordPolicy;
import com.linpj.novel.create.common.utils.PasswordUtil;
import com.linpj.novel.create.common.utils.ImageGuard;
import com.linpj.novel.create.common.utils.PlainTextGuard;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
* @author HL
* @description 针对表【user_info(用户信息)】的数据库操作Service实现
* @createDate 2025-08-28 23:28:05
*/
@Service
@Slf4j
public class UserInfoServiceImpl extends ServiceImpl<UserInfoMapper, UserInfo>
    implements UserInfoService {

    /** 登录失败限流：15 分钟窗口内失败满 5 次后锁定（Redis 故障时放行，登录主链路不依赖限流可用性） */
    private static final int MAX_LOGIN_FAILURES = 5;
    /** LOGINFAILWINDOWMINUTES */
    private static final long LOGIN_FAIL_WINDOW_MINUTES = 15;
    /** LOGINFAILKEYPREFIX */
    private static final String LOGIN_FAIL_KEY_PREFIX = "loginfail:";


    /** Redis模板 */
    @Resource
    private RedisTemplate<String, Object> redisTemplate;

    /** 文件工具类 */
    @Resource
    private FileUtil fileUtil;

    /** 作者信息映射器 */
    @Resource
    private AuthorInfoMapper authorInfoMapper;

    /** C5 头像上限：2MB（与封面同款） */
    private static final long MAX_AVATAR_BYTES = 2L * 1024 * 1024;
    /** AVATAREXTENSIONS集合 */
    private static final java.util.Set<String> AVATAR_EXTENSIONS = java.util.Set.of("jpg", "jpeg", "png", "webp");
    /** AVATARCONTENTTYPES集合 */
    private static final java.util.Set<String> AVATAR_CONTENT_TYPES =
            java.util.Set.of("image/jpeg", "image/png", "image/webp");

    /** JWT工具类 */
    private final JwtUtils jwtUtils;

    public UserInfoServiceImpl(JwtUtils jwtUtils) {
        this.jwtUtils = jwtUtils;
    }

    @Override
    public Map<String, Object> userLogin(UserLoginRequest userLoginRequest) {
        if (StringUtils.isAnyBlank(userLoginRequest.getAccount(),userLoginRequest.getPassword())) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR,"账号或密码不能为空");
        }

        String account = userLoginRequest.getAccount();
        String password = userLoginRequest.getPassword();
        assertLoginNotLocked(account);
        verify(account,password);

        // 验证用户是否存在
        LambdaQueryWrapper<UserInfo> userLambdaQueryWrapper = new LambdaQueryWrapper<>();
        userLambdaQueryWrapper.eq(UserInfo::getUsername, account);
        UserInfo user = this.getOne(userLambdaQueryWrapper);
        // 账号不存在与密码错误使用同一提示，避免账号枚举
        if (user == null) {
            recordLoginFailure(account);
            throw new BusinessException(ErrorCode.PASSWORD_ERROR, "账号或密码错误");
        }
//        如果用户存在，验证密码
        boolean b = PasswordUtil.verifyPassword(password, user.getPassword());
        if (!b) {
            recordLoginFailure(account);
            throw new BusinessException(ErrorCode.PASSWORD_ERROR, "账号或密码错误");
        }
        clearLoginFailures(account);
        HashMap<String, Object> claims = new HashMap<>();
        claims.put("userId", user.getId());
        // 生成短期access_token
        String accessToken = jwtUtils.generateJwt(claims);

        // 长期长期refresh_token
        String refreshToken = UUID.randomUUID().toString();

        // 存入 Redis 并设置过期时间（7天）
        String refreshTokenKey = "refresh_token:" + refreshToken;
        String userRefreshTokensKey = "user:refresh_tokens:" + user.getId();

        redisTemplate.opsForValue().set(refreshTokenKey, user.getId(), 7, TimeUnit.DAYS);
        redisTemplate.opsForSet().add(userRefreshTokensKey, refreshToken);
        redisTemplate.expire(userRefreshTokensKey, 7, TimeUnit.DAYS);

        // 改成使用token缓存
        Map<String, Object> userInfo = new HashMap<>();

        userInfo.put("access_token",accessToken);
        userInfo.put("userId", user.getId());
        userInfo.put("refresh_token", refreshToken);
        return userInfo;
    }

    /** 限流前置检查：窗口内失败次数已达上限则直接拒绝（不进入查库/验密，省去 bcrypt 成本放大）；
     *  Redis 不可用时放行（限流是防刷层，不应成为登录单点）。 */
    private void assertLoginNotLocked(String account) {
        try {
            Object value = redisTemplate == null ? null
                    : redisTemplate.opsForValue().get(LOGIN_FAIL_KEY_PREFIX + account);
            if (value == null) {
                return;
            }
            long failures = Long.parseLong(String.valueOf(value));
            ThrowsUtils.throwIf(failures >= MAX_LOGIN_FAILURES, ErrorCode.TOO_MANY_REQUESTS,
                    "登录失败次数过多，请" + LOGIN_FAIL_WINDOW_MINUTES + "分钟后重试");
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("登录限流检查失败（放行）: account={}, error={}", account, e.getMessage());
        }
    }

    /** 记录一次登录失败（计数窗口首次写入时设置过期） */
    private void recordLoginFailure(String account) {
        try {
            if (redisTemplate == null) {
                return;
            }
            String key = LOGIN_FAIL_KEY_PREFIX + account;
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redisTemplate.expire(key, LOGIN_FAIL_WINDOW_MINUTES, TimeUnit.MINUTES);
            }
        } catch (Exception e) {
            log.warn("登录失败计数失败（放行）: account={}, error={}", account, e.getMessage());
        }
    }

    /** 登录成功清零失败计数 */
    private void clearLoginFailures(String account) {
        try {
            if (redisTemplate != null) {
                redisTemplate.delete(LOGIN_FAIL_KEY_PREFIX + account);
            }
        } catch (Exception e) {
            log.warn("登录失败计数清理失败（放行）: account={}, error={}", account, e.getMessage());
        }
    }

    /**
     * 用户注册
     * @param userRegisterRequest 注册参数
     * @return 用户 id
     */
    @Transactional
    @Override
    public Long userRegister(UserRegisterRequest userRegisterRequest) {
        if (StringUtils.isAnyBlank(userRegisterRequest.getAccount(),userRegisterRequest.getPassword(),userRegisterRequest.getCheckPassword())) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR,"账号或密码不能为空");
        }

        if (!Objects.equals(userRegisterRequest.getCheckPassword(), userRegisterRequest.getPassword())) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR,"密码与验证密码不一致");
        }

        // 账号密码校验
        String account = userRegisterRequest.getAccount();
        String password = userRegisterRequest.getPassword();
        verify(account,password);

        UserInfo existing = this.getOne(new LambdaQueryWrapper<UserInfo>()
                .eq(UserInfo::getUsername, account));
        // DEF-13：注册失败对外统一文案，不泄露账号是否已存在（防枚举）
        ThrowsUtils.throwIf(existing != null, ErrorCode.PARAMS_ERROR, "注册失败，请更换账号或稍后重试");

        // 密码加密
        String safePassword = PasswordUtil.encryptPassword(password);

        UserInfo user = new UserInfo();
        user.setUsername(account);
        user.setPassword(safePassword);
        // PG 的 create_time NOT NULL 且显式 null 会覆盖列默认值，这里必须显式赋值
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        user.setCreateTime(now);
        user.setUpdateTime(now);
        try {
            this.save(user);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 并发注册撞唯一键与「账号已存在」同文案，外部无法区分（DEF-13）
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "注册失败，请更换账号或稍后重试");
        }
        return user.getId();
    }

    @Override
    public Map<String, String> refreshToken(Map<String, String> payload) {
        String oldRefreshToken = payload == null ? null : payload.get("refreshToken");
        ThrowsUtils.throwIf(StringUtils.isBlank(oldRefreshToken), ErrorCode.NOT_LOGIN_ERROR);

        // 原子消费旧令牌（GETDEL）：同一令牌并发刷新时只有一个请求能换到新令牌，
        // 杜绝"先查后删"窗口内的双花（多标签页/重试风暴曾实测 5 并发 4 成功）。
        String refreshTokenKey = "refresh_token:" + oldRefreshToken;
        Object userId = redisTemplate.opsForValue().getAndDelete(refreshTokenKey);
        ThrowsUtils.throwIf(CommonHandle.isNull(userId), ErrorCode.NOT_LOGIN_ERROR);

        // 生成新的 access_token
        HashMap<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        String newAccessToken = jwtUtils.generateJwt(claims);

        // 生成新的 refresh_token
        String newRefreshToken = UUID.randomUUID().toString();

        String newRefreshTokenKey = "refresh_token:" + newRefreshToken;
        String userRefreshTokensKey = "user:refresh_tokens:" + userId;

        // 存入 Redis；旧令牌已被 getAndDelete 原子消费，这里仅把旧成员从用户集合摘掉防堆积
        redisTemplate.opsForValue().set(newRefreshTokenKey, userId, 7, TimeUnit.DAYS);
        redisTemplate.opsForSet().add(userRefreshTokensKey, newRefreshToken);
        redisTemplate.opsForSet().remove(userRefreshTokensKey, oldRefreshToken);
        redisTemplate.expire(userRefreshTokensKey, 7, TimeUnit.DAYS);
        HashMap<String, String> map = new HashMap<>();
        map.put("access_token", newAccessToken);
        map.put("refresh_token", newRefreshToken);
        map.put("userId", String.valueOf(userId));
        return map;
    }

    @Override
    public void logout(String authHeader) {
        String accessToken = authHeader.substring(7); // Bearer xxx
        String userId = jwtUtils.getUserIdFromToken(accessToken);

        revokeAllRefreshTokens(userId);
        blacklistAccessToken(accessToken);
    }

    /** 当前 access token 进黑名单（登出/改密/删号共用，30 分钟即其最大剩余有效期）；Redis 故障只记警告 */
    private void blacklistAccessToken(String accessToken) {
        if (redisTemplate == null || accessToken == null || accessToken.isBlank()) {
            return;
        }
        try {
            redisTemplate.opsForValue().set("blacklist:access_token:" + accessToken.trim(), "revoked", 30, TimeUnit.MINUTES);
        } catch (Exception e) {
            log.warn("当前 access_token 拉黑失败: userScoped, error={}", e.getMessage());
        }
    }

    /** 从 Authorization 头取 access token 并拉黑（头缺失/非 Bearer 时跳过，改密/删号的旧会话至多活剩余有效期） */
    private void blacklistCurrentAccessToken(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return;
        }
        blacklistAccessToken(authHeader.substring("Bearer ".length()));
    }

    /** 撤销该用户全部 Refresh Token（登出与改密共用）；Redis 不可用时只记警告，不反噬主流程 */
    private void revokeAllRefreshTokens(Object userId) {
        if (redisTemplate == null) {
            return;
        }
        try {
            String userRefreshTokensKey = "user:refresh_tokens:" + userId;
            Set<Object> tokens = redisTemplate.opsForSet().members(userRefreshTokensKey);
            if (tokens != null && !tokens.isEmpty()) {
                for (Object token : tokens) {
                    redisTemplate.delete("refresh_token:" + token);
                }
            }
            redisTemplate.delete(userRefreshTokensKey);
        } catch (Exception e) {
            log.warn("撤销用户 Refresh Token 失败: userId={}, error={}", userId, e.getMessage());
        }
    }

    @Override
    public UserProfileVo getCurrentUserProfile() {
        UserInfo user = requireCurrentUser();
        return toProfileVo(user);
    }

    @Override
    public UserProfileVo updateUserProfile(UserProfileUpdateRequest request) {
        ThrowsUtils.throwIf(CommonHandle.isNull(request), ErrorCode.PARAMS_ERROR);
        UserInfo user = requireCurrentUser();

        if (request.getNickName() != null) {
            int nickLen = StringUtils.length(request.getNickName().trim());
            ThrowsUtils.throwIf(nickLen < 1 || nickLen > 20, ErrorCode.PARAMS_ERROR, "昵称长度须为 1-20 字");
            // DEF-15：纯文本字段统一拒绝 <> 标记字符（与书名策略一致）
            PlainTextGuard.requireNoMarkup(request.getNickName().trim(), "昵称");
            user.setNickName(request.getNickName().trim());
        }
        if (request.getUserSex() != null) {
            ThrowsUtils.throwIf(request.getUserSex() != 0 && request.getUserSex() != 1,
                    ErrorCode.PARAMS_ERROR, "性别取值仅支持 0-男 / 1-女");
            user.setUserSex(request.getUserSex());
        }

        boolean updated = this.updateById(user);
        ThrowsUtils.throwIf(!updated, ErrorCode.SYSTEM_ERROR, "资料更新失败");
        return toProfileVo(this.getById(user.getId()));
    }

    @Override
    @Transactional
    public void changePassword(UserChangePasswordRequest request, String authHeader) {
        ThrowsUtils.throwIf(CommonHandle.isNull(request), ErrorCode.PARAMS_ERROR, "修改密码参数不能为空");
        ThrowsUtils.throwIf(StringUtils.isAnyBlank(request.getOldPassword(), request.getNewPassword(),
                request.getCheckPassword()), ErrorCode.PARAMS_ERROR, "旧密码、新密码与确认密码不能为空");
        ThrowsUtils.throwIf(!Objects.equals(request.getNewPassword(), request.getCheckPassword()),
                ErrorCode.PARAMS_ERROR, "两次输入的新密码不一致");

        UserInfo user = requireCurrentUser();
        // 与登录共用失败限流：防已登录会话被盗后暴力试旧密码
        assertLoginNotLocked(user.getUsername());
        if (!PasswordUtil.verifyPassword(request.getOldPassword(), user.getPassword())) {
            recordLoginFailure(user.getUsername());
            throw new BusinessException(ErrorCode.PASSWORD_ERROR, "旧密码错误");
        }

        int newLen = StringUtils.length(request.getNewPassword());
        ThrowsUtils.throwIf(newLen < 6 || newLen > 64, ErrorCode.PARAMS_ERROR, "新密码长度须为 6-64 位");
        // DEF-05：弱口令策略与注册共用，改密不得绕过（123456 等常见口令一律拒绝）
        PasswordPolicy.requireAcceptable(user.getUsername(), request.getNewPassword());
        ThrowsUtils.throwIf(PasswordUtil.verifyPassword(request.getNewPassword(), user.getPassword()),
                ErrorCode.PARAMS_ERROR, "新密码不能与旧密码相同");

        UserInfo patch = new UserInfo();
        patch.setId(user.getId());
        patch.setPassword(PasswordUtil.encryptPassword(request.getNewPassword()));
        patch.setUpdateTime(java.time.LocalDateTime.now());
        ThrowsUtils.throwIf(!this.updateById(patch), ErrorCode.SYSTEM_ERROR, "密码修改失败");

        clearLoginFailures(user.getUsername());
        // 改密即全端下线：旧 Refresh Token 全撤销 + 当前 access token 拉黑，逼迫所有设备用新密码重新登录
        revokeAllRefreshTokens(user.getId());
        blacklistCurrentAccessToken(authHeader);
    }

    @Override
    public UserProfileVo uploadAvatar(MultipartFile file) {
        UserInfo user = requireCurrentUser();
        ThrowsUtils.throwIf(file == null || file.isEmpty(), ErrorCode.PARAMS_ERROR, "头像文件不能为空");
        ThrowsUtils.throwIf(file.getSize() > MAX_AVATAR_BYTES, ErrorCode.PARAMS_ERROR, "头像大小不能超过 2MB");
        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        int dot = filename.lastIndexOf('.');
        String extension = dot >= 0 ? filename.substring(dot + 1).toLowerCase(java.util.Locale.ROOT) : "";
        ThrowsUtils.throwIf(!AVATAR_EXTENSIONS.contains(extension), ErrorCode.PARAMS_ERROR,
                "头像仅支持 jpg、png、webp 格式");
        String contentType = file.getContentType() == null ? "" : file.getContentType().toLowerCase(java.util.Locale.ROOT);
        ThrowsUtils.throwIf(!AVATAR_CONTENT_TYPES.contains(contentType), ErrorCode.PARAMS_ERROR,
                "头像类型不受支持，仅支持 jpg、png、webp 图片");
        // DEF-09：魔数 + 可解码校验，jpg/png 重编码落库（剥离附加数据），杜绝纯文本改名图片入库
        byte[] sanitized;
        try {
            sanitized = ImageGuard.sanitize(file.getBytes(), extension);
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "头像文件读取失败");
        }

        String oldPhoto = user.getUserPhoto();
        String newPhoto = fileUtil.upload(sanitized, "avatar." + extension, contentType);
        UserInfo patch = new UserInfo();
        patch.setId(user.getId());
        patch.setUserPhoto(newPhoto);
        patch.setUpdateTime(java.time.LocalDateTime.now());
        if (!this.updateById(patch)) {
            deleteAvatarObjectQuietly(newPhoto);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "头像更新失败");
        }
        if (oldPhoto != null && !oldPhoto.isBlank()) {
            deleteAvatarObjectQuietly(oldPhoto);
        }
        user.setUserPhoto(newPhoto);
        return toProfileVo(user);
    }

    /** 删除头像对象 */
    private void deleteAvatarObjectQuietly(String url) {
        try {
            fileUtil.deleteByUrl(url);
        } catch (RuntimeException e) {
            log.warn("头像对象清理失败: url={}, error={}", url, e.getMessage());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteAccount(String password, String authHeader) {
        ThrowsUtils.throwIf(StringUtils.isBlank(password), ErrorCode.PARAMS_ERROR, "请输入当前密码");
        UserInfo user = requireCurrentUser();
        assertLoginNotLocked(user.getUsername());
        if (!PasswordUtil.verifyPassword(password, user.getPassword())) {
            recordLoginFailure(user.getUsername());
            throw new BusinessException(ErrorCode.PASSWORD_ERROR, "当前密码错误");
        }
        clearLoginFailures(user.getUsername());

        // 匿名化置空必须走 Wrapper（MP 默认跳过 null 列）：账号名/昵称/头像/性别清空，
        // 密码重置为随机哈希（旧密不可再登录）、余额清零；已发布作品保留，挂匿名作者名下
        String randomPassword = UUID.randomUUID().toString();
        boolean updated = this.update(new LambdaUpdateWrapper<UserInfo>()
                .eq(UserInfo::getId, user.getId())
                .set(UserInfo::getUsername, "deleted_" + user.getId())
                .set(UserInfo::getNickName, "已注销用户")
                .set(UserInfo::getPassword, PasswordUtil.encryptPassword(randomPassword))
                .set(UserInfo::getUserPhoto, null)
                .set(UserInfo::getUserSex, null)
                .set(UserInfo::getAccountBalance, 0L)
                .set(UserInfo::getUpdateTime, java.time.LocalDateTime.now()));
        ThrowsUtils.throwIf(!updated, ErrorCode.SYSTEM_ERROR, "账号注销失败");

        if (authorInfoMapper != null) {
            AuthorInfo author = authorInfoMapper.selectOne(new LambdaQueryWrapper<AuthorInfo>()
                    .eq(AuthorInfo::getUserId, user.getId()));
            if (author != null) {
                authorInfoMapper.update(new LambdaUpdateWrapper<AuthorInfo>()
                        .eq(AuthorInfo::getId, author.getId())
                        .set(AuthorInfo::getPenName, "已注销作者")
                        .set(AuthorInfo::getInviteCode, null)
                        .set(AuthorInfo::getEmail, null)
                        .set(AuthorInfo::getTelPhone, null)
                        .set(AuthorInfo::getChatAccount, null)
                        .set(AuthorInfo::getUpdateTime, new java.util.Date()));
            }
        }
        revokeAllRefreshTokens(user.getId());
        blacklistCurrentAccessToken(authHeader);
    }

    /**
     * 从登录态解析当前用户，未登录或用户不存在时抛错
     */
    private UserInfo requireCurrentUser() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        UserInfo user = this.getById(userId);
        ThrowsUtils.throwIf(user == null, ErrorCode.NOT_FOUND_ERROR, "用户不存在");
        return user;
    }

    /**
     * 实体转个人资料 VO（过滤密码等敏感字段）
     */
    private UserProfileVo toProfileVo(UserInfo user) {
        UserProfileVo vo = new UserProfileVo();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setNickName(user.getNickName());
        vo.setUserPhoto(user.getUserPhoto());
        vo.setUserSex(user.getUserSex());
        vo.setAccountBalance(user.getAccountBalance());
        vo.setCreateTime(user.getCreateTime());
        return vo;
    }


    /**
     * 账户密码校验
     * @param account 账户
     * @param password 密码
     */
    private static void verify(String account, String password) {
        // 账号校验：长度 1-20（原实现 `<0 && >20` 恒为 false，存在校验失效 bug）
        int accountLen = StringUtils.length(account);
        if (accountLen < 1 || accountLen > 20) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "账号不符合");
        }

        // 密码校验：长度 6-64（原实现误用账号长度变量判断上限）
        int passwordLen = StringUtils.length(password);
        if (passwordLen < 6 || passwordLen > 64) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "密码不符合");
        }
        // DEF-05：弱口令策略（常见弱口令/纯数字/连续重复模式/与用户名相同）
        PasswordPolicy.requireAcceptable(account, password);
    }
}
