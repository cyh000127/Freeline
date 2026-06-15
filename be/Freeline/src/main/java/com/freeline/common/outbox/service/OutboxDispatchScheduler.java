package com.freeline.common.outbox.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class OutboxDispatchScheduler {

    private final OutboxDispatchService outboxDispatchService;

    @Scheduled(fixedDelayString = "${app.outbox.fixed-delay-ms:200}")
    public void dispatchPendingEvents() {
        outboxDispatchService.dispatchPendingBatch();
    }
}
