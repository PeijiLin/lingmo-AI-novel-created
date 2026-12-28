package com.linpj.novel.create.module.creation.bookcreation.plan;

/** 书籍计划行记录类 */
public record BookPlanRow(long id, long bookId, int revision, long version, Long sourcePlanId,
                          String status, String intent, String outline, String cards, String failure,
                          String continuation, java.time.Instant createdAt) {
}
