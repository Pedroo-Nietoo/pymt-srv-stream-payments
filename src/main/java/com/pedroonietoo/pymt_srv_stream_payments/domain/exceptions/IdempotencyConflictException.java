package com.pedroonietoo.pymt_srv_stream_payments.domain.exceptions;

public class IdempotencyConflictException extends RuntimeException {
    public IdempotencyConflictException(String message) {
        super(message);
    }
}
