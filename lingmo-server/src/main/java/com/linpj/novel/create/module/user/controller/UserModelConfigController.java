package com.linpj.novel.create.module.user.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest;
import com.linpj.novel.create.module.user.pojo.UserModelConfigUpsertRequest;
import com.linpj.novel.create.module.user.pojo.UserModelConfigVo;
import com.linpj.novel.create.module.user.service.UserModelConfigService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 用户自配大模型接口（登录态，路径不含 userId，身份只认登录态）。
 * 实际路径为 /api/user/model-configs（叠加全局 context-path /api，与 /user/me 同款）。
 */
@RestController
@RequestMapping("/user/model-configs")
public class UserModelConfigController {

    /** 服务 */
    private final UserModelConfigService service;

    public UserModelConfigController(UserModelConfigService service) {
        this.service = service;
    }

    /** 四档配置总览（未配档位 configured=false，前端展示为平台默认）。 */
    @GetMapping
    public BaseResponse<List<UserModelConfigVo>> list() {
        return ResultUtils.success(service.listForUser(currentUserId()));
    }

    /** 自配能力状态（DEF-03 前端预检：未启用时前端置灰配置入口）。 */
    @GetMapping("/status")
    public BaseResponse<UserModelConfigService.FeatureStatus> status() {
        return ResultUtils.success(service.featureStatus());
    }

    /** 按档位保存（apiKey 留空表示保持已存 Key）。 */
    @PutMapping("/{tier}")
    public BaseResponse<UserModelConfigVo> upsert(@PathVariable String tier,
                                                  @RequestBody UserModelConfigUpsertRequest request) {
        return ResultUtils.success(service.upsertForUser(currentUserId(), tier, request));
    }

    /** 删除某档位配置（恢复平台默认）。 */
    @DeleteMapping("/{tier}")
    public BaseResponse<Void> delete(@PathVariable String tier) {
        service.deleteForUser(currentUserId(), tier);
        return ResultUtils.success(null);
    }

    /** 测试连接（可测未保存草稿），不落库。 */
    @PostMapping("/test")
    public BaseResponse<UserModelConfigService.TestResult> test(@RequestBody UserModelConfigTestRequest request) {
        return ResultUtils.success(service.testConnection(currentUserId(), request));
    }

    /** 当前用户ID */
    private Long currentUserId() {
        return UserStatusContext.getCurrentUserId();
    }
}
