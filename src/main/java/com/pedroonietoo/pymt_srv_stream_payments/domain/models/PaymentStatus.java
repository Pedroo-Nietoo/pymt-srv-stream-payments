package com.pedroonietoo.pymt_srv_stream_payments.domain.models;

public enum PaymentStatus {
    PENDING,
    PROCESSING,
    CANCELLATION_REQUESTED,
    APPROVED,
    CANCELLED,
    FAILED;

    public boolean canTransitionTo(PaymentStatus nextStatus) {
        return switch (this) {
            case PENDING -> nextStatus == PROCESSING || nextStatus == APPROVED || nextStatus == FAILED
                    || nextStatus == CANCELLATION_REQUESTED || nextStatus == CANCELLED;
            case PROCESSING -> nextStatus == APPROVED || nextStatus == FAILED
                    || nextStatus == CANCELLATION_REQUESTED || nextStatus == CANCELLED;
            case CANCELLATION_REQUESTED -> nextStatus == PROCESSING || nextStatus == APPROVED
                    || nextStatus == FAILED || nextStatus == CANCELLED;
            case APPROVED, FAILED, CANCELLED -> false;
        };
    }
}