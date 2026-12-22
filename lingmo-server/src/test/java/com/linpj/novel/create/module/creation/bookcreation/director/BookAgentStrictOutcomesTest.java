package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.module.creation.agent.runtime.AgentResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A3.4 严格结果映射测试：整书路径下人工卡点/契约失败不被 null 安全网吞掉。
 */
class BookAgentStrictOutcomesTest {

    @Test
    void successWithDeliveryMapsDelivered() {
        var outcome = BookAgentStrictOutcomes.map(new AgentResult.Success("{\"text\":\"正文\"}", 10, 2),
                true, null);
        assertEquals(BookAgentStrictOutcomes.Outcome.DELIVERED, outcome.outcome());
    }

    @Test
    void successWithMissingDeliveryThrowsContractFailure() {
        assertThrows(BookAgentStrictOutcomes.StrictContractException.class,
                () -> BookAgentStrictOutcomes.map(new AgentResult.Success("{}", 10, 2), false, "交付缺失"));
    }

    @Test
    void waitingHumanThrowsAuthorException() {
        var waiting = new AgentResult.WaitingHuman("是否让主角在此受伤？", 5);
        var error = assertThrows(BookAgentStrictOutcomes.WaitingAuthorException.class,
                () -> BookAgentStrictOutcomes.map(waiting, false, null));
        assertEquals("是否让主角在此受伤？", error.question());
    }

    @Test
    void degradedThrowsContractFailure() {
        assertThrows(BookAgentStrictOutcomes.StrictContractException.class,
                () -> BookAgentStrictOutcomes.map(new AgentResult.Degraded("契约失败", 5, 1), false, null));
    }

    @Test
    void budgetFallbackIsPreservedStrategy() {
        var outcome = BookAgentStrictOutcomes.map(new AgentResult.FallbackL1("result", "预算耗尽", 30),
                false, null);
        assertEquals(BookAgentStrictOutcomes.Outcome.BUDGET_FALLBACK, outcome.outcome());
        assertEquals("预算耗尽", outcome.reason());
    }
}
