package com.linpj.novel.create.pojo.dto;

/** A4 作者卡点答复：期望版本 + 答复类型（ANSWER/APPROVE/REJECT）与内容。 */
public record BookCreationAuthorRequestReply(long expectedVersion, String replyType, String text,
                                             Long candidateId) {}
