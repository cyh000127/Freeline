package com.freeline.domain.pushnotification.service;

import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;

import com.freeline.common.event.waiting.model.WaitingEventMessage;
import com.freeline.common.event.waiting.model.WaitingEventType;
import com.freeline.domain.booth.entity.BoothWaiting;
import com.freeline.domain.booth.entity.WaitingStatus;
import com.freeline.domain.booth.repository.BoothWaitingRepository;
import com.freeline.domain.pushnotification.dto.message.WaitingFcmTaskMessage;
import com.freeline.domain.pushnotification.dto.request.PushNotificationSendReqDto;
import com.freeline.domain.pushnotification.dto.response.PushNotificationSendResDto;
import com.freeline.domain.pushnotification.entity.PushNotificationType;
import com.freeline.domain.waiting.service.WaitingPolicyResolver;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.Notification;

@EnabledIfSystemProperty(named = "benchmark.rabbitmq-fcm-real", matches = "true")
class WaitingFcmConsumerRealFcmBenchmarkTest {

    private static final int DEFAULT_MESSAGE_COUNT = 240;
    private static final int DEFAULT_WORKER_COUNT = 1;
    private static final int DEFAULT_WARM_UP_COUNT = 0;
    private static final int DEFAULT_ITERATION_COUNT = 3;
    private static final long WAITING_ID = 301L;
    private static final long BOOTH_ID = 12L;
    private static final long VISITOR_ID = 21L;
    private static final String SCENARIO = "fcm-consumer-real-fcm-send-api";
    private static final String TARGET_TYPE_TOPIC = "topic";
    private static final String TARGET_TYPE_TOKEN = "token";

    @Test
    void measureWaitingFcmConsumerDrainTimeWithRealFcmSendApi() throws Exception {
        final BenchmarkSettings settings = BenchmarkSettings.fromSystemProperties();
        final FirebaseApp firebaseApp = initializeFirebaseApp(settings);

        try {
            final FirebaseMessaging firebaseMessaging = FirebaseMessaging.getInstance(firebaseApp);

            for (int index = 0; index < settings.warmUpCount(); index++) {
                runOnce(settings, firebaseMessaging);
            }

            writeResults(settings, firebaseMessaging);
        } finally {
            firebaseApp.delete();
        }
    }

    private void writeResults(
            final BenchmarkSettings settings,
            final FirebaseMessaging firebaseMessaging
    ) throws Exception {
        Files.createDirectories(settings.output().getParent());

        try (BufferedWriter writer = Files.newBufferedWriter(settings.output())) {
            writer.write("stage,iteration,scenario,message_count,worker_count,target_type,target_name,"
                    + "attempted_count,success_count,failure_count,drain_time_ms,throughput_per_sec,"
                    + "avg_consume_latency_ms,p95_consume_latency_ms,max_consume_latency_ms");
            writer.newLine();

            for (int iteration = 1; iteration <= settings.iterationCount(); iteration++) {
                final BenchmarkResult result = runOnce(settings, firebaseMessaging);

                writer.write(String.format(
                        Locale.ROOT,
                        "%s,%d,%s,%d,%d,%s,%s,%d,%d,%d,%.3f,%.3f,%.3f,%.3f,%.3f",
                        settings.stage(),
                        iteration,
                        SCENARIO,
                        settings.messageCount(),
                        settings.workerCount(),
                        settings.targetType(),
                        settings.targetLabel(),
                        result.attemptedCount(),
                        result.successCount(),
                        result.failureCount(),
                        result.drainTimeMillis(),
                        result.throughputPerSecond(),
                        result.averageConsumeLatencyMillis(),
                        result.p95ConsumeLatencyMillis(),
                        result.maxConsumeLatencyMillis()
                ));
                writer.newLine();
            }
        }
    }

    private BenchmarkResult runOnce(
            final BenchmarkSettings settings,
            final FirebaseMessaging firebaseMessaging
    ) throws Exception {
        final RealFcmPushNotificationService pushNotificationService =
                new RealFcmPushNotificationService(settings, firebaseMessaging);
        final WaitingFcmEventConsumer consumer = new WaitingFcmEventConsumer(
                pushNotificationService,
                new NoOpWaitingFcmDelayPublisher(),
                boothWaitingRepository(),
                new WaitingPolicyResolver(null, null, null)
        );
        final ConcurrentLinkedQueue<WaitingEventMessage> queue =
                new ConcurrentLinkedQueue<>(messages(settings.messageCount()));
        final ConcurrentLinkedQueue<Double> latencies = new ConcurrentLinkedQueue<>();
        final ExecutorService executorService = Executors.newFixedThreadPool(settings.workerCount());
        final List<Future<?>> futures = new ArrayList<>();
        final long startedAt = System.nanoTime();

        for (int index = 0; index < settings.workerCount(); index++) {
            futures.add(executorService.submit(() -> consumeUntilEmpty(queue, consumer, latencies)));
        }

        for (Future<?> future : futures) {
            future.get();
        }

        executorService.shutdown();
        executorService.awaitTermination(30, TimeUnit.SECONDS);

        final double drainTimeMillis = (System.nanoTime() - startedAt) / 1_000_000.0;
        return BenchmarkResult.from(
                pushNotificationService.attemptedCount(),
                pushNotificationService.successCount(),
                pushNotificationService.failureCount(),
                drainTimeMillis,
                new ArrayList<>(latencies)
        );
    }

    private void consumeUntilEmpty(
            final ConcurrentLinkedQueue<WaitingEventMessage> queue,
            final WaitingFcmEventConsumer consumer,
            final ConcurrentLinkedQueue<Double> latencies
    ) {
        WaitingEventMessage message = queue.poll();
        while (message != null) {
            final long startedAt = System.nanoTime();
            consumer.consume(message);
            latencies.add((System.nanoTime() - startedAt) / 1_000_000.0);
            message = queue.poll();
        }
    }

    private BoothWaitingRepository boothWaitingRepository() {
        final BoothWaitingRepository repository = Mockito.mock(BoothWaitingRepository.class);
        final LocalDateTime now = LocalDateTime.now();
        final BoothWaiting waiting = BoothWaiting.builder()
                .id(WAITING_ID)
                .boothId(BOOTH_ID)
                .visitorId(VISITOR_ID)
                .status(WaitingStatus.CALLED)
                .calledAt(now)
                .callExpiresAt(now.plusMinutes(3))
                .build();

        Mockito.when(repository.findById(Mockito.anyLong())).thenReturn(Optional.of(waiting));
        return repository;
    }

    private List<WaitingEventMessage> messages(final int messageCount) {
        final List<WaitingEventMessage> messages = new ArrayList<>();
        for (int index = 1; index <= messageCount; index++) {
            messages.add(WaitingEventMessage.builder()
                    .schemaVersion(1)
                    .eventId(UUID.randomUUID())
                    .eventType(WaitingEventType.WAITING_CALLED)
                    .waitingId(WAITING_ID)
                    .boothId(BOOTH_ID)
                    .visitorId(VISITOR_ID)
                    .previousStatus(WaitingStatus.WAITING.name())
                    .currentStatus(WaitingStatus.CALLED.name())
                    .occurredAt(LocalDateTime.now())
                    .snapshot(null)
                    .build());
        }
        return messages;
    }

    private FirebaseApp initializeFirebaseApp(final BenchmarkSettings settings) throws IOException {
        try (InputStream serviceAccount = serviceAccountStream(settings)) {
            final FirebaseOptions options = FirebaseOptions.builder()
                    .setCredentials(GoogleCredentials.fromStream(serviceAccount))
                    .setProjectId(settings.firebaseProjectId())
                    .build();

            return FirebaseApp.initializeApp(options, "benchmark-" + UUID.randomUUID());
        }
    }

    private InputStream serviceAccountStream(final BenchmarkSettings settings) throws IOException {
        if (hasText(settings.firebaseServiceAccountBase64())) {
            final String cleanBase64 = settings.firebaseServiceAccountBase64().replaceAll("\\s+", "");
            return new ByteArrayInputStream(Base64.getDecoder().decode(cleanBase64));
        }

        if (hasText(settings.firebaseServiceAccountPath())) {
            return Files.newInputStream(Path.of(settings.firebaseServiceAccountPath()));
        }

        throw new IllegalArgumentException(
                "Firebase service account is required. "
                        + "Set FIREBASE_SERVICE_ACCOUNT_BASE64 or FIREBASE_SERVICE_ACCOUNT_PATH."
        );
    }

    private static class RealFcmPushNotificationService extends PushNotificationService {

        private final BenchmarkSettings settings;
        private final FirebaseMessaging firebaseMessaging;
        private final AtomicInteger nextTokenIndex = new AtomicInteger();
        private final AtomicInteger attemptedCount = new AtomicInteger();
        private final AtomicInteger successCount = new AtomicInteger();
        private final AtomicInteger failureCount = new AtomicInteger();

        RealFcmPushNotificationService(
                final BenchmarkSettings settings,
                final FirebaseMessaging firebaseMessaging
        ) {
            super(null, null, null, null, null);
            this.settings = settings;
            this.firebaseMessaging = firebaseMessaging;
        }

        @Override
        public boolean isConfigured() {
            return true;
        }

        @Override
        public PushNotificationSendResDto sendNotification(
                final Long waitingId,
                final PushNotificationSendReqDto request
        ) {
            attemptedCount.incrementAndGet();

            try {
                firebaseMessaging.send(message(request.notificationType()));
                successCount.incrementAndGet();
            } catch (final Exception exception) {
                failureCount.incrementAndGet();
                if (!settings.continueOnFcmError()) {
                    throw new IllegalStateException("FCM send API call failed", exception);
                }
            }

            return PushNotificationSendResDto.builder()
                    .waitingId(waitingId)
                    .visitorId(VISITOR_ID)
                    .boothId(BOOTH_ID)
                    .notificationType(request.notificationType())
                    .status(WaitingStatus.CALLED.name())
                    .calledAt(LocalDateTime.now())
                    .expiredAt(LocalDateTime.now().plusMinutes(3))
                    .targetCount(1)
                    .build();
        }

        private Message message(final PushNotificationType notificationType) {
            final Message.Builder builder = Message.builder()
                    .setNotification(Notification.builder()
                            .setTitle(notificationType.resolveTitle())
                            .setBody(notificationType.resolveBody("Freeline benchmark booth", ""))
                            .build())
                    .putAllData(data(notificationType));

            if (TARGET_TYPE_TOKEN.equals(settings.targetType())) {
                return builder.setToken(nextToken()).build();
            }

            return builder.setTopic(settings.topic()).build();
        }

        private Map<String, String> data(final PushNotificationType notificationType) {
            final Map<String, String> data = new LinkedHashMap<>();
            data.put("type", notificationType.name());
            data.put("waitingId", String.valueOf(WAITING_ID));
            data.put("boothId", String.valueOf(BOOTH_ID));
            data.put("benchmark", "true");
            return data;
        }

        private String nextToken() {
            final int index = Math.floorMod(
                    nextTokenIndex.getAndIncrement(),
                    settings.fcmTokens().size()
            );
            return settings.fcmTokens().get(index);
        }

        int attemptedCount() {
            return attemptedCount.get();
        }

        int successCount() {
            return successCount.get();
        }

        int failureCount() {
            return failureCount.get();
        }
    }

    private static class NoOpWaitingFcmDelayPublisher extends WaitingFcmDelayPublisher {

        NoOpWaitingFcmDelayPublisher() {
            super(null, null);
        }

        @Override
        public void publish(final WaitingFcmTaskMessage message, final java.time.Duration delay) {
        }
    }

    private record BenchmarkSettings(
            String stage,
            int messageCount,
            int workerCount,
            int warmUpCount,
            int iterationCount,
            Path output,
            String firebaseProjectId,
            String firebaseServiceAccountBase64,
            String firebaseServiceAccountPath,
            String targetType,
            String topic,
            List<String> fcmTokens,
            boolean continueOnFcmError
    ) {

        static BenchmarkSettings fromSystemProperties() {
            final String stage = setting("benchmark.rabbitmq-fcm-real.stage", "stage-unknown");
            final int messageCount = intSetting("benchmark.rabbitmq-fcm-real.message-count", DEFAULT_MESSAGE_COUNT);
            final int workerCount = intSetting("benchmark.rabbitmq-fcm-real.worker-count", DEFAULT_WORKER_COUNT);
            final int warmUpCount = intSetting("benchmark.rabbitmq-fcm-real.warm-up", DEFAULT_WARM_UP_COUNT);
            final int iterationCount = intSetting(
                    "benchmark.rabbitmq-fcm-real.iterations",
                    DEFAULT_ITERATION_COUNT
            );
            final Path output = Path.of(setting(
                    "benchmark.rabbitmq-fcm-real.output",
                    "build/measurements/rabbitmq-fcm-real/" + stage + ".csv"
            ));
            final String projectId = requiredSetting(
                    "benchmark.rabbitmq-fcm-real.firebase-project-id",
                    "FIREBASE_PROJECT_ID"
            );
            final String serviceAccountBase64 = setting(
                    "benchmark.rabbitmq-fcm-real.firebase-service-account-base64",
                    env("FIREBASE_SERVICE_ACCOUNT_BASE64", "")
            );
            final String serviceAccountPath = setting(
                    "benchmark.rabbitmq-fcm-real.firebase-service-account-path",
                    env("FIREBASE_SERVICE_ACCOUNT_PATH", "")
            );
            final String targetType = setting(
                    "benchmark.rabbitmq-fcm-real.target-type",
                    env("FCM_BENCHMARK_TARGET_TYPE", TARGET_TYPE_TOPIC)
            ).toLowerCase(Locale.ROOT);
            final String topic = setting(
                    "benchmark.rabbitmq-fcm-real.topic",
                    env("FCM_BENCHMARK_TOPIC", "freeline-benchmark")
            );
            final List<String> tokens = tokens(setting(
                    "benchmark.rabbitmq-fcm-real.fcm-tokens",
                    env("FCM_TEST_TOKENS", "")
            ));
            final boolean continueOnError = booleanSetting(
                    "benchmark.rabbitmq-fcm-real.continue-on-fcm-error",
                    false
            );

            validateTarget(targetType, topic, tokens);
            return new BenchmarkSettings(
                    stage,
                    messageCount,
                    workerCount,
                    warmUpCount,
                    iterationCount,
                    output,
                    projectId,
                    serviceAccountBase64,
                    serviceAccountPath,
                    targetType,
                    topic,
                    tokens,
                    continueOnError
            );
        }

        String targetLabel() {
            if (TARGET_TYPE_TOKEN.equals(targetType)) {
                return "token-count-" + fcmTokens.size();
            }

            return topic;
        }

        private static void validateTarget(
                final String targetType,
                final String topic,
                final List<String> tokens
        ) {
            if (TARGET_TYPE_TOPIC.equals(targetType) && hasText(topic)) {
                return;
            }

            if (TARGET_TYPE_TOKEN.equals(targetType) && !tokens.isEmpty()) {
                return;
            }

            throw new IllegalArgumentException(
                    "Set target-type=topic with a topic or target-type=token with FCM_TEST_TOKENS."
            );
        }
    }

    private record BenchmarkResult(
            int attemptedCount,
            int successCount,
            int failureCount,
            double drainTimeMillis,
            double throughputPerSecond,
            double averageConsumeLatencyMillis,
            double p95ConsumeLatencyMillis,
            double maxConsumeLatencyMillis
    ) {

        static BenchmarkResult from(
                final int attemptedCount,
                final int successCount,
                final int failureCount,
                final double drainTimeMillis,
                final List<Double> latencies
        ) {
            latencies.sort(Comparator.naturalOrder());
            final double average = latencies.stream()
                    .mapToDouble(Double::doubleValue)
                    .average()
                    .orElse(0.0);
            final double p95 = percentile(latencies, 0.95);
            final double max = latencies.isEmpty() ? 0.0 : latencies.get(latencies.size() - 1);
            final double throughput = attemptedCount / (drainTimeMillis / 1_000.0);
            return new BenchmarkResult(
                    attemptedCount,
                    successCount,
                    failureCount,
                    drainTimeMillis,
                    throughput,
                    average,
                    p95,
                    max
            );
        }

        private static double percentile(final List<Double> sortedValues, final double percentile) {
            if (sortedValues.isEmpty()) {
                return 0.0;
            }

            final int index = Math.min(
                    sortedValues.size() - 1,
                    (int) Math.ceil(sortedValues.size() * percentile) - 1
            );
            return sortedValues.get(index);
        }
    }

    private static String requiredSetting(final String propertyName, final String envName) {
        final String value = setting(propertyName, env(envName, ""));
        if (!hasText(value)) {
            throw new IllegalArgumentException(propertyName + " or " + envName + " is required.");
        }

        return value;
    }

    private static String setting(final String name, final String defaultValue) {
        final String value = System.getProperty(name);
        if (hasText(value)) {
            return value.strip();
        }

        return defaultValue.strip();
    }

    private static int intSetting(final String name, final int defaultValue) {
        return Integer.parseInt(setting(name, String.valueOf(defaultValue)));
    }

    private static boolean booleanSetting(final String name, final boolean defaultValue) {
        return Boolean.parseBoolean(setting(name, String.valueOf(defaultValue)));
    }

    private static String env(final String name, final String defaultValue) {
        final String value = System.getenv(name);
        if (hasText(value)) {
            return value.strip();
        }

        return defaultValue.strip();
    }

    private static List<String> tokens(final String rawTokens) {
        if (!hasText(rawTokens)) {
            return List.of();
        }

        final List<String> tokens = new ArrayList<>();
        for (String rawToken : rawTokens.split(",")) {
            final String token = rawToken.trim();
            if (hasText(token)) {
                tokens.add(token);
            }
        }
        return List.copyOf(tokens);
    }

    private static boolean hasText(final String value) {
        return value != null && !value.isBlank();
    }
}
