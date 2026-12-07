package com.linpj.novel.create.pojo.pipeline;

import java.util.List;

/** L5 卷末审查模型输出契约：范围总览 + 问题列表（服务端再做章序/引文/严重度校验）。 */
public record VolumeReviewContent(String summary, List<Issue> issues) {

    public record Issue(String kind, String severity, Integer chapterOrdinal,
                        List<Integer> relatedOrdinals, String quote, String description) {}
}
