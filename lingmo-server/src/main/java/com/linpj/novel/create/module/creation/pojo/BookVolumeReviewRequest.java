package com.linpj.novel.create.module.creation.pojo;

import java.util.UUID;

/** 手动发起卷末审查：volumeKey 与起止章序二选一可空（都空 = 本次任务全范围）。 */
public record BookVolumeReviewRequest(UUID volumeKey, Integer startOrdinal, Integer endOrdinal) {}
