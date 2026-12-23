package com.pedroonietoo.pymt_srv_stream_payments.application.ports.in;

import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentStatusChangedEvent;

public interface ApplyPaymentStatusUseCase {
    void execute(EventEnvelope<PaymentStatusChangedEvent> event);
}
