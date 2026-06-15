package com.freeline.domain.waiting.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.freeline.common.config.properties.RabbitMqWaitingProperties;
import com.freeline.common.event.waiting.handler.WaitingEventHandler;
import com.freeline.common.event.waiting.model.WaitingEventMessage;
import com.freeline.common.event.waiting.model.WaitingEventSnapshot;
import com.freeline.common.event.waiting.model.WaitingEventType;
import com.freeline.common.outbox.dto.OutboxEventCreateCommand;
import com.freeline.common.outbox.service.OutboxDispatchTrigger;
import com.freeline.common.outbox.service.OutboxEventService;
import com.freeline.common.util.TimeUtils;
import com.freeline.domain.waiting.dto.message.WaitingExpireTaskMessage;

import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class WaitingExpireOutboxHandler implements WaitingEventHandler {

    private static final String AGGREGATE_TYPE = "WAITING";
    private static final String CHANNEL = "EXPIRE";
    private static final long IMMEDIATE_TTL_MILLIS = 1L;

    private final OutboxEventService outboxEventService;
    private final OutboxDispatchTrigger outboxDispatchTrigger;
    private final RabbitMqWaitingProperties rabbitMqWaitingProperties;
    private final ObjectMapper objectMapper;

    @Override
    public void handle(final WaitingEventMessage message) {
        if (message.eventType() != WaitingEventType.WAITING_CALLED || message.waitingId() == null) {
            return;
        }

        final LocalDateTime expiresAt = resolveExpiresAt(message);
        if (expiresAt == null) {
            log.warn(
                    "[Waiting] expire outbox skipped due to missing expiresAt {eventId: {}, waitingId: {}}",
                    message.eventId(),
                    message.waitingId()
            );
            return;
        }

        outboxEventService.saveAll(List.of(toCommand(message, expiresAt)));
        outboxDispatchTrigger.requestDispatchAfterCommit();
    }

    private OutboxEventCreateCommand toCommand(
            final WaitingEventMessage message,
            final LocalDateTime expiresAt
    ) {
        final WaitingExpireTaskMessage taskMessage = WaitingExpireTaskMessage.builder()
                .eventId(resolveTaskEventId(message))
                .waitingId(message.waitingId())
                .expiresAt(expiresAt)
                .build();

        return OutboxEventCreateCommand.builder()
                .id(UUID.randomUUID())
                .aggregateType(AGGREGATE_TYPE)
                .aggregateId(message.waitingId())
                .eventType(message.eventType().name())
                .channel(CHANNEL)
                .exchangeName("")
                .routingKey(rabbitMqWaitingProperties.getExpireDelayQueue())
                .payloadType(WaitingExpireTaskMessage.class.getName())
                .payload(serialize(taskMessage))
                .messageTtlMillis(resolveMessageTtlMillis(expiresAt))
                .build();
    }

    private LocalDateTime resolveExpiresAt(final WaitingEventMessage message) {
        final WaitingEventSnapshot snapshot = message.snapshot();
        if (snapshot == null) {
            return null;
        }

        return snapshot.callExpiresAt();
    }

    private long resolveMessageTtlMillis(final LocalDateTime expiresAt) {
        final long delayMillis = Duration.between(TimeUtils.nowDateTime(), expiresAt).toMillis();
        return Math.max(delayMillis, IMMEDIATE_TTL_MILLIS);
    }

    private UUID resolveTaskEventId(final WaitingEventMessage message) {
        if (message.eventId() != null) {
            return message.eventId();
        }

        return UUID.randomUUID();
    }

    private String serialize(final WaitingExpireTaskMessage message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (final Exception ex) {
            throw new IllegalStateException("Waiting expire outbox serialization failed", ex);
        }
    }
}
