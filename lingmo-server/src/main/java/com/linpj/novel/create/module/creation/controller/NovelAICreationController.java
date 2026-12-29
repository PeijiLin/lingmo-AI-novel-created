package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.PrecheckVerdict;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.module.creation.service.impl.NovelAICreationService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.util.Map;

/**
 * @author HL
 */
@RestController
@RequestMapping("/api/book/create/ai")
public class NovelAICreationController {

    /** AI创建服务 */
    private final NovelAICreationService aiCreationService;
    /** 所有权 */
    private final BookOwnershipService ownership;
    /** 输入前置防线（与主流水线共用同一注入与约束预检） */
    private final InputGuard inputGuard;
    /** 安全审计服务 */
    private final SafetyAuditService safetyAuditService;

    /** 兼容既有测试装配：不启用前置防线与审计 */
    public NovelAICreationController(NovelAICreationService aiCreationService, BookOwnershipService ownership) {
        this(aiCreationService, ownership, null, null);
    }

    @Autowired
    public NovelAICreationController(NovelAICreationService aiCreationService, BookOwnershipService ownership,
                                     InputGuard inputGuard, SafetyAuditService safetyAuditService) {
        this.aiCreationService = aiCreationService;
        this.ownership = ownership;
        this.inputGuard = inputGuard;
        this.safetyAuditService = safetyAuditService;
    }


    /** 润色内容 */
    @PostMapping(value = "/polish", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> polishContent(@RequestBody AiChatRequest aiChatRequest) {
        ThrowsUtils.throwIf(aiChatRequest == null, ErrorCode.PARAMS_ERROR);
        if (StringUtils.isBlank(aiChatRequest.getCreationType())) {
            aiChatRequest.setCreationType("润色");
        }
        return createForOwnedBook(aiChatRequest);
    }

    /** 激活Inspiration */
    @PostMapping(value = "/activate", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> activateInspiration(@RequestBody AiChatRequest aiChatRequest) {
        ThrowsUtils.throwIf(aiChatRequest == null, ErrorCode.PARAMS_ERROR);
        if (StringUtils.isBlank(aiChatRequest.getCreationType())) {
            aiChatRequest.setCreationType("灵感");
        }
        return createForOwnedBook(aiChatRequest);
    }

    /**
     * 通用 AI 创作接口
     */
    @PostMapping(value = "/create", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> createContent(@RequestBody AiChatRequest aiChatRequest) {
        // 调用服务层
        ThrowsUtils.throwIf(aiChatRequest == null, ErrorCode.PARAMS_ERROR);
        aiChatRequest.setCreationType("续写");
        return createForOwnedBook(aiChatRequest);
    }

    /**
     * 快速续写接口
     */
    @PostMapping(value = "/continue", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> continueWriting(@RequestBody AiChatRequest aiChatRequest) {
        ThrowsUtils.throwIf(aiChatRequest == null, ErrorCode.PARAMS_ERROR);
        aiChatRequest.setCreationType("续写");
        return createForOwnedBook(aiChatRequest);
    }

    /**
     * 生成对话接口
     */
    @PostMapping(value = "/dialogue", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> generateDialogue(@RequestBody AiChatRequest aiChatRequest) {
        ThrowsUtils.throwIf(aiChatRequest == null, ErrorCode.PARAMS_ERROR);
        aiChatRequest.setCreationType("对话");
        return createForOwnedBook(aiChatRequest);
    }

    /** 创建自有书籍 */
    private Flux<String> createForOwnedBook(AiChatRequest request) {
        if (request.getChapterId() == null) {
            ownership.requireOwnedBook(request.getBookId());
        } else {
            ownership.requireChapterInBook(request.getBookId(), request.getChapterId());
        }
        if (inputGuard != null) {
            PrecheckVerdict verdict = inputGuard.precheck(request);
            if (verdict.blocked()) {
                // P1 拒绝：留审计 + 拒绝信息附可行替代（与 CreationPipelineController.validate 同口径）
                if (safetyAuditService != null) {
                    safetyAuditService.record(request.getBookId(), "PRE", verdict.category(), "REJECT",
                            "reason=" + verdict.reason());
                }
                String message = StringUtils.isNotBlank(verdict.suggestion())
                        ? verdict.reason() + "。可行替代：" + verdict.suggestion()
                        : verdict.reason();
                throw new BusinessException(ErrorCode.PARAMS_ERROR, message);
            }
            if (verdict.flagged()) {
                // P2 疑似：放行 + 标记（拦截率/误杀率双指标的观测数据源）
                if (safetyAuditService != null) {
                    safetyAuditService.record(request.getBookId(), "PRE", verdict.category(), "FLAG",
                            "reason=" + verdict.reason());
                }
            }
        }
        return aiCreationService.createContent(request);
    }
}
