package com.linpj.novel.create.module.creation.pojo;

import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent;

import java.time.Instant;
import java.util.List;

/** 设定集视图。 */
public record BookBibleVo(long id, long bookId, int revision, long version, String status, String source,
                          BookBibleContent content, String failure, Instant createdAt, Instant updatedAt,
                          BookBibleApplyReport appliedReport) {

    /** 应用回执：新建/更新/跳过数量与冲突清单（同名默认保留用户版）。 */
    public record BookBibleApplyReport(int createdCharacters, int updatedCharacters, int skippedCharacters,
                                       int createdPages, int updatedPages, int skippedPages,
                                       boolean worldSettingApplied, List<String> conflicts) {
    }
}
