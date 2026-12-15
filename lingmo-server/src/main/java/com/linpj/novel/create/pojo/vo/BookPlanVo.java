package com.linpj.novel.create.pojo.vo;

import com.linpj.novel.create.pojo.dto.BookPlanRequest.Intent;
import com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent;

import java.time.Instant;
import java.util.List;

public record BookPlanVo(long id, long bookId, int revision, long version, Long sourcePlanId, String status,
                         Intent intent, BookPlanContent content, List<String> validationIssues, String failure,
                         BookContinuationBaseline continuation, String failureCode, String failureReason, Instant retryAt,
                         boolean stalled, long generatingMs) {
}
