package com.freeline.common.event.waiting.dispatcher;

import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.freeline.common.event.waiting.detector.WaitingStatusChangeCommand;
import com.freeline.common.event.waiting.detector.WaitingStatusChangeDetector;
import com.freeline.common.event.waiting.handler.WaitingEventHandler;

@Component
@RequiredArgsConstructor
public class WaitingEventDispatcher {

    private final WaitingStatusChangeDetector waitingStatusChangeDetector;
    private final List<WaitingEventHandler> waitingEventHandlers;

    public void dispatch(final WaitingStatusChangeCommand command) {
        waitingStatusChangeDetector.detect(command)
                .ifPresent(message -> waitingEventHandlers.forEach(handler -> handler.handle(message)));
    }
}
