package com.pedroonietoo.pymt_srv_stream_payments.application.ports.in;

import java.util.UUID;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;

public interface CancelPaymentUseCase {

    Payment execute(UUID paymentId, String customerId);
}