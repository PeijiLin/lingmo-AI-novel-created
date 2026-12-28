package com.linpj.novel.create.module.creation.bookcreation.outbox;

/** 创建发件箱条目记录类 */
public record CreationOutboxEntry(long id, String businessKey, String eventType,
                                  String partitionKey, String payload, int deliveryAttempt) {
}
