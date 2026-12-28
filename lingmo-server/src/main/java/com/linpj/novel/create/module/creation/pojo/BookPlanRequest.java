package com.linpj.novel.create.module.creation.pojo;

import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent;

import java.util.List;

/** 书籍计划请求记录类 */
public record BookPlanRequest(Intent intent, Long sourcePlanId) {
    /** Intent记录类 */
    public record Intent(String synopsis, Integer targetTotalWords, Integer chapterCount, Integer targetChapterWords,
                         String pov, String style, List<String> mainCharacters, List<String> lockedConstraints,
                         List<Integer> volumeChapterCounts) {
        /** 旧构造器兼容：不分卷（按单卷处理）。 */
        public Intent(String synopsis, Integer targetTotalWords, Integer chapterCount, Integer targetChapterWords,
                      String pov, String style, List<String> mainCharacters, List<String> lockedConstraints) {
            this(synopsis, targetTotalWords, chapterCount, targetChapterWords, pov, style, mainCharacters,
                    lockedConstraints, null);
        }
    }

    /** Edit记录类 */
    public record Edit(Long expectedVersion, BookPlanContent content) {
    }

    /** 确认记录类 */
    public record Confirm(Long expectedVersion) {
    }

    /** 扩展规划：保留来源确认版已有章卡，只生成新增章段。 */
    public record Extend(Long expectedVersion, Integer additionalChapters, Integer targetChapterWords) {
    }
}
