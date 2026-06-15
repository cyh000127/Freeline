package com.freeline.domain.waiting.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.freeline.common.config.properties.RabbitMqWaitingProperties;
import com.freeline.common.event.waiting.model.WaitingEventMessage;
import com.freeline.common.event.waiting.model.WaitingEventSnapshot;
import com.freeline.common.event.waiting.model.WaitingEventType;
import com.freeline.common.outbox.dto.OutboxEventCreateCommand;
import com.freeline.common.outbox.service.OutboxDispatchTrigger;
import com.freeline.common.outbox.service.OutboxEventService;
import com.freeline.domain.waiting.dto.message.WaitingExpireTaskMessage;

import tools.jackson.databind.ObjectMapper;

class WaitingExpireOutboxHandlerTest {

    private static final LocalDateTime FIXED_OCCURRED_AT = LocalDateTime.of(2026, 3, 24, 15, 0);

    private final OutboxEventService outboxEventService = Mockito.mock(OutboxEventService.class);
    private final OutboxDispatchTrigger outboxDispatchTrigger = Mockito.mock(OutboxDispatchTrigger.class);
    private final ObjectMapper objectMapper = Mockito.mock(ObjectMapper.class);
    private final RabbitMqWaitingProperties rabbitMqWaitingProperties = new RabbitMqWaitingProperties();
    private final WaitingExpireOutboxHandler handler = new WaitingExpireOutboxHandler(
            outboxEventService,
            outboxDispatchTrigger,
            rabbitMqWaitingProperties,
            objectMapper
    );

    @Test
    void handle_calledEvent_savesExpireTaskOutboxEvent() throws Exception {
        final WaitingExpireTaskMessage serializedMarker = WaitingExpireTaskMessage.builder()
                .eventId(UUID.randomUUID())
                .waitingId(301L)
                .expiresAt(FIXED_OCCURRED_AT.plusMinutes(3))
                .build();
        final WaitingEventMessage message = createCalledMessage(FIXED_OCCURRED_AT.plusMinutes(3));
        Mockito.when(objectMapper.writeValueAsString(Mockito.any(WaitingExpireTaskMessage.class)))
                .thenReturn("{\"waitingId\":301}");

        handler.handle(message);

        final OutboxEventCreateCommand command = captureCommand();
        Assertions.assertThat(command.aggregateType()).isEqualTo("WAITING");
        Assertions.assertThat(command.aggregateId()).isEqualTo(301L);
        Assertions.assertThat(command.eventType()).isEqualTo("WAITING_CALLED");
        Assertions.assertThat(command.channel()).isEqualTo("EXPIRE");
        Assertions.assertThat(command.exchangeName()).isEmpty();
        Assertions.assertThat(command.routingKey()).isEqualTo("waiting.expire.delay.queue");
        Assertions.assertThat(command.payloadType()).isEqualTo(WaitingExpireTaskMessage.class.getName());
        Assertions.assertThat(command.payload()).isEqualTo("{\"waitingId\":301}");
        Assertions.assertThat(command.messageTtlMillis()).isPositive();
        Mockito.verify(objectMapper).writeValueAsString(Mockito.argThat((WaitingExpireTaskMessage task) ->
                message.eventId().equals(task.eventId())
                        && serializedMarker.waitingId().equals(task.waitingId())
                        && serializedMarker.expiresAt().equals(task.expiresAt())
        ));
        Mockito.verify(outboxDispatchTrigger).requestDispatchAfterCommit();
    }

    @Test
    void handle_calledEventWithoutExpiresAt_skipsOutboxEvent() {
        final WaitingEventMessage message = createCalledMessage(null);

        handler.handle(message);

        Mockito.verifyNoInteractions(outboxEventService);
        Mockito.verifyNoInteractions(outboxDispatchTrigger);
    }

    @SuppressWarnings("unchecked")
    private OutboxEventCreateCommand captureCommand() {
        final ArgumentCaptor<List<OutboxEventCreateCommand>> captor = ArgumentCaptor.forClass(List.class);
        Mockito.verify(outboxEventService).saveAll(captor.capture());
        return captor.getValue().getFirst();
    }

    private WaitingEventMessage createCalledMessage(final LocalDateTime callExpiresAt) {
        return WaitingEventMessage.builder()
                .schemaVersion(1)
                .eventId(UUID.randomUUID())
                .eventType(WaitingEventType.WAITING_CALLED)
                .waitingId(301L)
                .boothId(12L)
                .visitorId(21L)
                .previousStatus("WAITING")
                .currentStatus("CALLED")
                .occurredAt(FIXED_OCCURRED_AT)
                .snapshot(WaitingEventSnapshot.builder()
                        .waitingId(301L)
                        .waitingNumber(7)
                        .visitorId(21L)
                        .visitorName("김싸피")
                        .status("CALLED")
                        .arrivalChecked(false)
                        .calledAt(FIXED_OCCURRED_AT)
                        .callExpiresAt(callExpiresAt)
                        .build())
                .build();
    }
}
