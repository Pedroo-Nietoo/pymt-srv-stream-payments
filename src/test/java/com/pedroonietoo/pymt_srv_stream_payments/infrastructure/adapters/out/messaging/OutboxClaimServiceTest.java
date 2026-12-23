package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxEventJpaEntity;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.SpringDataOutboxRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxClaimServiceTest {

    @Mock
    private SpringDataOutboxRepository outboxRepository;

    @Test
    void shouldClaimAvailableEventsWithConfiguredBatchSizeAndLease() {
        OutboxClaimService service = new OutboxClaimService(outboxRepository, 50, 60);
        OutboxEventJpaEntity event = new OutboxEventJpaEntity(
                UUID.randomUUID(), "Payment", "pay-1", "PAYMENT_INITIATED", "{}"
        );
        when(outboxRepository.findAvailableForClaim(any(Instant.class), eq(50)))
                .thenReturn(List.of(event));

        Instant before = Instant.now();
        List<OutboxEventJpaEntity> claimed = service.claimAvailable();
        Instant after = Instant.now();

        assertEquals(1, claimed.size());
        assertEquals(OutboxStatus.PROCESSING, event.getStatus());
        assertNotNull(event.getClaimExpiresAt());
        assertTrue(!event.getClaimExpiresAt().isBefore(before.plusSeconds(60)));
        assertTrue(!event.getClaimExpiresAt().isAfter(after.plusSeconds(60).plusSeconds(1)));
        verify(outboxRepository).findAvailableForClaim(any(Instant.class), eq(50));
    }
}
