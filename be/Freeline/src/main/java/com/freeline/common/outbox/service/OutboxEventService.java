package com.freeline.common.outbox.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.freeline.common.outbox.dto.OutboxEventCreateCommand;
import com.freeline.common.outbox.entity.OutboxEvent;
import com.freeline.common.outbox.entity.OutboxEventStatus;
import com.freeline.common.outbox.repository.OutboxEventRepository;
import com.freeline.common.util.TimeUtils;

@Service
@Transactional
@RequiredArgsConstructor
public class OutboxEventService {

    private final OutboxEventRepository outboxEventRepository;

    public void saveAll(final List<OutboxEventCreateCommand> commands) {
        if (commands.isEmpty()) {
            return;
        }

        outboxEventRepository.saveAll(commands.stream()
                .map(this::toEntity)
                .toList());
    }

    private OutboxEvent toEntity(final OutboxEventCreateCommand command) {
        final LocalDateTime now = TimeUtils.nowDateTime();

        return OutboxEvent.builder()
                .id(command.id())
                .aggregateType(command.aggregateType())
                .aggregateId(command.aggregateId())
                .eventType(command.eventType())
                .channel(command.channel())
                .exchangeName(command.exchangeName())
                .routingKey(command.routingKey())
                .payloadType(command.payloadType())
                .payload(command.payload())
                .messageTtlMillis(command.messageTtlMillis())
                .status(OutboxEventStatus.PENDING)
                .retryCount(0)
                .nextRetryAt(now)
                .build();
    }
}
