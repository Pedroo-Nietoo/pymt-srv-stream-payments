package com.pedroonietoo.pymt_srv_stream_payments.domain.models;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentStatusTest {

    @Test
    void pendingShouldTransitionToValidStates() {
        assertTrue(PaymentStatus.PENDING.canTransitionTo(PaymentStatus.PROCESSING));
        assertTrue(PaymentStatus.PENDING.canTransitionTo(PaymentStatus.FAILED));
        assertTrue(PaymentStatus.PENDING.canTransitionTo(PaymentStatus.CANCELLED));
        assertTrue(PaymentStatus.PENDING.canTransitionTo(PaymentStatus.APPROVED));
        assertTrue(PaymentStatus.PENDING.canTransitionTo(PaymentStatus.CANCELLATION_REQUESTED));
    }

    @Test
    void processingShouldTransitionToValidStates() {
        assertTrue(PaymentStatus.PROCESSING.canTransitionTo(PaymentStatus.APPROVED));
        assertTrue(PaymentStatus.PROCESSING.canTransitionTo(PaymentStatus.FAILED));
        assertTrue(PaymentStatus.PROCESSING.canTransitionTo(PaymentStatus.CANCELLED));
        assertTrue(PaymentStatus.PROCESSING.canTransitionTo(PaymentStatus.CANCELLATION_REQUESTED));
        assertFalse(PaymentStatus.PROCESSING.canTransitionTo(PaymentStatus.PENDING));
    }

    @Test
    void terminalStatesShouldNotTransitionToAnything() {
        assertFalse(PaymentStatus.APPROVED.canTransitionTo(PaymentStatus.PENDING));
        assertFalse(PaymentStatus.APPROVED.canTransitionTo(PaymentStatus.FAILED));
        assertFalse(PaymentStatus.FAILED.canTransitionTo(PaymentStatus.PROCESSING));
        assertFalse(PaymentStatus.CANCELLED.canTransitionTo(PaymentStatus.PENDING));
    }

    @Test
    void shouldMatchTheCompleteTransitionMatrix() {
        Map<PaymentStatus, EnumSet<PaymentStatus>> validTransitions = Map.of(
                PaymentStatus.PENDING, EnumSet.of(
                        PaymentStatus.PROCESSING, PaymentStatus.APPROVED, PaymentStatus.FAILED,
                        PaymentStatus.CANCELLATION_REQUESTED, PaymentStatus.CANCELLED
                ),
                PaymentStatus.PROCESSING, EnumSet.of(
                        PaymentStatus.APPROVED, PaymentStatus.FAILED,
                        PaymentStatus.CANCELLATION_REQUESTED, PaymentStatus.CANCELLED
                ),
                PaymentStatus.CANCELLATION_REQUESTED, EnumSet.of(
                        PaymentStatus.PROCESSING, PaymentStatus.APPROVED,
                        PaymentStatus.FAILED, PaymentStatus.CANCELLED
                ),
                PaymentStatus.APPROVED, EnumSet.noneOf(PaymentStatus.class),
                PaymentStatus.FAILED, EnumSet.noneOf(PaymentStatus.class),
                PaymentStatus.CANCELLED, EnumSet.noneOf(PaymentStatus.class)
        );

        for (PaymentStatus current : PaymentStatus.values()) {
            for (PaymentStatus next : PaymentStatus.values()) {
                if (validTransitions.get(current).contains(next)) {
                    assertTrue(current.canTransitionTo(next), current + " -> " + next);
                } else {
                    assertFalse(current.canTransitionTo(next), current + " -> " + next);
                }
            }
        }
    }
}