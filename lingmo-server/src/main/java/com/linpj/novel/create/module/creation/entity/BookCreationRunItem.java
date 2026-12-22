package com.linpj.novel.create.module.creation.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;
import java.util.UUID;

@TableName("book_creation_run_item")
@Data
public class BookCreationRunItem implements Serializable {

    private Long runId;

    private Long planId;

    private UUID chapterKey;

    private String status;

    private Long currentCandidateId;

    private Long executionTaskId;

    private Integer attempt;

    private Date retryAt;

    private Long rewriteSourceCandidateId;

    private String rewriteFeedback;
}
