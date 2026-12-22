package com.linpj.novel.create.module.creation.pojo;

import java.time.Instant;

/** 对话时间线中的一条自由文字消息。 */
public record BookCreationDialogueMessageVo(long id, String messageId, long runId, String sender, String content,
                                            Instant deliveredAt, Instant createdAt) {}
