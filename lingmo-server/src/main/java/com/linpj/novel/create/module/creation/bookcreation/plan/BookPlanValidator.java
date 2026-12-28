package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.creation.pojo.BookPlanRequest.Intent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** 书籍计划校验器 */
final class BookPlanValidator {
    private BookPlanValidator() {
    }

    /** 规范化 */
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
                intent.pov(), intent.style(), clean(intent.mainCharacters()), clean(intent.lockedConstraints()),
                normalizeVolumes(intent.volumeChapterCounts(), count));
    }

    /** 分卷章数：缺省单卷；每卷 1–30 章且合计必须等于计划章数。 */
    static List<Integer> normalizeVolumes(List<Integer> requested, int chapterCount) {
        if (requested == null || requested.isEmpty()) {
            return List.of(chapterCount);
        }
        long sum = 0;
        for (Integer size : requested) {
            ThrowsUtils.throwIf(size == null || size < 1 || size > 30, ErrorCode.PARAMS_ERROR,
                    "每卷章数必须在 1 到 30 之间");
            sum += size;
        }
        ThrowsUtils.throwIf(sum != chapterCount, ErrorCode.PARAMS_ERROR, "各卷章数合计必须等于计划章数");
        return List.copyOf(requested);
    }

    /** 问题 */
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
                if (card.qualityMode() != null && card.qualityMode() != CreationMode.REFINED
                        && card.qualityMode() != CreationMode.PRECISE) {
                    issues.add("第 " + (i + 1) + " 张章卡质量档只能为标准（不填）、精修或精确");
                }
                if (positive(card.targetWords())) {
                    words += card.targetWords();
                }
            }
        }
        if (words != intent.targetTotalWords()) {
            issues.add("章节目标合计 " + words + " 字，作品目标为 " + intent.targetTotalWords() + " 字");
        }
        var volumes = content.volumes() == null ? List.<BookPlanContent.VolumeSummary>of() : content.volumes();
        if (!volumes.isEmpty()) {
            int first = volumes.get(0).startOrdinal() == null ? -1 : volumes.get(0).startOrdinal();
            int expected = first;
            boolean covered = first > 0;
            for (var volume : volumes) {
                if (volume == null || volume.startOrdinal() == null || volume.endOrdinal() == null
                        || volume.startOrdinal() != expected || volume.endOrdinal() < volume.startOrdinal()) {
                    covered = false;
                    break;
                }
                expected = volume.endOrdinal() + 1;
            }
            if (!covered || expected - first != chapters.size()) {
                issues.add("分卷区间必须连续覆盖全部章节");
            }
        }
        return List.copyOf(issues);
    }

    /** positive */
    static boolean positive(Integer value) {
        return value != null && value > 0;
    }

    /** 清理 */
    private static List<String> clean(List<String> values) {
        return values == null ? List.of() : values.stream().filter(StringUtils::isNotBlank).map(String::strip).toList();
    }
}
