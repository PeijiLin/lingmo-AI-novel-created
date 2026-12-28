package com.linpj.novel.create.module.kb.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.kb.pojo.KnowledgeBaseDto;
import com.linpj.novel.create.module.kb.pojo.KnowledgeBasePageRequest;
import com.linpj.novel.create.module.kb.pojo.KnowledgeBase;
import com.linpj.novel.create.module.kb.pojo.NovelKbSource;
import com.linpj.novel.create.module.kb.pojo.KnowledgeBaseVo;
import com.linpj.novel.create.module.kb.service.KnowledgeBaseService;
import com.linpj.novel.create.common.utils.AiKeyProbe;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * @author HL
 */
@RestController
@RequestMapping("/knowledgeBase")
public class KnowledgeBaseController {

    /** 知识基础服务 */
    private final KnowledgeBaseService knowledgeBaseService;

    /** AI Key 只用于能力探测（QA #10），响应里永不回显 key 或配置文件名 */
    @Value("${spring.ai.openai.chat.api-key:}")
    private String chatApiKey;

    /** 嵌入向量API键 */
    @Value("${spring.ai.openai.embedding.api-key:}")
    private String embeddingApiKey;

    @Autowired
    public KnowledgeBaseController(KnowledgeBaseService knowledgeBaseService) {
        this.knowledgeBaseService = knowledgeBaseService;
    }

    /**
     * 添加知识库
     * @return
     */
    @PostMapping("/add")
    public BaseResponse<Long> addKnowledgeBase(@RequestBody KnowledgeBaseDto knowledgeBaseDto) {
        ThrowsUtils.throwIf(knowledgeBaseDto == null, ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(knowledgeBaseService.addKnowledgeBase(knowledgeBaseDto));
    }

    /** 页面知识基础 */
    @PostMapping("/page")
    public BaseResponse<Page<KnowledgeBaseVo>> pageKnowledgeBase(@RequestBody KnowledgeBasePageRequest pageRequest) {
        return ResultUtils.success(knowledgeBaseService.pageKnowledgeBase(pageRequest));
    }

    /**
     * 删除知识库（前端以 POST 传 body {id}）：级联清理本书素材 / 块 / 向量
     */
    @PostMapping("/remove")
    public BaseResponse removeKnowledgeBase(@RequestBody Map<String, Object> payload) {
        Long id = payload == null ? null : toLong(payload.get("id"));
        if (id == null || id <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        knowledgeBaseService.removeKnowledgeBaseCascade(id);
        return ResultUtils.success(null, "删除成功");
    }

    /** 本书素材来源清单（novel_kb_source） */
    @GetMapping("/{bookId}/sources")
    public BaseResponse<List<NovelKbSource>> listSources(@PathVariable Long bookId) {
        return ResultUtils.success(knowledgeBaseService.listSources(bookId));
    }

    /** 删除单个素材（级联清 chunk + 向量） */
    @PostMapping("/source/remove")
    public BaseResponse removeSource(@RequestBody Map<String, Object> payload) {
        Long id = payload == null ? null : toLong(payload.get("id"));
        if (id == null || id <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        knowledgeBaseService.removeSource(id);
        return ResultUtils.success(null, "素材已删除");
    }

    /**
     * AI 能力探测（QA #10）：前端据此在入库前置灰入口，避免用户点了才报技术错。
     * 只返回两个布尔，不暴露 key / base-url / 配置文件名。
     */
    @GetMapping("/capability")
    public BaseResponse<Map<String, Boolean>> capability() {
        return ResultUtils.success(Map.of(
                "chatConfigured", AiKeyProbe.isConfigured(chatApiKey),
                "embeddingConfigured", AiKeyProbe.isConfigured(embeddingApiKey)));
    }

    /** 转换为长整数 */
    private Long toLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        return Long.valueOf(String.valueOf(value));
    }
}
