package com.linpj.novel.create.bookcreation;

public record CreationOutboxEntry(long id, String businessKey, String eventType,
                                  String partitionKey, String payload, int deliveryAttempt) {
}
