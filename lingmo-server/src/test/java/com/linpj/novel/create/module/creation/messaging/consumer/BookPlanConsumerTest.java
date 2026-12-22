package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.agent.BookPlannerAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookPlanService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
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
                mock(com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls.class)).onMessage("""
                {"businessKey":"book-execution:44","eventType":"BOOK_PLANNING","payload":{"taskId":44}}
                """, acknowledgment);

        verify(execution).claim(44L, CreationTaskKind.BOOK_PLANNING);
        verify(acknowledgment).acknowledge();
        verifyNoInteractions(planner, plans, books);
    }
}
