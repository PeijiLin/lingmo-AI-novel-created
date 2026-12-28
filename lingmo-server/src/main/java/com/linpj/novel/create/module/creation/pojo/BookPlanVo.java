package com.linpj.novel.create.module.creation.pojo;

import com.linpj.novel.create.module.creation.pojo.BookPlanRequest.Intent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent;

import java.time.Instant;
import java.util.List;

/** 书籍计划VO记录类 */
public record BookPlanVo(long id, long bookId, int revision, long version, Long sourcePlanId, String status,
                         Intent intent, BookPlanContent content, List<String> validationIssues, String failure,
                         BookContinuationBaseline continuation, String failureCode, String failureReason, Instant retryAt,
                         boolean stalled, long generatingMs) {
}
