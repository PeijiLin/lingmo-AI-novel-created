package com.linpj.novel.create.module.user.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.user.pojo.UserNotification;
import com.linpj.novel.create.module.user.service.NotificationService;
import lombok.Data;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.Serializable;
import java.util.List;

/**
 * 站内通知（T7）：全部只认登录态本人行；实际路径 /api/user/notifications。
 */
@RestController
@RequestMapping("/user/notifications")
public class NotificationController {

    /** Notification服务 */
    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    /** Unread数量结果 */
    @Data
    public static class UnreadCountResult implements Serializable {
        /** 数量 */
        private long count;
    }

    /** 确保当前用户ID */
    private Long requireCurrentUserId() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        return userId;
    }

    /** 列出 */
    @GetMapping
    public BaseResponse<List<UserNotification>> list(
            @RequestParam(value = "limit", required = false) Integer limit) {
        int size = limit == null ? 30 : limit;
        return ResultUtils.success(notificationService.listMine(requireCurrentUserId(), size));
    }

    /** unread数量 */
    @GetMapping("/unread-count")
    public BaseResponse<UnreadCountResult> unreadCount() {
        UnreadCountResult result = new UnreadCountResult();
        result.setCount(notificationService.unreadCount(requireCurrentUserId()));
        return ResultUtils.success(result);
    }

    /** 标记读取 */
    @PutMapping("/{id}/read")
    public BaseResponse<Boolean> markRead(@PathVariable("id") Long id) {
        return ResultUtils.success(notificationService.markRead(requireCurrentUserId(), id));
    }

    /** 标记全部读取 */
    @PutMapping("/read-all")
    public BaseResponse<Long> markAllRead() {
        return ResultUtils.success(notificationService.markAllRead(requireCurrentUserId()));
    }
}
