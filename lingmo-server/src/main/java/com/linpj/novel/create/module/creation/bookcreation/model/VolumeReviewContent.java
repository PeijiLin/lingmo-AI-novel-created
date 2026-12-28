package com.linpj.novel.create.module.creation.bookcreation.model;

import java.util.List;
import com.linpj.novel.create.module.creation.pipeline.model.Issue;

/** L5 卷末审查模型输出契约：范围总览 + 问题列表（服务端再做章序/引文/严重度校验）。 */
public record VolumeReviewContent(String summary, List<Issue> issues) {

    /** 问题记录类 */
    public record Issue(String kind, String severity, Integer chapterOrdinal,
                        List<Integer> relatedOrdinals, String quote, String description) {}
}
