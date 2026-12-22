package com.linpj.novel.create.module.creation.bookcreation.model;

import com.google.gson.JsonObject;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;

import java.util.List;
import java.util.UUID;

/** 策略给出的动作建议，供服务端校验后执行。 */
public record BookDirectorDecision(BookCreationAction action, UUID targetChapterKey, OrdinalRange targetRange,
                                   Integer candidateRevision, long expectedBlackboardRevision, String inputFingerprint,
                                   JsonObject payload, String reason, List<Long> evidenceIds) {
    public BookDirectorDecision {
        payload = payload == null ? null : payload.deepCopy();
        evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
    }

    @Override
    public JsonObject payload() {
        return payload == null ? null : payload.deepCopy();
    }

    public boolean hasPayload() {
        return payload != null && !payload.isEmpty();
    }
}
