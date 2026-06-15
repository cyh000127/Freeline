package com.freeline.common.event.waiting.outbox;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.freeline.common.config.properties.RabbitMqWaitingProperties;
import com.freeline.common.event.waiting.model.WaitingEventMessage;
import com.freeline.common.event.waiting.model.WaitingEventType;
import com.freeline.common.outbox.dto.OutboxEventCreateCommand;
import com.freeline.common.outbox.service.OutboxDispatchTrigger;
import com.freeline.common.outbox.service.OutboxEventService;

import tools.jackson.databind.ObjectMapper;

class WaitingEventOutboxHandlerTest {

    private static final LocalDateTime FIXED_OCCURRED_AT = LocalDateTime.of(2026, 3, 24, 15, 0);

    private final OutboxEventService outboxEventService = Mockito.mock(OutboxEventService.class);
    private final OutboxDispatchTrigger outboxDispatchTrigger = Mockito.mock(OutboxDispatchTrigger.class);
    private final ObjectMapper objectMapper = Mockito.mock(ObjectMapper.class);
    private final RabbitMqWaitingProperties rabbitMqWaitingProperties = new RabbitMqWaitingProperties();
    private final WaitingEventOutboxHandler handler = new WaitingEventOutboxHandler(
            outboxEventService,
            outboxDispatchTrigger,
            rabbitMqWaitingProperties,
            objectMapper
    );

    @Test
    void handle_calledEvent_savesSseAndFcmOutboxEvents() throws Exception {
        final WaitingEventMessage message = createMessage(WaitingEventType.WAITING_CALLED, "WAITING", "CALLED");
        Mockito.when(objectMapper.writeValueAsString(message)).thenReturn("{\"eventType\":\"WAITING_CALLED\"}");

        handler.handle(message);

        final List<OutboxEventCreateCommand> commands = captureCommands();
        Assertions.assertThat(commands).hasSize(2);
        Assertions.assertThat(commands)
                .extracting(OutboxEventCreateCommand::channel)
                .containsExactly("SSE", "FCM");
        Assertions.assertThat(commands)
                .extracting(OutboxEventCreateCommand::routingKey)
                .containsExactly("waiting.sse.called", "waiting.fcm.called");
        Assertions.assertThat(commands)
                .allSatisfy(command -> {
                    Assertions.assertThat(command.aggregateType()).isEqualTo("WAITING");
                    Assertions.assertThat(command.aggregateId()).isEqualTo(1L);
                    Assertions.assertThat(command.eventType()).isEqualTo("WAITING_CALLED");
                    Assertions.assertThat(command.exchangeName()).isEqualTo("waiting.events");
                    Assertions.assertThat(command.payloadType()).isEqualTo(WaitingEventMessage.class.getName());
                    Assertions.assertThat(command.payload()).isEqualTo("{\"eventType\":\"WAITING_CALLED\"}");
                    Assertions.assertThat(command.messageTtlMillis()).isNull();
                });
        Mockito.verify(outboxDispatchTrigger).requestDispatchAfterCommit();
    }

    @Test
    void handle_waitingOnlyCanceledEvent_doesNotSaveOutboxEvent() {
        final WaitingEventMessage message = createMessage(WaitingEventType.WAITING_CANCELED, "WAITING", "CANCELED");

        handler.handle(message);

        Mockito.verifyNoInteractions(outboxEventService);
        Mockito.verifyNoInteractions(outboxDispatchTrigger);
    }

    @SuppressWarnings("unchecked")
    private List<OutboxEventCreateCommand> captureCommands() {
        final ArgumentCaptor<List<OutboxEventCreateCommand>> captor = ArgumentCaptor.forClass(List.class);
        Mockito.verify(outboxEventService).saveAll(captor.capture());
        return captor.getValue();
    }

    private WaitingEventMessage createMessage(
            final WaitingEventType eventType,
            final String previousStatus,
            final String currentStatus
    ) {
        return WaitingEventMessage.builder()
                .schemaVersion(1)
                .eventId(UUID.randomUUID())
                .eventType(eventType)
                .waitingId(1L)
                .boothId(2L)
                .visitorId(3L)
                .previousStatus(previousStatus)
                .currentStatus(currentStatus)
                .occurredAt(FIXED_OCCURRED_AT)
                .snapshot(null)
                .build();
    }
}
