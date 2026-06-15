package com.freeline.common.event.waiting.outbox;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.freeline.common.config.properties.RabbitMqWaitingProperties;
import com.freeline.common.event.waiting.handler.WaitingEventHandler;
import com.freeline.common.event.waiting.model.WaitingEventChannel;
import com.freeline.common.event.waiting.model.WaitingEventMessage;
import com.freeline.common.event.waiting.publisher.WaitingEventRoutingKeys;
import com.freeline.common.outbox.dto.OutboxEventCreateCommand;
import com.freeline.common.outbox.service.OutboxDispatchTrigger;
import com.freeline.common.outbox.service.OutboxEventService;

import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class WaitingEventOutboxHandler implements WaitingEventHandler {

    private static final String AGGREGATE_TYPE = "WAITING";

    private final OutboxEventService outboxEventService;
    private final OutboxDispatchTrigger outboxDispatchTrigger;
    private final RabbitMqWaitingProperties rabbitMqWaitingProperties;
    private final ObjectMapper objectMapper;

    @Override
    public void handle(final WaitingEventMessage message) {
        final List<OutboxEventCreateCommand> commands = new ArrayList<>();

        if (shouldPublishSse(message)) {
            commands.add(toCommand(WaitingEventChannel.SSE, message));
        }

        if (message.eventType().isFcmTarget()) {
            commands.add(toCommand(WaitingEventChannel.FCM, message));
        }

        if (commands.isEmpty()) {
            return;
        }

        outboxEventService.saveAll(commands);
        outboxDispatchTrigger.requestDispatchAfterCommit();
    }

    private OutboxEventCreateCommand toCommand(
            final WaitingEventChannel channel,
            final WaitingEventMessage message
    ) {
        return OutboxEventCreateCommand.builder()
                .id(UUID.randomUUID())
                .aggregateType(AGGREGATE_TYPE)
                .aggregateId(message.waitingId())
                .eventType(message.eventType().name())
                .channel(channel.name())
                .exchangeName(rabbitMqWaitingProperties.getExchange())
                .routingKey(WaitingEventRoutingKeys.toRoutingKey(channel, message.eventType()))
                .payloadType(WaitingEventMessage.class.getName())
                .payload(serialize(message))
                .messageTtlMillis(null)
                .build();
    }

    private boolean shouldPublishSse(final WaitingEventMessage message) {
        if (!message.eventType().isSseTarget()) {
            return false;
        }

        return !"NONE".equals(resolveSection(message.previousStatus()))
                || !"NONE".equals(resolveSection(message.currentStatus()));
    }

    private String resolveSection(final String status) {
        if (status == null) {
            return "NONE";
        }

        return switch (status) {
            case "CALLED", "REGISTERED" -> "FRONT_QUEUE";
            case "ENTERED" -> "IN_USE";
            default -> "NONE";
        };
    }

    private String serialize(final WaitingEventMessage message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (final Exception ex) {
            throw new IllegalStateException("Waiting event outbox serialization failed", ex);
        }
    }
}
