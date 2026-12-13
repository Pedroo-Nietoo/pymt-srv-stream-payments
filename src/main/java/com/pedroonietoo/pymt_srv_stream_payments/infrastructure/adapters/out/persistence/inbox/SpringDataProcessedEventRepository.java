package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.inbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

public interface SpringDataProcessedEventRepository extends JpaRepository<ProcessedEventJpaEntity, UUID> {

    @Modifying
    @Query(value = """
            INSERT INTO processed_events (event_id, event_type, aggregate_id, processed_at)
            VALUES (:eventId, :eventType, :aggregateId, :processedAt)
            ON CONFLICT (event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfNew(
            @Param("eventId") UUID eventId,
            @Param("eventType") String eventType,
            @Param("aggregateId") String aggregateId,
            @Param("processedAt") Instant processedAt
    );
}
