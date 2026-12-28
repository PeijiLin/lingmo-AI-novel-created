package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.creation.service.impl.NovelAICreationService;
import org.apache.commons.lang3.StringUtils;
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

    public NovelAICreationController(NovelAICreationService aiCreationService, BookOwnershipService ownership) {
        this.aiCreationService = aiCreationService;
        this.ownership = ownership;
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
        return aiCreationService.createContent(request);
    }
}
