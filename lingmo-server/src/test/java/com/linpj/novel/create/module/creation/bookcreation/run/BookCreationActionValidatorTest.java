package com.linpj.novel.create.module.creation.bookcreation.run;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ExecutionIdentity;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Phase;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Progress;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class BookCreationActionValidatorTest {
    private static final UUID CHAPTER = UUID.fromString("241a5dfa-90dc-4da8-9cfe-70767215da21");
    private static final String FP = "a".repeat(64);
    private static final long RUN_ID = 8;
    private final BookCreationActionValidator validator = new BookCreationActionValidator(
            new BookCreationPolicyResolver(true), mock(BookCreationRunMapper.class), mock(BookChapterExecutionMapper.class));

    @Test
    void askAuthorAcceptsStructuredOptions() {
        var action = validator.validate(context(), ask("""
                {"question":"门要不要锁？","message":"影响后续两章","allowOther":true,
                 "options":[{"id":"window","label":"改细节：从窗翻入","description":"保留悬念","recommended":true},
                            {"id":"unlock","label":"改前章设定：门未上锁"}]}"""), UUID.randomUUID());
        assertEquals(BookCreationAction.ASK_AUTHOR, action.action());
    }

    @Test
    void askAuthorStillAcceptsLegacyFreeTextQuestion() {
        var action = validator.validate(context(), ask("{\"question\":\"请补充主角动机\"}"), UUID.randomUUID());
        assertEquals(BookCreationAction.ASK_AUTHOR, action.action());
    }

    @Test
    void askAuthorRejectsMalformedOptionPayloads() {
        assertInvalid("{\"question\":\"问\",\"options\":\"not-array\"}");
        assertInvalid("{\"question\":\"问\",\"options\":[{\"id\":\"only\",\"label\":\"唯一\"}]}");
        assertInvalid("""
                {"question":"问","options":[{"id":"a","label":"A"},{"id":"b","label":"B"},
                 {"id":"c","label":"C"},{"id":"d","label":"D"},{"id":"e","label":"E"}]}""");
        assertInvalid("""
                {"question":"问","options":[{"id":"a","label":"A"},{"id":"a","label":"B"}]}""");
        assertInvalid("""
                {"question":"问","options":[{"id":"other","label":"其他"},{"id":"a","label":"A"}]}""");
        assertInvalid("""
                {"question":"问","options":[{"id":"a","label":"A","recommended":true},
                 {"id":"b","label":"B","recommended":true}]}""");
        assertInvalid("""
                {"question":"问","options":[{"id":"Bad Id","label":"A"},{"id":"b","label":"B"}]}""");
        assertInvalid("""
                {"question":"问","options":[{"id":"a","label":"","recommended":true},
                 {"id":"b","label":"B"}]}""");
    }

    @Test
    void askAuthorRejectsBadAllowOtherAndLongIntro() {
        assertInvalid("{\"question\":\"问\",\"allowOther\":\"yes\"}");
        assertInvalid("{\"question\":\"问\",\"message\":\"" + "长".repeat(501) + "\"}");
    }

    private void assertInvalid(String payloadJson) {
        BusinessException error = assertThrows(BusinessException.class,
                () -> validator.validate(context(), ask(payloadJson), UUID.randomUUID()));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), error.getCode());
    }

    private static BookDirectorDecision ask(String payloadJson) {
        JsonObject payload = JsonParser.parseString(payloadJson).getAsJsonObject();
        return new BookDirectorDecision(BookCreationAction.ASK_AUTHOR, null, null, null, 7L, FP, payload,
                "需要作者决定", List.of());
    }

    private static BookCreationDecisionContext context() {
        var policy = new BookCreationPolicyResolver(true)
                .resolveForNewRun(BookExecutionMode.AUTONOMOUS, CreationMode.STANDARD);
        var identity = new ExecutionIdentity(31L, RUN_ID, CreationTaskKind.BOOK_DIRECTOR, 1);
        return new BookCreationDecisionContext(5, RUN_ID, identity, DecisionRole.DIRECTOR, policy, 2, null, 7, FP,
                new OrdinalRange(1, 1), new ChapterSlot(CHAPTER, 1, 1),
                new Progress(Phase.FIRST_TRIAL, false, false, true), 5_000L, null, null);
    }
}

