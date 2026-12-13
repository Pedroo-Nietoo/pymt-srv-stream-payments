package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web;

import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CancelPaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Money;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentMethod;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web.exception.RestExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class CancelPaymentControllerTest {

    private MockMvc mockMvc;

    @Mock
    private CancelPaymentUseCase cancelPaymentUseCase;

    @InjectMocks
    private CancelPaymentController cancelPaymentController;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(cancelPaymentController)
                .setControllerAdvice(new RestExceptionHandler())
                .build();
    }

    @Test
    void shouldReturn202WhenCancellationIsAccepted() throws Exception {
        Payment payment = Payment.create(
                "cust-1", "key", Money.of(java.math.BigDecimal.TEN, "BRL"), PaymentMethod.PIX
        );
        UUID id = payment.getId();
        payment.requestCancellation();
        when(cancelPaymentUseCase.execute(id, "cust-1")).thenReturn(payment);

        mockMvc.perform(post("/payments/{id}/cancel", id).header("X-Customer-Id", "cust-1"))
                .andExpect(status().isAccepted())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .header().string("Location", org.hamcrest.Matchers.containsString("/v1/payments/")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.status").value("CANCELLATION_REQUESTED"));
    }
}