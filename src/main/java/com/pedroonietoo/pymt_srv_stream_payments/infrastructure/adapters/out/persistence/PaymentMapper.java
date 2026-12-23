package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence;

import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Money;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;

public final class PaymentMapper {

    private PaymentMapper() { }

    public static PaymentJpaEntity toJpaEntity(Payment domain) {
        return domain == null ? null : PaymentJpaEntity.builder()
                .id(domain.getId())
                .customerId(domain.getCustomerId())
                .idempotencyKey(domain.getIdempotencyKey())
                .amount(domain.getMoney().amount())
                .currency(domain.getMoney().currency())
                .method(domain.getMethod())
                .status(domain.getStatus())
                .failureReason(domain.getFailureReason())
                .createdAt(domain.getCreatedAt())
                .updatedAt(domain.getUpdatedAt())
                .version(domain.getVersion())
                .build();
    }

    public static Payment toDomain(PaymentJpaEntity entity) {
        return entity == null ? null : Payment.builder()
                .id(entity.getId())
                .customerId(entity.getCustomerId())
                .idempotencyKey(entity.getIdempotencyKey())
                .money(Money.of(entity.getAmount(), entity.getCurrency()))
                .method(entity.getMethod())
                .status(entity.getStatus())
                .failureReason(entity.getFailureReason())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .version(entity.getVersion())
                .build();
    }
}
