package com.freeline.common.event.waiting.handler;

import com.freeline.common.event.waiting.model.WaitingEventMessage;

public interface WaitingEventHandler {

    void handle(WaitingEventMessage message);
}
