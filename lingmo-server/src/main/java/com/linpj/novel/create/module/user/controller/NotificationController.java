package com.linpj.novel.create.module.user.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.user.entity.UserNotification;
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

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Data
    public static class UnreadCountResult implements Serializable {
        private long count;
    }

    private Long requireCurrentUserId() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        return userId;
    }

    @GetMapping
    public BaseResponse<List<UserNotification>> list(
            @RequestParam(value = "limit", required = false) Integer limit) {
        int size = limit == null ? 30 : limit;
        return ResultUtils.success(notificationService.listMine(requireCurrentUserId(), size));
    }

    @GetMapping("/unread-count")
    public BaseResponse<UnreadCountResult> unreadCount() {
        UnreadCountResult result = new UnreadCountResult();
        result.setCount(notificationService.unreadCount(requireCurrentUserId()));
        return ResultUtils.success(result);
    }

    @PutMapping("/{id}/read")
    public BaseResponse<Boolean> markRead(@PathVariable("id") Long id) {
        return ResultUtils.success(notificationService.markRead(requireCurrentUserId(), id));
    }

    @PutMapping("/read-all")
    public BaseResponse<Long> markAllRead() {
        return ResultUtils.success(notificationService.markAllRead(requireCurrentUserId()));
    }
}
