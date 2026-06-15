package com.freeline.common.outbox.dto;

import java.util.UUID;

import lombok.Builder;

@Builder
public record OutboxEventCreateCommand(
        UUID id,
        String aggregateType,
        Long aggregateId,
        String eventType,
        String channel,
        String exchangeName,
        String routingKey,
        String payloadType,
        String payload,
        Long messageTtlMillis
) {
}
