package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline.DraftRef;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanningContext.Excerpt;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.module.worldstate.service.SummaryTreeService;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 书籍续写类 */
public final class BookContinuation {
    private BookContinuation() {
    }

    /** Inspection记录类 */
    public record Inspection(BookContinuationBaseline baseline, List<Excerpt> recentText) {
    }

    /** inspect */
    public static Inspection inspect(List<CreateBook> drafts, int plannedCount) {
        List<DraftRef> prefix = new ArrayList<>();
        List<DraftRef> placeholders = new ArrayList<>();
        var recent = new ArrayDeque<Excerpt>();
        int previousOrdinal = 0;
        for (CreateBook draft : drafts.stream().sorted(
                Comparator.comparing(CreateBook::getNumber, Comparator.nullsLast(Integer::compareTo))).toList()) {
            String text = ChapterText.plainText(draft.getContent());
            boolean empty = ChapterText.isEmpty(text);
            Integer ordinal = draft.getNumber();
            if (ordinal == null || ordinal <= 0) {
                if (empty) {
                    continue;
                }
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "有正文的章节缺少有效章号，草稿 ID " + draft.getId());
            }
            if (ordinal == previousOrdinal) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "作品有重复章号。请先核对第 " + ordinal + " 章");
            }
            previousOrdinal = ordinal;
            int start = prefix.size() + 1;
            if (!empty) {
                if (ordinal != start || !placeholders.isEmpty()) {
                    throw new BusinessException(ErrorCode.CONFLICT_ERROR, "第 " + start + " 章缺少正文，但第 "
                            + ordinal + " 章已有正文。请先处理空档再规划续写");
                }
                prefix.add(reference(draft));
                if (recent.size() == SummaryTreeService.RECENT_CHAPTERS) {
                    recent.removeFirst();
                }
                recent.add(new Excerpt(ordinal, draft.getTitle(), endOf(text)));
            } else if (ordinal < (long) start + plannedCount) {
                placeholders.add(reference(draft));
            }
        }
        if ((long) prefix.size() + plannedCount > Integer.MAX_VALUE) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "规划章数超出章序范围");
        }
        return new Inspection(new BookContinuationBaseline(prefix.size() + 1, List.copyOf(prefix),
                List.copyOf(placeholders)), List.copyOf(recent));
    }

    /** 引用 */
    private static DraftRef reference(CreateBook draft) {
        return new DraftRef(draft.getId(), draft.getNumber(), draft.getContentRevision());
    }

    /** 结束 */
    public static String endOf(String text) {
        int start = Math.max(0, text.length() - SummaryTreeService.CHAPTER_MAX_CHARS);
        if (start > 0 && Character.isLowSurrogate(text.charAt(start))) {
            start++;
        }
        return text.substring(start);
    }
}
