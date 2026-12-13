package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.SpringDataOutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class OutboxRedriveService {

    private final SpringDataOutboxRepository outboxRepository;

    public OutboxRedriveService(SpringDataOutboxRepository outboxRepository) {
        this.outboxRepository = outboxRepository;
    }

    @Transactional
    public void redrive(UUID eventId) {
        var event = outboxRepository.findById(eventId)
                .orElseThrow(() -> new OutboxEventNotFoundException(eventId));
        event.redrive();
    }
}
