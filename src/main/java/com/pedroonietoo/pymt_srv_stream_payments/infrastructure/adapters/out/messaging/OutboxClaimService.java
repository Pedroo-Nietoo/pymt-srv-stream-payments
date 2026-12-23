package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxEventJpaEntity;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.SpringDataOutboxRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class OutboxClaimService {

    private final SpringDataOutboxRepository outboxRepository;
    private final int batchSize;
    private final long leaseSeconds;

    public OutboxClaimService(
            SpringDataOutboxRepository outboxRepository,
            @Value("${app.outbox.batch-size:50}") int batchSize,
            @Value("${app.outbox.claim-lease-seconds:60}") long leaseSeconds
    ) {
        this.outboxRepository = outboxRepository;
        this.batchSize = batchSize;
        this.leaseSeconds = leaseSeconds;
    }

    @Transactional
    public List<OutboxEventJpaEntity> claimAvailable() {
        Instant now = Instant.now();
        List<OutboxEventJpaEntity> events = outboxRepository.findAvailableForClaim(now, batchSize);
        Instant leaseUntil = now.plusSeconds(leaseSeconds);
        events.forEach(event -> event.claimUntil(leaseUntil));
        return events;
    }
}
