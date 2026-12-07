package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper.Run;
import com.linpj.novel.create.utils.ChapterText;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * A3.2 任务黑板：当前整书任务的协作视图（聚合正式账本与候选层，只读投影）。
 *
 * 数据分层（设计 4.4）：
 * - 正式层：已采用正文与 M11 结算后的正式状态（story_digest、事件时间线）——只在作者采用后变化；
 * - 候选层：当前任务内未采用的候选摘要、连续性状态与问题——随候选替换变化，不入正式账本。
 *
 * blackboardRevision：由 Mapper 在候选替换等有效变化事务内递增；心跳与页面轮询不递增。
 *
 * 角色可见裁剪（设计 4.4 角色可见范围）：
 * - WRITER：不透出后序章正文/标题（未写内容与未来剧情不可见），仅见当前章及前文候选摘要；
 * - CRITIC：可见当前章与禁揭/必写要求，未来章剧情意图不可见；
 * - DIRECTOR / PLANNER / AUTHOR：完整视图。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookBlackboardService {
    private static final int SUMMARY_EXCERPT = 400;

    private final BookCreationRunMapper runs;

    public BookBlackboardService(BookCreationRunMapper runs) {
        this.runs = runs;
    }

    public enum ViewerRole { DIRECTOR, PLANNER, WRITER, CRITIC, AUTHOR }

    /** 黑板章节条目：候选层信息（未采用内容不透出全文，仅摘要）。chapterKey 供导演决策的目标章引用。 */
    public record BoardChapter(int ordinal, String status, boolean adopted, int attempt, boolean continuityReady,
                               Integer actualWords, String summaryExcerpt, String failure, String chapterKey) {}

    /** 黑板快照：版本 + 分层内容；未采用候选只进候选层 */
    public record Blackboard(long blackboardRevision, long runVersion, String runStatus, int startOrdinal,
                             int endOrdinal, List<BoardChapter> chapters) {}

    /**
     * 读取某角色的任务黑板。
     *
     * @param currentOrdinal WRITER/CRITIC 的可见边界：大于此章序的章节被裁剪（无 currentChapter 时不裁剪）
     */
    public Blackboard read(long bookId, long runId, ViewerRole role, Integer currentOrdinal) {
        Run run = runs.find(bookId, runId);
        if (run == null) {
            throw conflict("整书任务不存在");
        }
        boolean crop = (role == ViewerRole.WRITER || role == ViewerRole.CRITIC) && currentOrdinal != null;
        List<BoardChapter> chapters = new ArrayList<>();
        for (Chapter chapter : runs.chapters(runId)) {
            if (crop && chapter.ordinal() > currentOrdinal) {
                continue; // 未来章对 Writer/Critic 不可见，也不能从标题/字数侧信道泄露
            }
            boolean adopted = "ADOPTED".equals(chapter.status());
            int words = chapter.candidateId() == null || chapter.content() == null
                    ? 0 : ChapterText.countWords(chapter.content());
            chapters.add(new BoardChapter(chapter.ordinal(), chapter.status(), adopted, chapter.attempt(),
                    chapter.continuityReady(), words, excerpt(chapter), chapter.taskError(), chapter.chapterKey()));
        }
        return new Blackboard(run.blackboardRevision(), run.version(), run.status(), run.startOrdinal(),
                run.endOrdinal(), List.copyOf(chapters));
    }

    private static String excerpt(Chapter chapter) {
        if (chapter.candidateId() == null || chapter.content() == null) {
            return null;
        }
        String text = chapter.content().strip();
        return text.length() <= SUMMARY_EXCERPT ? text : text.substring(0, SUMMARY_EXCERPT);
    }

    private static com.linpj.novel.create.exception.BusinessException conflict(String message) {
        return new com.linpj.novel.create.exception.BusinessException(
                com.linpj.novel.create.exception.ErrorCode.CONFLICT_ERROR, message);
    }
}
