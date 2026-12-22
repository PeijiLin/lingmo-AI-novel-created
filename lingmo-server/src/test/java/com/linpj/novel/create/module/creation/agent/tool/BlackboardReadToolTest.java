package com.linpj.novel.create.module.creation.agent.tool;

import com.linpj.novel.create.module.creation.bookcreation.director.BookBlackboardService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookBlackboardService.Blackboard;
import com.linpj.novel.create.module.creation.bookcreation.director.BookBlackboardService.ViewerRole;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BlackboardReadToolTest {
    private final BookBlackboardService blackboard = mock(BookBlackboardService.class);
    private final BlackboardReadTool tool = new BlackboardReadTool(blackboard);

    @Test
    void readsTheBoundRunForTheCallingRole() {
        when(blackboard.read(8L, 31L, ViewerRole.DIRECTOR, null))
                .thenReturn(new Blackboard(7, 4, "RUNNING", 1, 3, List.of()));

        Object result = tool.execute(context(Map.of("role", "DIRECTOR", "bookId", 8L, "bookRunId", 31L)), "{}");

        assertTrue(String.valueOf(result).contains("\"blackboardRevision\":7"));
        verify(blackboard).read(8L, 31L, ViewerRole.DIRECTOR, null);
    }

    @Test
    void refusesWithoutBookOrRunIdentity() {
        assertEquals("查询失败：本书上下文缺失（bookId 不可用）",
                tool.execute(context(Map.of("role", "DIRECTOR")), "{}"));
        assertEquals("查询失败：整书任务上下文缺失（bookRunId 不可用）",
                tool.execute(context(Map.of("role", "DIRECTOR", "bookId", 8L)), "{}"));
        verifyNoInteractions(blackboard);
    }

    @Test
    void foreignRunIsReportedAsFailure() {
        when(blackboard.read(8L, 99L, ViewerRole.DIRECTOR, null))
                .thenThrow(new BusinessException(ErrorCode.NOT_FOUND_ERROR, "整书任务不存在"));

        Object result = tool.execute(context(Map.of("role", "DIRECTOR", "bookId", 8L, "bookRunId", 99L)), "{}");

        assertTrue(String.valueOf(result).startsWith("查询失败："));
    }

    private static AgentToolContext context(Map<String, Object> data) {
        return AgentToolContext.of(71L, "DIRECTOR:71", data);
    }
}
