package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentRequestLoggingFilterTest {

 private final PaymentRequestLoggingFilter filter = new PaymentRequestLoggingFilter(new ObjectMapper());

 @Test
 void shouldLogOnlyAllowlistedPaymentPayloadFields() {
  byte[] body = """
    {"amount":21.05,"currency":"BRL","method":"PIX","customerId":"private-customer",
     "idempotencyKey":"private-key","cardNumber":"4111111111111111"}
    """.getBytes(StandardCharsets.UTF_8);

  assertEquals(Map.of("amount", "21.05", "currency", "BRL", "method", "PIX"),
    filter.safePayloadSummary("POST", "/v1/payments", body));
 }

 @Test
 void shouldNotCaptureBodiesForOtherRoutesOrMethods() {
  byte[] body = "{\"amount\":10,\"currency\":\"BRL\",\"method\":\"PIX\"}"
    .getBytes(StandardCharsets.UTF_8);

  assertTrue(filter.safePayloadSummary("GET", "/v1/payments/123", body).isEmpty());
  assertTrue(filter.safePayloadSummary("POST", "/v1/payments/123/cancel", body).isEmpty());
 }
}