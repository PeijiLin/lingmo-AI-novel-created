package com.linpj.novel.create.module.creation.bookcreation.outbox;

public record CreationOutboxEntry(long id, String businessKey, String eventType,
                                  String partitionKey, String payload, int deliveryAttempt) {
}
