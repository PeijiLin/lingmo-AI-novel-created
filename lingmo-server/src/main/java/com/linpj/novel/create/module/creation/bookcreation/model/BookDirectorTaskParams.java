package com.linpj.novel.create.module.creation.bookcreation.model;

/** A2 导演执行任务参数：回合号与分配时黑板版本（提交时以当前值为准复核）。 */
public record BookDirectorTaskParams(int round, long blackboardRevision) {
    public BookDirectorTaskParams {
        if (round <= 0 || blackboardRevision < 0) {
            throw new IllegalArgumentException("导演任务参数无效");
        }
    }
}
