package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence;

import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentMethod;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class PaymentJpaEntityTest {

    @Test
    void shouldCreateAndAccessProperties() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();

        PaymentJpaEntity entity = PaymentJpaEntity.builder()
                .id(id)
                .customerId("cust-1")
                .idempotencyKey("idemp-1")
                .amount(new BigDecimal("100"))
                .currency("BRL")
                .method(PaymentMethod.PIX)
                .status(PaymentStatus.PENDING)
                .failureReason("reason")
                .createdAt(now)
                .updatedAt(now)
                .build();

        assertEquals(id, entity.getId());
        assertEquals("cust-1", entity.getCustomerId());
        assertEquals("idemp-1", entity.getIdempotencyKey());
        assertEquals(new BigDecimal("100"), entity.getAmount());
        assertEquals("BRL", entity.getCurrency());
        assertEquals(PaymentMethod.PIX, entity.getMethod());
        assertEquals(PaymentStatus.PENDING, entity.getStatus());
        assertEquals("reason", entity.getFailureReason());
        assertEquals(now, entity.getCreatedAt());
        assertEquals(now, entity.getUpdatedAt());
    }

    @Test
    void shouldCallProtectedConstructorForCoverage() throws Exception {
        java.lang.reflect.Constructor<PaymentJpaEntity> constructor = PaymentJpaEntity.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        PaymentJpaEntity instance = constructor.newInstance();
        assertNotNull(instance);
    }
}