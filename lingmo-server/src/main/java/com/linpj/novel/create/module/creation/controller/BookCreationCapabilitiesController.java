package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 整书创作能力上限（前端据此计算默认段长与扩展上限）。
 */
@RestController
@RequestMapping("/books/{bookId}/creation")
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationCapabilitiesController {

    /** MAXPLANEXTENSION */
    private static final int MAX_PLAN_EXTENSION = 30;
    /** 所有权 */
    private final BookOwnershipService ownership;

    /** 最大值章节运行 */
    @Value("${novel.book-creation.max-chapters-per-run:12}")
    private int maxChaptersPerRun = 12;

    /** 是否开启自主导演模式 */
    @Value("${novel.book-creation.autonomous-enabled:false}")
    private boolean autonomousEnabled = false;

    public BookCreationCapabilitiesController(BookOwnershipService ownership) {
        this.ownership = ownership;
    }

    /** capabilities */
    @GetMapping("/capabilities")
    public BaseResponse<Map<String, Object>> capabilities(@PathVariable long bookId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(Map.of(
                "maxChaptersPerRun", Math.max(1, Math.min(30, maxChaptersPerRun)),
                "maxPlanExtension", MAX_PLAN_EXTENSION,
                "autonomousEnabled", autonomousEnabled));
    }
}
