package com.linpj.novel.create.module.creation.bookcreation.run;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linpj.novel.create.common.config.properties.AutonomyProperties;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy.ChapterRole;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookCreationPolicyResolverTest {
    @ParameterizedTest
    @EnumSource(CreationMode.class)
    void workflowReportsOnlyParticipatingRolesAtL1(CreationMode mode) {
        var policy = new BookCreationPolicyResolver(false).resolveForNewRun(BookExecutionMode.WORKFLOW, mode);
        Set<ChapterRole> expected = switch (mode) {
            case FAST -> Set.of(ChapterRole.WRITER);
            case STANDARD -> Set.of(ChapterRole.WRITER, ChapterRole.CRITIC);
            case REFINED, PRECISE -> Set.of(ChapterRole.PLANNER, ChapterRole.WRITER, ChapterRole.CRITIC,
                    ChapterRole.POLISHER);
        };
        assertEquals(expected, policy.roles().keySet());
        assertTrue(policy.roles().values().stream().allMatch(role -> role.requestedLevel() == BookRunPolicy.Level.L1
                && role.actualLevel() == BookRunPolicy.Level.L1 && role.maxSteps() == 0 && role.tokenBudget() == 0));
    }

    @Test
    void autonomousRequiresItsOwnGateAndRecordsL1WhenAdaptersAreUnavailable() {
        var legacy = new AutonomyProperties();
        legacy.setEnabled(true);
        var disabled = new BookCreationPolicyResolver(false);
        var error = assertThrows(BusinessException.class,
                () -> disabled.resolveForNewRun(BookExecutionMode.AUTONOMOUS, CreationMode.REFINED));
        assertEquals(ErrorCode.FORBIDDEN_ERROR.getCode(), error.getCode());
        assertTrue(legacy.isL2(CreationMode.REFINED, AutonomyProperties.NODE_WRITER));

        legacy.setEnabled(false);
        var policy = new BookCreationPolicyResolver(true).resolveForNewRun(BookExecutionMode.AUTONOMOUS, CreationMode.REFINED);
        assertEquals(BookExecutionMode.AUTONOMOUS, policy.executionMode());
        var writer = policy.roles().get(ChapterRole.WRITER);
        assertEquals(BookRunPolicy.Level.L2, writer.requestedLevel());
        assertEquals(BookRunPolicy.Level.L1, writer.actualLevel());
        assertEquals(BookRunPolicy.FallbackReason.ADAPTER_NOT_READY, writer.fallbackReason());
        assertFalse(legacy.isL2(CreationMode.REFINED, AutonomyProperties.NODE_WRITER));
    }

    @ParameterizedTest
    @EnumSource(value = CreationMode.class, names = {"FAST", "STANDARD"})
    void enabledWriterReceivesItsFullFenceAtLowerQuality(CreationMode mode) {
        var policy = BookCreationPolicyResolver.resolveChapterPolicy(BookExecutionMode.AUTONOMOUS, mode,
                Set.of(ChapterRole.WRITER));
        var writer = policy.roles().get(ChapterRole.WRITER);
        assertEquals(BookRunPolicy.Level.L2, writer.actualLevel());
        assertEquals(5, writer.maxSteps());
        assertEquals(60_000L, writer.tokenBudget());
        if (mode == CreationMode.STANDARD) {
            assertEquals(BookRunPolicy.Level.L1, policy.roles().get(ChapterRole.CRITIC).actualLevel());
        }
    }

    @Test
    void storedPolicySurvivesSerializationAndGateChangesWithoutOverwritingPermissions() {
        var policy = BookCreationPolicyResolver.resolveChapterPolicy(BookExecutionMode.AUTONOMOUS, CreationMode.PRECISE,
                Set.of(ChapterRole.PLANNER, ChapterRole.WRITER, ChapterRole.CRITIC, ChapterRole.POLISHER));
        var permissions = new JsonObject();
        permissions.addProperty("allowRefine", true);
        var stored = BookCreationPolicyResolver.withExecutionPolicy(permissions, policy);
        var resolver = new BookCreationPolicyResolver(false);
        assertEquals(policy, resolver.readStored(policy.executionMode(), policy.mode(),
                JsonParser.parseString(stored.toString()).getAsJsonObject()));
        assertEquals(4, policy.roles().get(ChapterRole.PLANNER).maxSteps());
        assertEquals(30_000, policy.roles().get(ChapterRole.PLANNER).tokenBudget());
        assertEquals(8, policy.roles().get(ChapterRole.CRITIC).maxSteps());
        assertEquals(60_000, policy.roles().get(ChapterRole.CRITIC).tokenBudget());
        assertEquals(BookRunPolicy.Level.L1, policy.roles().get(ChapterRole.POLISHER).actualLevel());
        assertTrue(stored.get("allowRefine").getAsBoolean());
        assertFalse(permissions.has("executionPolicy"));
        assertThrows(BusinessException.class, () -> resolver.requireModeAvailable(policy.executionMode()));
    }

    @Test
    void historicalRunWithoutPolicyUsesConservativeActualLevels() {
        var resolver = new BookCreationPolicyResolver(true);
        var historical = resolver.readStored(null, CreationMode.STANDARD, new JsonObject());
        assertEquals(BookExecutionMode.WORKFLOW, historical.executionMode());
        assertEquals(BookRunPolicy.Level.L1, historical.roles().get(ChapterRole.WRITER).actualLevel());
        var autonomous = resolver.readStored(BookExecutionMode.AUTONOMOUS, CreationMode.STANDARD, new JsonObject());
        assertEquals(BookRunPolicy.FallbackReason.HISTORICAL_POLICY_MISSING,
                autonomous.roles().get(ChapterRole.WRITER).fallbackReason());
    }
}
