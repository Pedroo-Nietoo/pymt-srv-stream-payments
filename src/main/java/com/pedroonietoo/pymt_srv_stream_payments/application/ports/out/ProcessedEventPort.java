package com.pedroonietoo.pymt_srv_stream_payments.application.ports.out;

import java.time.Instant;
import java.util.UUID;

public interface ProcessedEventPort {
    boolean registerIfNew(UUID eventId, String eventType, String aggregateId, Instant processedAt);
}
