package com.freeline.common.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@ConfigurationProperties(prefix = "app.outbox")
public class OutboxProperties {

    private boolean enabled = true;
    private int batchSize = 100;
    private long fixedDelayMs = 200L;
    private int maxAttempts = 10;
    private long initialBackoffMs = 1_000L;
    private long maxBackoffMs = 60_000L;
    private long publisherConfirmTimeoutMs = 5_000L;
}
