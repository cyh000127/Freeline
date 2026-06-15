package com.freeline.common.outbox.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import com.freeline.common.config.properties.OutboxProperties;
import com.freeline.common.outbox.entity.OutboxEvent;
import com.freeline.common.outbox.entity.OutboxEventStatus;
import com.freeline.common.outbox.repository.OutboxEventRepository;
import com.freeline.common.util.TimeUtils;

@ExtendWith(MockitoExtension.class)
class OutboxDispatchServiceTest {

    private static final LocalDateTime FIXED_NOW = LocalDateTime.of(2026, 3, 25, 16, 0);

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private OutboxMessagePublisher outboxMessagePublisher;

    private OutboxProperties outboxProperties;
    private MockedStatic<TimeUtils> timeUtilsMock;

    @BeforeEach
    void setUp() {
        outboxProperties = new OutboxProperties();
        outboxProperties.setBatchSize(10);
        outboxProperties.setInitialBackoffMs(1_000L);
        outboxProperties.setMaxBackoffMs(60_000L);
        outboxProperties.setMaxAttempts(3);

        timeUtilsMock = Mockito.mockStatic(TimeUtils.class);
        timeUtilsMock.when(TimeUtils::nowDateTime).thenReturn(FIXED_NOW);
    }

    @AfterEach
    void tearDown() {
        timeUtilsMock.close();
    }

    @Test
    void dispatchPendingBatch_success_marksPublished() {
        final OutboxEvent event = createEvent();
        final OutboxDispatchService service = createService();
        Mockito.when(outboxEventRepository.findDispatchableEvents(FIXED_NOW, 10))
                .thenReturn(List.of(event));

        final int dispatchedCount = service.dispatchPendingBatch();

        Assertions.assertThat(dispatchedCount).isEqualTo(1);
        Assertions.assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
        Assertions.assertThat(event.getPublishedAt()).isEqualTo(FIXED_NOW);
        Assertions.assertThat(event.getLastError()).isNull();
        Mockito.verify(outboxMessagePublisher).publish(event);
    }

    @Test
    void dispatchPendingBatch_failure_marksPendingRetry() {
        final OutboxEvent event = createEvent();
        final OutboxDispatchService service = createService();
        Mockito.when(outboxEventRepository.findDispatchableEvents(FIXED_NOW, 10))
                .thenReturn(List.of(event));
        Mockito.doThrow(new IllegalStateException("rabbit down"))
                .when(outboxMessagePublisher)
                .publish(event);

        final int dispatchedCount = service.dispatchPendingBatch();

        Assertions.assertThat(dispatchedCount).isEqualTo(1);
        Assertions.assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        Assertions.assertThat(event.getRetryCount()).isEqualTo(1);
        Assertions.assertThat(event.getNextRetryAt()).isEqualTo(FIXED_NOW.plusSeconds(1));
        Assertions.assertThat(event.getLastError()).contains("rabbit down");
    }

    @Test
    void dispatchPendingBatch_failureOverMaxAttempts_marksFailed() {
        final OutboxEvent event = createEvent(2);
        final OutboxDispatchService service = createService();
        Mockito.when(outboxEventRepository.findDispatchableEvents(FIXED_NOW, 10))
                .thenReturn(List.of(event));
        Mockito.doThrow(new IllegalStateException("rabbit down"))
                .when(outboxMessagePublisher)
                .publish(event);

        service.dispatchPendingBatch();

        Assertions.assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        Assertions.assertThat(event.getRetryCount()).isEqualTo(3);
        Assertions.assertThat(event.getLastError()).contains("rabbit down");
    }

    private OutboxDispatchService createService() {
        return new OutboxDispatchService(
                outboxEventRepository,
                outboxMessagePublisher,
                outboxProperties
        );
    }

    private OutboxEvent createEvent() {
        return createEvent(0);
    }

    private OutboxEvent createEvent(final int retryCount) {
        return OutboxEvent.builder()
                .id(UUID.randomUUID())
                .aggregateType("WAITING")
                .aggregateId(1L)
                .eventType("WAITING_CALLED")
                .channel("SSE")
                .exchangeName("waiting.events")
                .routingKey("waiting.sse.called")
                .payloadType("com.freeline.common.event.waiting.model.WaitingEventMessage")
                .payload("{}")
                .status(OutboxEventStatus.PENDING)
                .retryCount(retryCount)
                .nextRetryAt(FIXED_NOW)
                .build();
    }
}
