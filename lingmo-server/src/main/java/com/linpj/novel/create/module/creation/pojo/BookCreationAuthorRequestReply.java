package com.linpj.novel.create.module.creation.pojo;

/** A4 作者卡点答复：期望版本 + 答复类型（ANSWER/APPROVE/REJECT）、内容与所选选项。 */
public record BookCreationAuthorRequestReply(long expectedVersion, String replyType, String text,
                                             Long candidateId, String optionId) {

    /** 旧客户端/旧测试兼容：未携带选项。 */
    public BookCreationAuthorRequestReply(long expectedVersion, String replyType, String text, Long candidateId) {
        this(expectedVersion, replyType, text, candidateId, null);
    }
}
