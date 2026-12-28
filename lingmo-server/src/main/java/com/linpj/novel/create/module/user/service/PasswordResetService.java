package com.linpj.novel.create.module.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.user.mapper.PasswordResetRequestMapper;
import com.linpj.novel.create.module.user.mapper.UserInfoMapper;
import com.linpj.novel.create.module.user.pojo.PasswordResetRequest;
import com.linpj.novel.create.module.user.pojo.UserInfo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 找回密码申请单服务（T6 降级版）：无邮件通道时接受匿名申请、管理员线下处理。
 *
 * <p>防枚举纪律：apply 恒返回申请编号，账号不存在时不落库也不报错，
 * 响应与真实申请不可区分；statusOf 对不存在编号恒回 UNKNOWN。
 */
@Service
@Slf4j
public class PasswordResetService {

    /** STATUSPENDING */
    public static final String STATUS_PENDING = "PENDING";
    /** STATUSPROCESSED */
    public static final String STATUS_PROCESSED = "PROCESSED";
    /** STATUSREJECTED */
    public static final String STATUS_REJECTED = "REJECTED";
    /** STATUSUNKNOWN */
    public static final String STATUS_UNKNOWN = "UNKNOWN";

    /** 同 IP 每分钟申请上限（防枚举扫描）与状态查询上限（防轮询刷库） */
    private static final long APPLY_IP_LIMIT_PER_MINUTE = 5;
    /** STATUSIPLIMITMINUTE */
    private static final long STATUS_IP_LIMIT_PER_MINUTE = 30;

    /** 请求映射器 */
    private final PasswordResetRequestMapper requestMapper;
    /** 用户信息映射器 */
    private final UserInfoMapper userInfoMapper;
    /** Redis模板 */
    private final StringRedisTemplate redisTemplate;

    public PasswordResetService(PasswordResetRequestMapper requestMapper, UserInfoMapper userInfoMapper,
                                StringRedisTemplate redisTemplate) {
        this.requestMapper = requestMapper;
        this.userInfoMapper = userInfoMapper;
        this.redisTemplate = redisTemplate;
    }

    /** 同 IP 窗口限频（Redis 固定窗口，故障放行，与登录限流同一取舍）；ip 为空跳过计数。 */
    private void assertIpWithinLimit(String action, String clientIp, long limitPerMinute) {
        if (clientIp == null || clientIp.isBlank() || redisTemplate == null) {
            return;
        }
        try {
            String key = "pwd_reset_rate:" + action + ":" + clientIp.trim();
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redisTemplate.expire(key, 1, TimeUnit.MINUTES);
            }
            if (count != null && count > limitPerMinute) {
                throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "操作过于频繁，请稍后再试");
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("找回密码限流计数失败（放行）: action={}, error={}", action, e.getMessage());
        }
    }

    /**
     * 提交申请：真实账号且无待处理单才落库。恒返回本次新生成的随机编号——
     * 已存在待处理单、并发撞键、账号不存在都回同一形态的新号，绝不回存量编号（防枚举）。
     */
    public String apply(String username, String contact, String clientIp) {
        assertIpWithinLimit("apply", clientIp, APPLY_IP_LIMIT_PER_MINUTE);
        String requestNo = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        if (username == null || username.isBlank()) {
            return requestNo;
        }
        String account = username.trim();
        UserInfo user = userInfoMapper.selectOne(new LambdaQueryWrapper<UserInfo>()
                .eq(UserInfo::getUsername, account)
                .last("LIMIT 1"));
        if (user == null) {
            return requestNo;
        }
        PasswordResetRequest pending = requestMapper.selectOne(new LambdaQueryWrapper<PasswordResetRequest>()
                .eq(PasswordResetRequest::getUsername, account)
                .eq(PasswordResetRequest::getStatus, STATUS_PENDING)
                .last("LIMIT 1"));
        if (pending != null) {
            return requestNo;
        }
        PasswordResetRequest row = new PasswordResetRequest();
        row.setRequestNo(requestNo);
        row.setUsername(account);
        row.setContact(contact == null || contact.isBlank() ? null : contact.trim());
        row.setStatus(STATUS_PENDING);
        row.setCreateTime(new Date());
        try {
            requestMapper.insert(row);
        } catch (DuplicateKeyException e) {
            // 并发提交由部分唯一索引拦下：仍回本次新号（回查存量编号会重新引入枚举信号）
            return requestNo;
        }
        return requestNo;
    }

    /** 按申请编号查处理状态；查不到恒回 UNKNOWN（不泄露账号是否存在）。 */
    public String statusOf(String requestNo, String clientIp) {
        assertIpWithinLimit("status", clientIp, STATUS_IP_LIMIT_PER_MINUTE);
        if (requestNo == null || requestNo.isBlank()) {
            return STATUS_UNKNOWN;
        }
        PasswordResetRequest row = requestMapper.selectOne(new LambdaQueryWrapper<PasswordResetRequest>()
                .eq(PasswordResetRequest::getRequestNo, requestNo.trim())
                .last("LIMIT 1"));
        return row == null ? STATUS_UNKNOWN : row.getStatus();
    }
}
