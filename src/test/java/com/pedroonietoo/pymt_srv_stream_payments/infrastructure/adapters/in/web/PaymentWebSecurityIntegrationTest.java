package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web;

import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CancelPaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CreatePaymentInput;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CreatePaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.GetPaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Money;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentMethod;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.ops.OutboxRedriveController;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging.OutboxRedriveService;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.configuration.JacksonConfig;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.configuration.WebConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {
                CreatePaymentController.class,
                GetPaymentController.class,
                CancelPaymentController.class,
                OutboxRedriveController.class
        },
        properties = {
                "app.security.service-auth.enabled=true",
                "app.security.service-auth.token=integration-service-token",
                "app.outbox.redrive.enabled=true",
                "app.outbox.redrive.token=integration-ops-token"
        }
)
@Import({WebConfig.class, JacksonConfig.class, ServiceAuthenticationFilter.class, PaymentRequestLoggingFilter.class})
class PaymentWebSecurityIntegrationTest {

    private static final String SERVICE_AUTH_HEADER = "Bearer integration-service-token";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CreatePaymentUseCase createPaymentUseCase;

    @MockitoBean
    private GetPaymentUseCase getPaymentUseCase;

    @MockitoBean
    private CancelPaymentUseCase cancelPaymentUseCase;

    @MockitoBean
    private OutboxRedriveService outboxRedriveService;

    @Test
    void shouldRejectCreatePaymentWithoutServiceToken() throws Exception {
        mockMvc.perform(post("/v1/payments")
                        .header("Idempotency-Key", "idemp-1")
                        .header("X-Customer-Id", "cust-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00,\"currency\":\"BRL\",\"method\":\"PIX\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("X-Request-ID"))
                .andExpect(jsonPath("$.apiError.errorCode").value(401));

        verifyNoInteractions(createPaymentUseCase);
    }

    @Test
    void shouldRejectCreatePaymentWithInvalidServiceToken() throws Exception {
        mockMvc.perform(post("/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer wrong-token")
                        .header("Idempotency-Key", "idemp-1")
                        .header("X-Customer-Id", "cust-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00,\"currency\":\"BRL\",\"method\":\"PIX\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.apiError.errorCode").value(401));

        verifyNoInteractions(createPaymentUseCase);
    }

    @Test
    void shouldAcceptCreatePaymentWithValidServiceToken() throws Exception {
        Payment payment = Payment.create("cust-1", "idemp-1", Money.of(new BigDecimal("100.00"), "BRL"), PaymentMethod.PIX);
        when(createPaymentUseCase.execute(any(CreatePaymentInput.class))).thenReturn(payment);

        mockMvc.perform(post("/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, SERVICE_AUTH_HEADER)
                        .header("Idempotency-Key", "idemp-1")
                        .header("X-Customer-Id", "cust-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00,\"currency\":\"BRL\",\"method\":\"PIX\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.customerId").value("cust-1"));
    }

    @Test
    void shouldRequireServiceTokenForGetAndCancelPayment() throws Exception {
        UUID paymentId = UUID.randomUUID();
        Payment payment = Payment.create("cust-1", "idemp-1", Money.of(BigDecimal.TEN, "BRL"), PaymentMethod.PIX);
        when(getPaymentUseCase.execute(paymentId, "cust-1")).thenReturn(payment);

        mockMvc.perform(get("/v1/payments/{id}", paymentId)
                        .header("X-Customer-Id", "cust-1"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/v1/payments/{id}/cancel", paymentId)
                        .header("X-Customer-Id", "cust-1"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/v1/payments/{id}", paymentId)
                        .header(HttpHeaders.AUTHORIZATION, SERVICE_AUTH_HEADER)
                        .header("X-Customer-Id", "cust-1"))
                .andExpect(status().isOk());

        payment.requestCancellation();
        when(cancelPaymentUseCase.execute(paymentId, "cust-1")).thenReturn(payment);

        mockMvc.perform(post("/v1/payments/{id}/cancel", paymentId)
                        .header(HttpHeaders.AUTHORIZATION, SERVICE_AUTH_HEADER)
                        .header("X-Customer-Id", "cust-1"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("CANCELLATION_REQUESTED"));
    }

    @Test
    void shouldProtectOutboxRedriveRouteWithOperationsToken() throws Exception {
        UUID eventId = UUID.randomUUID();

        mockMvc.perform(post("/v1/internal/ops/outbox/{eventId}/redrive", eventId))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/v1/internal/ops/outbox/{eventId}/redrive", eventId)
                        .header("X-Operations-Token", "wrong-ops-token"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/v1/internal/ops/outbox/{eventId}/redrive", eventId)
                        .header("X-Operations-Token", "integration-ops-token"))
                .andExpect(status().isNoContent());

        verify(outboxRedriveService).redrive(eventId);
    }
}
