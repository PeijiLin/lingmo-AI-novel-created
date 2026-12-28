package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.google.gson.JsonObject;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.mapper.PlanProposalMapper;
import com.linpj.novel.create.module.creation.mapper.PlanProposalMapper.NewProposal;
import com.linpj.novel.create.module.creation.mapper.PlanProposalMapper.Row;
import com.linpj.novel.create.module.creation.pojo.BookCreationProposalResolveRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pojo.BookCreationPlanProposalVo;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService.conflict;
import static com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer.requireWrite;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;
import com.linpj.novel.create.module.creation.bookcreation.run.ValidatedCreationAction;

/**
 * A4 规划变更提案：导演提出差异/影响，作者裁定。
 *
 * <p>接受 = 派生一个已确认的规划修订 + 封存当前任务 + 创建后继任务（复用
 * {@link BookCreationRunService#create} 的封存/接续机制）；拒绝 = 提案留档，任务回
 * QUEUED 让导演按拒绝结果继续。锁定事实与确认版不因自主模式放宽。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class PlanProposalService {
    /** 最大值章节运行 */
    private int maxChaptersPerRun = 12;

    /** 提议 */
    private final PlanProposalMapper proposals;
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 计划 */
    private final BookPlanMapper plans;
    /** 运行服务 */
    private final BookCreationRunService runService;
    /** 唤醒 */
    private final BookRunWakeup wakeup;
    /** 对话 */
    private final DialogueService dialogue;

    public PlanProposalService(PlanProposalMapper proposals, BookCreationRunMapper runs, BookPlanMapper plans,
                               BookCreationRunService runService, BookRunWakeup wakeup, DialogueService dialogue) {
        this.proposals = proposals;
        this.runs = runs;
        this.plans = plans;
        this.runService = runService;
        this.wakeup = wakeup;
        this.dialogue = dialogue;
    }

    /** 单次任务章数上限：与 BookCreationRunService 保持同一配置。 */
    @org.springframework.beans.factory.annotation.Value("${novel.book-creation.max-chapters-per-run:12}")
    void setMaxChaptersPerRun(int value) {
        this.maxChaptersPerRun = Math.max(1, Math.min(30, value));
    }

    /** 提案差异：可选全书概要 + 目标任务范围内的完整章卡 + 可选新结束章序。 */
    public record PlanProposalDiff(JsonObject outline, List<ChapterCard> chapters, Integer endOrdinal) {}

    /** 创建导演 */
    @Transactional(propagation = Propagation.MANDATORY)
    public long createFromDirector(Run run, long decisionId, int round, ValidatedCreationAction action,
                                   String reason) {
        String proposalId = proposalId(run.id(), round);
        String diff = action.payload() == null ? "{}" : action.payload().toString();
        JsonObject impact = action.payload() != null && action.payload().has("impact")
                && action.payload().get("impact").isJsonObject()
                ? action.payload().getAsJsonObject("impact") : null;
        Long id = proposals.insert(new NewProposal(run.id(), decisionId, run.planId(), run.planVersion(),
                proposalId, diff, reason, impact == null ? null : impact.toString()));
        if (id == null) {
            Row existing = proposals.findByProposalId(proposalId);
            if (existing == null) {
                throw new IllegalStateException("规划提案未写入");
            }
            return existing.id();
        }
        return id;
    }

    /** 解析 */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BookCreationPlanProposalVo resolve(long bookId, long runId, UUID proposalId,
                                              BookCreationProposalResolveRequest request) {
        if (proposalId == null || request == null || request.expectedVersion() <= 0) {
            throw invalid("提案裁定参数无效");
        }
        String note = request.note() == null || request.note().isBlank() ? null : request.note();
        if (note != null && note.length() > 2000) {
            throw invalid("提案裁定备注过长（最多 2000 字符）");
        }
        Long userId = UserStatusContext.getCurrentUserId();
        if (plans.lockBook(bookId) == null) {
            throw missing("作品不存在");
        }
        Run run = runs.lockOwned(bookId, runId);
        if (run == null) {
            throw missing("整书任务不存在");
        }
        Row row = proposals.lockPending(bookId, runId, proposalId.toString());
        if (row == null) {
            throw missing("规划提案不存在");
        }
        String settled = request.accept() ? "ACCEPTED" : "REJECTED";
        if (!"PENDING".equals(row.status())) {
            if (settled.equals(row.status())) {
                return view(row);
            }
            throw conflict("规划提案已失效");
        }
        if (row.version() != request.expectedVersion()) {
            throw conflict("规划提案版本已变化，请刷新后重试");
        }
        if (!"WAITING_CONFIRMATION".equals(run.status()) || !"PLAN_CHANGE".equals(run.waitingReason())) {
            throw conflict("整书任务已不等待规划裁定");
        }
        // 待决期间作者发的对话消息并入裁定备注（与答复合并同一规则），同事务标记已投递；
        // 合并超长时整事务回滚，不留下半写入。
        String mergedNote = dialogue.mergeUndelivered(runId, note);
        if (mergedNote != null && mergedNote.length() > 2000) {
            throw invalid("提案裁定备注过长（含对话补充合计最多 2000 字符）");
        }
        if (!request.accept()) {
            requireWrite(proposals.resolve(row.id(), row.version(), "REJECTED", userId, null, null, mergedNote));
            dialogue.writeDeliveredAuthorMessage(run.id(), note, userId);
            requireWrite(runs.transition(run.id(), run.version(), "QUEUED", null, null));
            wakeup.afterTransition(run.id(), run.version() + 1);
            return view(proposals.findByProposalId(row.proposalId()));
        }

        PlanProposalDiff diff = parse(row.diff());
        var base = plans.lock(bookId, row.basePlanId());
        if (base == null || base.version() != row.basePlanVersion()) {
            throw conflict("基础规划版本已变化，提案不可应用");
        }
        int newEnd = diff.endOrdinal() == null ? run.endOrdinal() : diff.endOrdinal();
        validate(run, base.id(), diff, newEnd);
        long newPlanId = deriveConfirmedPlan(bookId, base, diff, run.startOrdinal(), newEnd);

        // 封存要求来源任务已暂停：先落 PAUSED，再走后继任务创建（同一事务）。
        if (!"PAUSED".equals(runs.lockOwned(bookId, runId).status())) {
            requireWrite(runs.transition(runId, run.version(), "PAUSED", run.waitingReason(), null));
        }
        Run fresh = runs.lockOwned(bookId, runId);
        // 起点由当前正文基线决定（已采用章节之后），不沿用旧任务的 start。
        var successor = runService.create(bookId, new BookCreationRunRequest(newPlanId, null,
                run.executionMode(), CreationMode.valueOf(run.qualityMode()), null, newEnd,
                run.trialEnabled() && !run.trialConfirmed(), "proposal:" + row.proposalId(), runId, fresh.version()));
        requireWrite(proposals.resolve(row.id(), row.version(), "ACCEPTED", userId, newPlanId, successor.id(), mergedNote));
        dialogue.writeDeliveredAuthorMessage(run.id(), note, userId);
        return view(proposals.findByProposalId(row.proposalId()));
    }

    /** 列出 */
    public List<BookCreationPlanProposalVo> list(long bookId, long runId, int limit) {
        if (limit < 1 || limit > 100) {
            throw invalid("规划提案列表数量必须在 1 到 100 之间");
        }
        if (runs.find(bookId, runId) == null) {
            throw missing("整书任务不存在");
        }
        return proposals.listByRun(runId, limit).stream().map(PlanProposalService::view).toList();
    }

    /** 校验 */
    private void validate(Run run, long basePlanId, PlanProposalDiff diff, int newEnd) {
        if (diff == null || diff.chapters() == null || diff.chapters().isEmpty()) {
            throw invalid("提案缺少章卡差异");
        }
        if (newEnd < run.startOrdinal() || newEnd > run.startOrdinal() + maxChaptersPerRun - 1) {
            throw invalid("提案范围无效（单次任务最多 " + maxChaptersPerRun + " 章）");
        }
        if (diff.chapters().size() != newEnd - run.startOrdinal() + 1) {
            throw invalid("提案章卡必须覆盖目标任务范围");
        }
        Set<String> keys = new HashSet<>();
        for (int i = 0; i < diff.chapters().size(); i++) {
            ChapterCard card = diff.chapters().get(i);
            int ordinal = run.startOrdinal() + i;
            if (card == null || card.targetWords() == null || card.targetWords() <= 0
                    || card.title() == null || card.title().isBlank()
                    || card.objective() == null || card.objective().isBlank()) {
                throw invalid("提案章卡不完整（第 " + ordinal + " 章）");
            }
            if (card.chapterKey() != null) {
                var existing = plans.card(basePlanId, ordinal);
                if (existing != null && !card.chapterKey().equals(existing.getChapterKey())) {
                    throw conflict("第 " + ordinal + " 章的稳定章键不可替换");
                }
                if (!keys.add(card.chapterKey().toString())) {
                    throw invalid("提案章键重复");
                }
            }
        }
    }

    /** derive已确认计划 */
    private long deriveConfirmedPlan(long bookId, BookPlanRow base, PlanProposalDiff diff, int start, int newEnd) {
        long newPlanId = plans.insert(bookId, base.id(), base.intent(), base.continuation());
        String outline = diff.outline() == null ? base.outline() : diff.outline().toString();
        if (plans.saveDraft(newPlanId, 1L, "GENERATING", outline) != 1) {
            throw conflict("规划派生失败");
        }
        plans.copyCards(base.id(), newPlanId);
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < diff.chapters().size(); i++) {
            ChapterCard card = diff.chapters().get(i);
            int ordinal = start + i;
            keys.add(card.chapterKey() != null ? card.chapterKey().toString()
                    : Optional.ofNullable(plans.card(base.id(), ordinal))
                        .map(existing -> existing.getChapterKey().toString())
                        .orElseGet(() -> UUID.randomUUID().toString()));
        }
        plans.deleteCardsFrom(newPlanId, start);
        for (int i = 0; i < diff.chapters().size(); i++) {
            int ordinal = start + i;
            ChapterCard prepared = diff.chapters().get(i).withKey(UUID.fromString(keys.get(i)));
            if (plans.insertCard(newPlanId, keys.get(i), ordinal, prepared.targetWords(),
                    JsonUtil.toJson(prepared)) != 1) {
                throw conflict("提案章卡写入失败");
            }
        }
        if (plans.confirm(newPlanId, 2L, base.continuation()) != 1) {
            throw conflict("派生规划确认失败");
        }
        return newPlanId;
    }

    /** 解析 */
    private static PlanProposalDiff parse(String diff) {
        try {
            PlanProposalDiff parsed = JsonUtil.fromJson(diff, PlanProposalDiff.class);
            if (parsed == null) {
                throw invalid("提案差异格式无效");
            }
            return parsed;
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw invalid("提案差异格式无效");
        }
    }

    /** 提议ID */
    static String proposalId(long runId, int round) {
        return UUID.nameUUIDFromBytes(("book-plan-proposal:" + runId + ":" + round)
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    /** 视图 */
    public static BookCreationPlanProposalVo view(Row row) {
        if (row == null) {
            return null;
        }
        return new BookCreationPlanProposalVo(row.id(), row.proposalId(), row.runId(), row.decisionId(),
                row.basePlanId(), row.basePlanVersion(), row.diff(), row.reason(), row.impact(), row.status(),
                row.version(), row.resolvedAt(), row.successorPlanId(), row.successorRunId(), row.createdAt(),
                row.resolutionNote());
    }

    /** 无效 */
    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.PARAMS_ERROR, message);
    }

    /** 缺失 */
    private static BusinessException missing(String message) {
        return new BusinessException(ErrorCode.NOT_FOUND_ERROR, message);
    }
}
