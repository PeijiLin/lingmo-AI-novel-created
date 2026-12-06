package com.linpj.novel.create.pojo.dto;

import com.linpj.novel.create.pojo.pipeline.BookPlanContent;

import java.util.List;

public record BookPlanRequest(Intent intent, Long sourcePlanId) {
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

    public record Edit(Long expectedVersion, BookPlanContent content) {
    }

    public record Confirm(Long expectedVersion) {
    }
}
