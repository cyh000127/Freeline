package com.freeline.common.outbox.service;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.annotation.PreDestroy;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxDispatchTrigger {

    private final ExecutorService executorService = Executors.newSingleThreadExecutor(new OutboxDispatchThreadFactory());
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final OutboxDispatchService outboxDispatchService;

    public void requestDispatchAfterCommit() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            requestDispatchNow();
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                requestDispatchNow();
            }
        });
    }

    public void requestDispatchNow() {
        if (!running.compareAndSet(false, true)) {
            return;
        }

        executorService.submit(() -> {
            try {
                dispatchUntilDrained();
            } catch (final RuntimeException ex) {
                log.warn("[Outbox] immediate dispatch failed", ex);
            } finally {
                running.set(false);
            }
        });
    }

    @PreDestroy
    public void shutdown() {
        executorService.shutdown();
    }

    private void dispatchUntilDrained() {
        int dispatchedCount = outboxDispatchService.dispatchPendingBatch();
        while (dispatchedCount > 0) {
            dispatchedCount = outboxDispatchService.dispatchPendingBatch();
        }
    }

    private static class OutboxDispatchThreadFactory implements ThreadFactory {

        @Override
        public Thread newThread(final Runnable runnable) {
            final Thread thread = new Thread(runnable, "outbox-dispatch-trigger");
            thread.setDaemon(true);
            return thread;
        }
    }
}
