package com.linpj.novel.create.consumer;

import com.linpj.novel.create.agent.BookPlannerAgent;
import com.linpj.novel.create.bookcreation.BookCreationExecution;
import com.linpj.novel.create.bookcreation.BookPlanService;
import com.linpj.novel.create.bookcreation.BookLeaseHeartbeat;
import com.linpj.novel.create.mapper.novel.BookInfoMapper;
import com.linpj.novel.create.pojo.pipeline.CreationTaskKind;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.Acknowledgment;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class BookPlanConsumerTest {
    @Test
    void 已认领任务的重复投递不再调用模型() {
        var planner = mock(BookPlannerAgent.class);
        var execution = mock(BookCreationExecution.class);
        var plans = mock(BookPlanService.class);
        var books = mock(BookInfoMapper.class);
        var acknowledgment = mock(Acknowledgment.class);

        new BookPlanConsumer(plans, planner, execution, books, mock(BookLeaseHeartbeat.class),
                mock(com.linpj.novel.create.bookcreation.BookModelCalls.class)).onMessage("""
                {"businessKey":"book-execution:44","eventType":"BOOK_PLANNING","payload":{"taskId":44}}
                """, acknowledgment);

        verify(execution).claim(44L, CreationTaskKind.BOOK_PLANNING);
        verify(acknowledgment).acknowledge();
        verifyNoInteractions(planner, plans, books);
    }
}
