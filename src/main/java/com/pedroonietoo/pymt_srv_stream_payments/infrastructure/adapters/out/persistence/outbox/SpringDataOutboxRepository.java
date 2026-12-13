package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface SpringDataOutboxRepository extends JpaRepository<OutboxEventJpaEntity, UUID> {

    @Query(value = """
            SELECT candidate.* FROM outbox_events candidate
            WHERE ((candidate.status = 'PENDING' AND candidate.next_attempt_at <= :now)
               OR (candidate.status = 'PROCESSING' AND candidate.claim_expires_at <= :now))
              AND NOT EXISTS (
                  SELECT 1 FROM outbox_events predecessor
                  WHERE predecessor.aggregate_type = candidate.aggregate_type
                    AND predecessor.aggregate_id = candidate.aggregate_id
                    AND predecessor.id <> candidate.id
                    AND (predecessor.created_at < candidate.created_at
                      OR (predecessor.created_at = candidate.created_at AND predecessor.id < candidate.id))
                    AND predecessor.status <> 'PROCESSED'
              )
            ORDER BY candidate.next_attempt_at ASC, candidate.created_at ASC, candidate.id ASC
            LIMIT :batchSize
            FOR UPDATE OF candidate SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEventJpaEntity> findAvailableForClaim(
            @Param("now") Instant now,
            @Param("batchSize") int batchSize
    );

    long countByStatus(OutboxStatus status);

    java.util.Optional<OutboxEventJpaEntity> findFirstByStatusOrderByCreatedAtAsc(OutboxStatus status);
}