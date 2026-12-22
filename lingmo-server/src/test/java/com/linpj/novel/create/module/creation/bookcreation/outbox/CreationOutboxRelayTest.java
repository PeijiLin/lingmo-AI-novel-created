package com.linpj.novel.create.module.creation.bookcreation.outbox;

import com.linpj.novel.create.module.creation.mapper.CreationOutboxMapper;
import com.linpj.novel.create.common.constant.CreationTopics;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CreationOutboxRelayTest {
    private final CreationOutboxMapper mapper = mock(CreationOutboxMapper.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final CreationOutboxRelay relay = new CreationOutboxRelay(mapper, kafka);

    @Test
    void broker成功后才确认本次投递() {
        var entry = new CreationOutboxEntry(12L, "plan:3", "BOOK_PLANNING", "3", "{\"taskId\":3}", 2);
        when(mapper.claimNext()).thenReturn(entry);
        String message = "{\"businessKey\":\"plan:3\",\"eventType\":\"BOOK_PLANNING\",\"payload\":{\"taskId\":3}}";
        when(kafka.send(CreationTopics.BOOK_CREATION, "3", message))
                .thenReturn(CompletableFuture.completedFuture(null));

        relay.deliverNext();

        var ordered = inOrder(mapper, kafka);
        ordered.verify(mapper).claimNext();
        ordered.verify(kafka).send(CreationTopics.BOOK_CREATION, "3", message);
        ordered.verify(mapper).markDelivered(12L, 2);
    }

    @Test
    void broker失败时只安排本次投递重试() {
        var entry = new CreationOutboxEntry(12L, "plan:3", "BOOK_PLANNING", "3", "{}", 3);
        when(mapper.claimNext()).thenReturn(entry);
        when(kafka.send(eq(CreationTopics.BOOK_CREATION), eq("3"), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));

        relay.deliverNext();

        verify(mapper, never()).markDelivered(12L, 3);
        verify(mapper).reschedule(eq(12L), eq(3), anyInt());
    }
}
