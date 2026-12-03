package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.pojo.dto.BookPlanRequest.Intent;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

final class BookPlanValidator {
    private BookPlanValidator() {
    }

    static Intent normalize(Intent intent) {
        ThrowsUtils.throwIf(intent == null || StringUtils.isBlank(intent.synopsis())
                        || !positive(intent.targetTotalWords()),
                ErrorCode.PARAMS_ERROR, "请填写故事梗概和整书目标字数");
        ThrowsUtils.throwIf(intent.chapterCount() != null && !positive(intent.chapterCount())
                        || intent.targetChapterWords() != null && !positive(intent.targetChapterWords()),
                ErrorCode.PARAMS_ERROR, "章数与目标章长必须为正数");
        Integer count = intent.chapterCount();
        if (count == null) {
            ThrowsUtils.throwIf(intent.targetChapterWords() == null, ErrorCode.PARAMS_ERROR, "请填写章数或目标章长");
            count = (int) (((long) intent.targetTotalWords() + intent.targetChapterWords() - 1)
                    / intent.targetChapterWords());
        }
        ThrowsUtils.throwIf(count > intent.targetTotalWords(), ErrorCode.PARAMS_ERROR, "目标字数不足以分配到各章");
        return new Intent(intent.synopsis().strip(), intent.targetTotalWords(), count, intent.targetChapterWords(),
                intent.pov(), intent.style(), clean(intent.mainCharacters()), clean(intent.lockedConstraints()));
    }

    static List<String> issues(Intent intent, BookPlanContent content) {
        if (content == null) {
            return List.of("规划正文尚未生成");
        }
        List<String> issues = new ArrayList<>();
        if (StringUtils.isAnyBlank(content.mainPlot(), content.endingDirection())) {
            issues.add("请补全故事主线和结局方向");
        }
        if (!intent.mainCharacters().isEmpty() && clean(content.characterArcs()).isEmpty()) {
            issues.add("请补全主要人物弧光");
        }
        var chapters = content.chapters() == null ? List.<BookPlanContent.ChapterCard>of() : content.chapters();
        if (chapters.size() != intent.chapterCount()) {
            issues.add("规划章数应为 " + intent.chapterCount() + " 章");
        }
        var keys = new HashSet<UUID>();
        long words = 0;
        for (int i = 0; i < chapters.size(); i++) {
            var card = chapters.get(i);
            if (card == null || StringUtils.isAnyBlank(card.title(), card.objective(), card.plotTurn())
                    || !positive(card.targetWords())) {
                issues.add("第 " + (i + 1) + " 张章卡缺少章名、目标、剧情转折或目标字数");
            }
            if (card != null) {
                if (card.chapterKey() == null || !keys.add(card.chapterKey())) {
                    issues.add("第 " + (i + 1) + " 张章卡标识缺失或重复");
                }
                if (positive(card.targetWords())) {
                    words += card.targetWords();
                }
            }
        }
        if (words != intent.targetTotalWords()) {
            issues.add("章节目标合计 " + words + " 字，作品目标为 " + intent.targetTotalWords() + " 字");
        }
        return List.copyOf(issues);
    }

    static boolean positive(Integer value) {
        return value != null && value > 0;
    }

    private static List<String> clean(List<String> values) {
        return values == null ? List.of() : values.stream().filter(StringUtils::isNotBlank).map(String::strip).toList();
    }
}
