package com.freeline.common.outbox.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.freeline.common.config.properties.OutboxProperties;
import com.freeline.common.outbox.entity.OutboxEvent;
import com.freeline.common.outbox.repository.OutboxEventRepository;
import com.freeline.common.util.TimeUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxDispatchService {

    private static final int MAX_ERROR_LENGTH = 2_000;

    private final OutboxEventRepository outboxEventRepository;
    private final OutboxMessagePublisher outboxMessagePublisher;
    private final OutboxProperties outboxProperties;

    @Transactional
    public int dispatchPendingBatch() {
        if (!outboxProperties.isEnabled()) {
            return 0;
        }

        final LocalDateTime now = TimeUtils.nowDateTime();
        final List<OutboxEvent> events = outboxEventRepository.findDispatchableEvents(
                now,
                outboxProperties.getBatchSize()
        );

        events.forEach(this::dispatch);
        return events.size();
    }

    private void dispatch(final OutboxEvent event) {
        try {
            outboxMessagePublisher.publish(event);
            event.markPublished(TimeUtils.nowDateTime());
            log.info(
                    "[Outbox] event publish complete {eventId: {}, eventType: {}, channel: {}, routingKey: {}}",
                    event.getId(),
                    event.getEventType(),
                    event.getChannel(),
                    event.getRoutingKey()
            );
        } catch (final RuntimeException ex) {
            final long retryDelayMillis = resolveRetryDelayMillis(event.getRetryCount() + 1);
            event.markFailed(
                    TimeUtils.nowDateTime(),
                    outboxProperties.getMaxAttempts(),
                    retryDelayMillis,
                    truncateError(ex)
            );
            log.warn(
                    "[Outbox] event publish failed {eventId: {}, eventType: {}, channel: {}, retryCount: {}}",
                    event.getId(),
                    event.getEventType(),
                    event.getChannel(),
                    event.getRetryCount(),
                    ex
            );
        }
    }

    private long resolveRetryDelayMillis(final int nextRetryCount) {
        final long multiplier = 1L << Math.min(nextRetryCount - 1, 30);
        final long delayMillis = outboxProperties.getInitialBackoffMs() * multiplier;
        return Math.min(delayMillis, outboxProperties.getMaxBackoffMs());
    }

    private String truncateError(final RuntimeException ex) {
        final String message = ex.getClass().getSimpleName() + ": " + ex.getMessage();
        if (message.length() <= MAX_ERROR_LENGTH) {
            return message;
        }

        return message.substring(0, MAX_ERROR_LENGTH);
    }
}
