package com.linpj.novel.create.module.creation.bookcreation.model;

/** L1 卷细化任务参数：只细化参数指定的卷（规划与区间以数据库为准）。 */
public record VolumePlanningContext(String volumeKey) {
    public VolumePlanningContext {
        if (volumeKey == null || volumeKey.isBlank()) {
            throw new IllegalArgumentException("卷细化任务缺少卷键");
        }
    }
}
