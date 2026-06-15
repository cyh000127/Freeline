package com.freeline.common.outbox.service;

import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.freeline.common.config.properties.OutboxProperties;
import com.freeline.common.outbox.entity.OutboxEvent;

import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class OutboxMessagePublisher {

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final OutboxProperties outboxProperties;

    public void publish(final OutboxEvent event) {
        final Object payload = deserializePayload(event);

        rabbitTemplate.invoke(operations -> {
            operations.convertAndSend(
                    event.getExchangeName(),
                    event.getRoutingKey(),
                    payload,
                    message -> {
                        if (event.getMessageTtlMillis() != null) {
                            message.getMessageProperties().setExpiration(String.valueOf(event.getMessageTtlMillis()));
                        }
                        return message;
                    }
            );
            operations.waitForConfirmsOrDie(outboxProperties.getPublisherConfirmTimeoutMs());
            return null;
        });
    }

    private Object deserializePayload(final OutboxEvent event) {
        try {
            return objectMapper.readValue(event.getPayload(), Class.forName(event.getPayloadType()));
        } catch (final Exception ex) {
            throw new IllegalStateException("Outbox payload deserialization failed: " + event.getPayloadType(), ex);
        }
    }
}
