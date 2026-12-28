package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.creation.pojo.CreationStageArtifact;
import com.linpj.novel.create.module.creation.pojo.CreationTask;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewDigest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.PrecheckVerdict;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.creation.mapper.CreationStageArtifactMapper;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.util.Map;

/**
 * 多智能体创作管道入口（设计第二节）
 *
 * POST /api/book/create/ai/pipeline            同步模式（SSE stage + content 混合事件流）
 * POST /api/book/create/ai/pipeline/async      异步模式（返回 taskId，进度轮询）
 * GET  /api/book/create/ai/pipeline/task/{id}   异步任务进度查询（轮询）
 *
 * 请求体在 AiChatRequest 基础上增加 mode（FAST/STANDARD/REFINED/PRECISE，默认 FAST）
 * 与 maxRewriteRounds（默认 2，硬上限 3）。
 *
 * 兼容性：现有五个端点（/polish /create /continue /dialogue /activate）不动，老前端零改动。
 *
 * @author HL
 */
@RestController
@RequestMapping("/api/book/create/ai")
public class CreationPipelineController {

    /** 日志 */
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CreationPipelineController.class);

    /** 创建流水线服务 */
    private final CreationPipelineService creationPipelineService;
    /** 创建任务服务 */
    private final CreationTaskService creationTaskService;
    /** 输入守卫 */
    private final InputGuard inputGuard;
    /** 安全审计服务 */
    private final SafetyAuditService safetyAuditService;
    /** 检查点服务 */
    private final NodeCheckpointService checkpointService;
    /** 产物映射器 */
    private final CreationStageArtifactMapper artifactMapper;
    /** 所有权 */
    private final BookOwnershipService ownership;

    public CreationPipelineController(CreationPipelineService creationPipelineService,
                                        CreationTaskService creationTaskService,
                                        InputGuard inputGuard,
                                        SafetyAuditService safetyAuditService,
                                        NodeCheckpointService checkpointService,
                                        CreationStageArtifactMapper artifactMapper,
                                        BookOwnershipService ownership) {
        this.creationPipelineService = creationPipelineService;
        this.creationTaskService = creationTaskService;
        this.inputGuard = inputGuard;
        this.safetyAuditService = safetyAuditService;
        this.checkpointService = checkpointService;
        this.artifactMapper = artifactMapper;
        this.ownership = ownership;
    }

    /**
     * 运行创作管道（同步，SSE 混合事件流：stage + content）
     */
    @PostMapping(value = "/pipeline", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> runPipeline(@RequestBody AiChatRequest request) {
        validate(request);
        return creationPipelineService.run(PipelineRequest.from(request));
    }

    /**
     * 提交异步创作任务（整章/批量生成）：返回 taskId，前端轮询任务进度
     */
    @PostMapping("/pipeline/async")
    public BaseResponse<Long> submitAsyncPipeline(@RequestBody AiChatRequest request) {
        validate(request);
        if (Boolean.TRUE.equals(request.getPreview())) {
            // preview 是同步管道独有语义：异步入口忽略，避免后台任务误当预览执行
            log.warn("异步入口忽略 preview 参数，按正常整章任务执行: bookId={}", request.getBookId());
            request.setPreview(false);
        }
        return ResultUtils.success(creationPipelineService.submitAsyncTask(PipelineRequest.from(request)));
    }

    /**
     * 请求取消任务（协作式）：PENDING 直接落终态 CANCELLED；RUNNING 置 cancel_requested 标记，
     * pipeline 在下一个阶段边界（规划/首写/评审/重写/润色之前）检测后中止并落 CANCELLED，
     * 已产生的阶段产物保留在 artifact 表。返回 false 表示任务已终态/不存在（幂等）。
     */
    @PostMapping("/pipeline/task/{id}/cancel")
    public BaseResponse<Boolean> cancelTask(@PathVariable("id") Long id) {
        ThrowsUtils.throwIf(id == null || id <= 0, ErrorCode.PARAMS_ERROR);
        requireLegacyTask(id);
        return ResultUtils.success(creationTaskService.requestCancel(id));
    }

    /**
     * 查询异步任务进度与用量统计（状态机：PENDING/RUNNING/COMPLETED/FAILED/CANCELLED + token 埋点）
     */
    @GetMapping("/pipeline/task/{id}")
    public BaseResponse<CreationTask> queryTask(@PathVariable("id") Long id) {
        ThrowsUtils.throwIf(id == null || id <= 0, ErrorCode.PARAMS_ERROR);
        CreationTask task = requireLegacyTask(id);
        return ResultUtils.success(task);
    }

    /**
     * 预览生成的章名/简介：读 PLANNING round 1 产物（运行内落档），无产物返回 404 走前端降级。
     * 与 §/pipeline/task/{id} 共用任务存在性校验；老任务没有 preview 标记也能读产物。
     */
    @GetMapping("/pipeline/task/{id}/outline")
    public BaseResponse<ChapterOutline> queryTaskOutline(@PathVariable("id") Long id) {
        ThrowsUtils.throwIf(id == null || id <= 0, ErrorCode.PARAMS_ERROR);
        requireLegacyTask(id);
        CreationStageArtifact record = artifactMapper.selectOne(
                new LambdaQueryWrapper<CreationStageArtifact>()
                        .eq(CreationStageArtifact::getTaskId, id)
                        .eq(CreationStageArtifact::getStage, StageCode.PLANNING.name())
                        .eq(CreationStageArtifact::getRound, 1)
                        .orderByDesc(CreationStageArtifact::getId)
                        .last("LIMIT 1"));
        ThrowsUtils.throwIf(record == null || record.getArtifact() == null,
                ErrorCode.NOT_FOUND_ERROR, "大纲产物不存在");
        Object raw = record.getArtifact();
        ChapterOutline outline = raw instanceof ChapterOutline o ? o
                : JsonUtil.fromJson(JsonUtil.toJson(raw), ChapterOutline.class);
        ThrowsUtils.throwIf(outline == null, ErrorCode.NOT_FOUND_ERROR, "大纲产物解析失败");
        return ResultUtils.success(outline);
    }

    /**
     * 异步整章任务的终稿正文：供前端生成可采纳的朱批（此前产物只在 artifact 表，前端拿不到）。
     * 新任务读取已提交选稿；历史完成任务兼容阶段产物。
     */
    @GetMapping("/pipeline/task/{id}/draft")
    public BaseResponse<java.util.Map<String, Object>> queryTaskDraft(@PathVariable("id") Long id) {
        ThrowsUtils.throwIf(id == null || id <= 0, ErrorCode.PARAMS_ERROR);
        CreationTask task = requireLegacyTask(id);

        ThrowsUtils.throwIf(!"COMPLETED".equals(task.getStatus()), ErrorCode.NOT_FOUND_ERROR, "终稿尚未提交");
        var result = creationTaskService.findChapterResult(id);
        if (result != null) {
            return ResultUtils.success(Map.of("text", result.text(), "stage", result.stage(), "round", result.round(),
                    "safetyDisposition", result.safetyDisposition().name()));
        }

        java.util.List<CreationStageArtifact> records = artifactMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<CreationStageArtifact>()
                        .eq(CreationStageArtifact::getTaskId, id)
                        .orderByDesc(CreationStageArtifact::getId));
        CreationStageArtifact chosen = null;
        for (String stage : new String[] { "POLISHING", "WRITING" }) {
            chosen = records.stream()
                    .filter(r -> stage.equals(r.getStage()))
                    .filter(r -> r.getArtifact() != null)
                    .findFirst()
                    .orElse(null);
            if (chosen != null) break;
        }
        String text = "";
        if (chosen != null) {
            Object artifact = chosen.getArtifact();
            if (artifact instanceof java.util.Map<?, ?> map && map.get("text") != null) {
                text = String.valueOf(map.get("text"));
            } else if (artifact instanceof String raw) {
                text = raw;
            }
        }
        ThrowsUtils.throwIf(text.isBlank(), ErrorCode.NOT_FOUND_ERROR, "终稿产物不存在");

        java.util.Map<String, Object> draft = new java.util.LinkedHashMap<>();
        draft.put("text", com.linpj.novel.create.common.utils.DraftTextSanitizer.clean(text));
        draft.put("stage", chosen == null ? null : chosen.getStage());
        draft.put("round", chosen == null ? null : chosen.getRound());
        return ResultUtils.success(draft);
    }

    /**
     * run 级执行汇总（M5-F2：断点续跑观测入口）——任务 + 节点 checkpoint + 阶段产物清单一屏。
     * 续跑前先看这里：哪些节点已成功（succeededNodes）、卡在哪个阶段（currentStage）、
     * 产物落到了哪一轮（artifacts）。
     */
    @GetMapping("/pipeline/run/{runId}")
    public BaseResponse<java.util.Map<String, Object>> queryRun(@PathVariable("runId") Long runId) {
        ThrowsUtils.throwIf(runId == null || runId <= 0, ErrorCode.PARAMS_ERROR);
        CreationTask task = requireLegacyTask(runId);

        java.util.Map<String, Object> run = new java.util.LinkedHashMap<>();
        run.put("task", task);
        java.util.List<java.util.Map<String, Object>> artifacts = listRunArtifacts(runId);
        java.util.Set<String> succeeded = checkpointService.succeededNodes(runId);
        if (succeeded == null || succeeded.isEmpty()) {
            // 无 checkpoint 记录时（如 FAST 异步任务）以产物阶段回落展示已完成节点，避免空集误读
            succeeded = new java.util.LinkedHashSet<>();
            for (java.util.Map<String, Object> artifact : artifacts) {
                Object stage = artifact.get("stage");
                if (stage != null) {
                    succeeded.add(String.valueOf(stage));
                }
            }
        }
        run.put("succeededNodes", succeeded);
        run.put("artifacts", artifacts);
        return ResultUtils.success(run);
    }

    /** run 内全部阶段产物清单（stage/round/tokens 概览——产物本体去 task 详情或 artifact 表按 ID 取） */
    private java.util.List<java.util.Map<String, Object>> listRunArtifacts(Long runId) {
        java.util.List<CreationStageArtifact> records = artifactMapper.selectList(
                new LambdaQueryWrapper<CreationStageArtifact>()
                        .eq(CreationStageArtifact::getTaskId, runId)
                        .orderByAsc(CreationStageArtifact::getId));
        java.util.List<java.util.Map<String, Object>> summary = new java.util.ArrayList<>();
        for (CreationStageArtifact record : records) {
            java.util.Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("stage", record.getStage());
            item.put("round", record.getRound());
            item.put("tokens", record.getTokens());
            item.put("createdAt", record.getCreatedAt());
            // 只有 CRITIC 产物才可能是评审报告；其他阶段的 Map 会被 Gson 解析成“空报告”混淆前端
            ReviewReport review = "CRITIC".equals(record.getStage())
                    ? asReviewReport(record.getArtifact()) : null;
            if (review != null) {
                item.put("review", ReviewDigest.from(review));
            }
            summary.add(item);
        }
        return summary;
    }

    /**
     * 评审产物可能是实体对象（刚落库）或 JSONB 读回的 Map，统一转成 ReviewReport。
     * Gson 对任意 JSON 对象都会返回非 null 实例，故必须用六维分是否存在判定“真的是评审产物”。
     */
    private ReviewReport asReviewReport(Object raw) {
        if (raw == null) {
            return null;
        }
        ReviewReport report;
        if (raw instanceof ReviewReport direct) {
            report = direct;
        } else {
            try {
                report = JsonUtil.fromJson(JsonUtil.toJson(raw), ReviewReport.class);
            } catch (RuntimeException e) {
                return null;
            }
        }
        if (report == null || report.getDimensionScores() == null || report.getDimensionScores().isEmpty()) {
            return null;
        }
        return report;
    }

    /** PRECISE 双稿对比：甲稿 / 乙稿正文与择优结果，供前端并排「墨色深浅」对比 */
    @GetMapping("/pipeline/run/{runId}/drafts")
    public BaseResponse<java.util.Map<String, Object>> queryDrafts(@PathVariable("runId") Long runId) {
        ThrowsUtils.throwIf(runId == null || runId <= 0, ErrorCode.PARAMS_ERROR);
        requireLegacyTask(runId);

        java.util.List<CreationStageArtifact> records = artifactMapper.selectList(
                new LambdaQueryWrapper<CreationStageArtifact>()
                        .eq(CreationStageArtifact::getTaskId, runId)
                        .orderByAsc(CreationStageArtifact::getId));

        // 采纳结果：pairwise 产物或采纳落账里的 winner（A/B）。未开启 convergenceGuard 时靠后者兜底
        String winner = null;
        for (CreationStageArtifact record : records) {
            if (!"CRITIC".equals(record.getStage())) {
                continue;
            }
            if (record.getArtifact() instanceof Map<?, ?> map && map.get("winner") != null) {
                winner = String.valueOf(map.get("winner"));
            }
        }

        // 只认带 variant 的 WRITING 产物（A=1 / B=2）：修复稿、重写稿没有 variant，混进来会把对比弄脏
        java.util.Map<Integer, java.util.Map<String, Object>> byVariant = new java.util.TreeMap<>();
        for (CreationStageArtifact record : records) {
            if (!"WRITING".equals(record.getStage()) || !(record.getArtifact() instanceof Map<?, ?> map)) {
                continue;
            }
            Object variant = map.get("variant");
            Object text = map.get("text");
            if (!(variant instanceof Number) || text == null) {
                continue;
            }
            int index = ((Number) variant).intValue();
            if ((index != 1 && index != 2) || byVariant.containsKey(index)) {
                continue;
            }
            java.util.Map<String, Object> draft = new java.util.LinkedHashMap<>();
            draft.put("variant", index);
            draft.put("text", text);
            draft.put("tokens", record.getTokens());
            // 采纳判定优先用 winner；老数据没有 winner 时退回轮次标记（乙稿专用轮次 ≥ 90）
            boolean rejected = winner != null
                    ? !winner.equals(index == 1 ? "A" : "B")
                    : record.getRound() != null && record.getRound() >= 90;
            draft.put("rejected", rejected);
            byVariant.put(index, draft);
        }
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("drafts", new java.util.ArrayList<>(byVariant.values()));
        data.put("winner", winner);
        return ResultUtils.success(data);
    }

    /**
     * 入口校验：参数完整性 + 前置防线（M4-E1：约束可满足性 + 注入模式，拒绝必给可行替代）。
     * P6 不可让渡：前置防线在两个入口（同步/异步）均强制执行，无开关。
     */
    private void validate(AiChatRequest request) {
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        ThrowsUtils.throwIf(request.getBookId() == null || request.getBookId() <= 0,
                ErrorCode.PARAMS_ERROR, "bookId 不能为空");
        // 归属校验必须在任何模型调用/审计写入之前：章节请求还要确认章节确实属于本书。
        if (request.getChapterId() != null && request.getChapterId() > 0) {
            ownership.requireChapterInBook(request.getBookId(), request.getChapterId());
        } else {
            ownership.requireOwnedBook(request.getBookId());
        }
        if (Boolean.TRUE.equals(request.getPreview()) && StringUtils.isBlank(request.getUserInput())) {
            // 预览允许没写"创作想法"：服务端补默认意图，前端仍保留引导文案
            request.setUserInput("请基于本书世界观、人物与前情，生成新章节的章名、简介与正文草稿。");
        } else {
            ThrowsUtils.throwIf(StringUtils.isBlank(request.getUserInput()),
                    ErrorCode.PARAMS_ERROR, "userInput 不能为空");
        }

        PrecheckVerdict verdict = inputGuard.precheck(request);
        if (verdict.blocked()) {
            // P1 拒绝：留审计 + 拒绝信息附可行替代（拒绝必须给替代，不允许只说不行）
            safetyAuditService.record(request.getBookId(), "PRE", verdict.category(), "REJECT",
                    "reason=" + verdict.reason());
            throw new BusinessException(ErrorCode.PARAMS_ERROR,
                    verdict.reason() + "。可行替代：" + verdict.suggestion());
        }
        if (verdict.flagged()) {
            // P2 疑似：放行 + 标记（拦截率/误杀率双指标的观测数据源）
            safetyAuditService.record(request.getBookId(), "PRE", verdict.category(), "FLAG",
                    "reason=" + verdict.reason());
        }
    }

    /** 确保旧版任务 */
    private CreationTask requireLegacyTask(Long id) {
        CreationTask task = creationTaskService.getById(id);
        ThrowsUtils.throwIf(task == null || !task.legacyChapter(), ErrorCode.NOT_FOUND_ERROR, "任务不存在");
        ownership.requireOwnedBook(task.getBookId());
        return task;
    }
}
