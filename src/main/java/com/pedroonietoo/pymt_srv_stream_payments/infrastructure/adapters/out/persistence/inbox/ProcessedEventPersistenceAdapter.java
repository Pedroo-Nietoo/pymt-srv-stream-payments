package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.inbox;

import com.pedroonietoo.pymt_srv_stream_payments.application.ports.out.ProcessedEventPort;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
public class ProcessedEventPersistenceAdapter implements ProcessedEventPort {

    private final SpringDataProcessedEventRepository repository;

    public ProcessedEventPersistenceAdapter(SpringDataProcessedEventRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean registerIfNew(UUID eventId, String eventType, String aggregateId, Instant processedAt) {
        return repository.insertIfNew(eventId, eventType, aggregateId, processedAt) == 1;
    }
}
