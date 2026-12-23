package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web;

import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CancelPaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web.doc.CancelPaymentDoc;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web.dto.PaymentResponse;
import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.UUID;

@RestController
@RequestMapping("/payments")
@Validated
public class CancelPaymentController implements CancelPaymentDoc {

    private final CancelPaymentUseCase cancelPaymentUseCase;

    public CancelPaymentController(CancelPaymentUseCase cancelPaymentUseCase) {
        this.cancelPaymentUseCase = cancelPaymentUseCase;
    }

    @PostMapping("/{id}/cancel")
    @RateLimiter(name = "payment-api")
    public ResponseEntity<PaymentResponse> cancel(
            @PathVariable UUID id,
            @RequestHeader("X-Customer-Id") String customerId
    ) {
        var payment = cancelPaymentUseCase.execute(id, customerId);
        var location = UriComponentsBuilder.fromPath("/v1/payments/{id}")
                .buildAndExpand(id)
                .toUri();
        return ResponseEntity.accepted()
                .header(HttpHeaders.LOCATION, location.toString())
                .body(PaymentResponse.fromDomain(payment));
    }
}