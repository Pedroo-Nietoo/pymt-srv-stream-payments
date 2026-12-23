package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web;

import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.GetPaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web.doc.GetPaymentDoc;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web.dto.PaymentResponse;
import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/payments")
@Validated
public class GetPaymentController implements GetPaymentDoc {

    private final GetPaymentUseCase getPaymentUseCase;

    public GetPaymentController(GetPaymentUseCase getPaymentUseCase) {
        this.getPaymentUseCase = getPaymentUseCase;
    }

    @GetMapping("/{id}")
    @RateLimiter(name = "payment-api")
    public ResponseEntity<PaymentResponse> getById(
            @PathVariable UUID id,
            @RequestHeader("X-Customer-Id") String customerId
    ) {
        Payment payment = getPaymentUseCase.execute(id, customerId);
        return ResponseEntity.ok(PaymentResponse.fromDomain(payment));
    }
}