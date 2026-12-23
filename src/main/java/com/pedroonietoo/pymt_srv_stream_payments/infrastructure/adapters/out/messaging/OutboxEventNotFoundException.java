package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging;

import java.util.UUID;

public class OutboxEventNotFoundException extends RuntimeException {
    public OutboxEventNotFoundException(UUID eventId) {
        super("Outbox event not found: " + eventId);
    }
}
