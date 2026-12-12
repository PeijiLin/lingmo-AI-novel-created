package com.linpj.novel.create.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.mapper.novel.PasswordResetRequestMapper;
import com.linpj.novel.create.mapper.novel.UserInfoMapper;
import com.linpj.novel.create.pojo.entity.PasswordResetRequest;
import com.linpj.novel.create.pojo.entity.UserInfo;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.UUID;

/**
 * 找回密码申请单服务（T6 降级版）：无邮件通道时接受匿名申请、管理员线下处理。
 *
 * <p>防枚举纪律：apply 恒返回申请编号，账号不存在时不落库也不报错，
 * 响应与真实申请不可区分；statusOf 对不存在编号恒回 UNKNOWN。
 */
@Service
public class PasswordResetService {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_PROCESSED = "PROCESSED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_UNKNOWN = "UNKNOWN";

    private final PasswordResetRequestMapper requestMapper;
    private final UserInfoMapper userInfoMapper;

    public PasswordResetService(PasswordResetRequestMapper requestMapper, UserInfoMapper userInfoMapper) {
        this.requestMapper = requestMapper;
        this.userInfoMapper = userInfoMapper;
    }

    /** 提交申请：真实账号且无待处理单才落库；已存在待处理单直接返回其编号便于追踪。 */
    public String apply(String username, String contact) {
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
            return pending.getRequestNo();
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
            // 终审 Minor：并发提交由部分唯一索引拦下，回查既有待处理单返回其编号
            PasswordResetRequest raced = requestMapper.selectOne(new LambdaQueryWrapper<PasswordResetRequest>()
                    .eq(PasswordResetRequest::getUsername, account)
                    .eq(PasswordResetRequest::getStatus, STATUS_PENDING)
                    .orderByDesc(PasswordResetRequest::getCreateTime)
                    .last("LIMIT 1"));
            return raced != null && raced.getRequestNo() != null ? raced.getRequestNo() : requestNo;
        }
        return requestNo;
    }

    /** 按申请编号查处理状态；查不到恒回 UNKNOWN（不泄露账号是否存在）。 */
    public String statusOf(String requestNo) {
        if (requestNo == null || requestNo.isBlank()) {
            return STATUS_UNKNOWN;
        }
        PasswordResetRequest row = requestMapper.selectOne(new LambdaQueryWrapper<PasswordResetRequest>()
                .eq(PasswordResetRequest::getRequestNo, requestNo.trim())
                .last("LIMIT 1"));
        return row == null ? STATUS_UNKNOWN : row.getStatus();
    }
}
