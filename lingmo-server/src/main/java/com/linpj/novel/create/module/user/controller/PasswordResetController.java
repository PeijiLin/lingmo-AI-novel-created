package com.linpj.novel.create.module.user.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.user.service.PasswordResetService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.Serializable;

/**
 * 找回密码申请单（T6 降级版）：匿名提交 + 编号查状态，公开端点（见 WebMvcConfig 白名单）。
 * 实际重置由运维按 sql/password_reset_requests.sql 头注释手册线下执行。
 */
@RestController
@RequestMapping("/user/password-reset")
public class PasswordResetController {

    /** 密码重置服务 */
    private final PasswordResetService passwordResetService;

    public PasswordResetController(PasswordResetService passwordResetService) {
        this.passwordResetService = passwordResetService;
    }

    /** 应用请求类 */
    @Data
    public static class ApplyRequest implements Serializable {
        /** username */
        private String username;
        /** contact */
        private String contact;
    }

    /** 应用结果 */
    @Data
    public static class ApplyResult implements Serializable {
        /** 请求无 */
        private String requestNo;
    }

    /** 状态结果 */
    @Data
    public static class StatusResult implements Serializable {
        /** 状态 */
        private String status;
    }

    /** 应用 */
    @PostMapping("/apply")
    public BaseResponse<ApplyResult> apply(@RequestBody ApplyRequest request, HttpServletRequest httpRequest) {
        ThrowsUtils.throwIf(request == null || StringUtils.isBlank(request.getUsername()),
                ErrorCode.PARAMS_ERROR, "请输入账号");
        ThrowsUtils.throwIf(request.getContact() != null && request.getContact().trim().length() > 100,
                ErrorCode.PARAMS_ERROR, "联系方式过长");
        ApplyResult result = new ApplyResult();
        result.setRequestNo(passwordResetService.apply(request.getUsername(), request.getContact(),
                httpRequest == null ? null : httpRequest.getRemoteAddr()));
        return ResultUtils.success(result);
    }

    /** 状态 */
    @GetMapping("/status/{requestNo}")
    public BaseResponse<StatusResult> status(@PathVariable("requestNo") String requestNo,
                                             HttpServletRequest httpRequest) {
        StatusResult result = new StatusResult();
        result.setStatus(passwordResetService.statusOf(requestNo,
                httpRequest == null ? null : httpRequest.getRemoteAddr()));
        return ResultUtils.success(result);
    }
}
