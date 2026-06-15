package com.freeline.common.event.waiting.dispatcher;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.freeline.common.event.waiting.detector.WaitingStatusChangeCommand;
import com.freeline.common.event.waiting.detector.WaitingStatusChangeDetector;
import com.freeline.common.event.waiting.handler.WaitingEventHandler;
import com.freeline.common.event.waiting.model.WaitingEventMessage;
import com.freeline.common.event.waiting.model.WaitingEventType;

class WaitingEventDispatcherTest {

    private static final LocalDateTime FIXED_OCCURRED_AT = LocalDateTime.of(2026, 3, 24, 15, 0);

    private final WaitingStatusChangeDetector waitingStatusChangeDetector =
            Mockito.mock(WaitingStatusChangeDetector.class);
    private final WaitingEventHandler waitingEventHandler =
            Mockito.mock(WaitingEventHandler.class);
    private final WaitingEventDispatcher waitingEventDispatcher =
            new WaitingEventDispatcher(waitingStatusChangeDetector, List.of(waitingEventHandler));

    @Test
    @DisplayName("감지된 이벤트가 있으면 waiting 이벤트 핸들러에 전달한다")
    void 감지된_이벤트가_있으면_waiting_이벤트_핸들러에_전달한다() {
        final WaitingStatusChangeCommand command = new WaitingStatusChangeCommand(
                WaitingEventType.WAITING_CALLED,
                1L,
                2L,
                3L,
                "WAITING",
                "CALLED"
        );
        final WaitingEventMessage message = WaitingEventMessage.builder()
                .schemaVersion(1)
                .eventId(UUID.randomUUID())
                .eventType(WaitingEventType.WAITING_CALLED)
                .waitingId(1L)
                .boothId(2L)
                .visitorId(3L)
                .previousStatus("WAITING")
                .currentStatus("CALLED")
                .occurredAt(FIXED_OCCURRED_AT)
                .snapshot(null)
                .build();

        Mockito.when(waitingStatusChangeDetector.detect(command))
                .thenReturn(Optional.of(message));

        waitingEventDispatcher.dispatch(command);

        final ArgumentCaptor<WaitingEventMessage> captor = ArgumentCaptor.forClass(WaitingEventMessage.class);
        Mockito.verify(waitingEventHandler).handle(captor.capture());
        Assertions.assertThat(captor.getValue()).isEqualTo(message);
    }

    @Test
    @DisplayName("감지된 이벤트가 없으면 waiting 이벤트 핸들러를 호출하지 않는다")
    void 감지된_이벤트가_없으면_waiting_이벤트_핸들러를_호출하지_않는다() {
        final WaitingStatusChangeCommand command = new WaitingStatusChangeCommand(
                WaitingEventType.WAITING_CALLED,
                1L,
                2L,
                3L,
                "CALLED",
                "CALLED"
        );

        Mockito.when(waitingStatusChangeDetector.detect(command))
                .thenReturn(Optional.empty());

        waitingEventDispatcher.dispatch(command);

        Mockito.verifyNoInteractions(waitingEventHandler);
    }
}
