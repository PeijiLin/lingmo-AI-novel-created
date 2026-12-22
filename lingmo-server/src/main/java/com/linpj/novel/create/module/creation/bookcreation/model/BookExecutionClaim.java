package com.linpj.novel.create.module.creation.bookcreation.model;

import org.apache.ibatis.annotations.AutomapConstructor;

public record BookExecutionClaim(long taskId, long bookId, long planId, long generation, String params, Long runId) {
    @AutomapConstructor
    public BookExecutionClaim {}

    public BookExecutionClaim(long taskId, long bookId, long planId, long generation, String params) {
        this(taskId, bookId, planId, generation, params, null);
    }
}
