package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class PaymentRequestLoggingFilter extends OncePerRequestFilter {

 private static final Logger log = LoggerFactory.getLogger(PaymentRequestLoggingFilter.class);
 private static final int MAX_CACHED_REQUEST_BYTES = 1_048_576;

 private final ObjectMapper objectMapper;

 public PaymentRequestLoggingFilter(ObjectMapper objectMapper) {
  this.objectMapper = objectMapper;
 }

 @Override
 protected boolean shouldNotFilter(HttpServletRequest request) {
  return !request.getRequestURI().startsWith(request.getContextPath() + "/v1/");
 }

 @Override
 protected void doFilterInternal(
   HttpServletRequest request,
   HttpServletResponse response,
   FilterChain filterChain) throws ServletException, IOException {
  ContentCachingRequestWrapper wrappedRequest = new ContentCachingRequestWrapper(
    request,
    MAX_CACHED_REQUEST_BYTES);
  String incomingRequestId = request.getHeader("X-Request-ID");
  String requestId = StringUtils.hasText(incomingRequestId)
    ? incomingRequestId.trim()
    : UUID.randomUUID().toString();
  response.setHeader("X-Request-ID", requestId);
  MDC.put("requestId", requestId);
  long startNanos = System.nanoTime();

  try {
   filterChain.doFilter(wrappedRequest, response);
  } finally {
   try {
    LoggingEventBuilder event = log.atInfo()
      .addKeyValue("event", "http.server.request")
      .addKeyValue("method", wrappedRequest.getMethod())
      .addKeyValue("uri", wrappedRequest.getRequestURI())
      .addKeyValue("status", response.getStatus())
      .addKeyValue("durationMs", (System.nanoTime() - startNanos) / 1_000_000.0);

    String location = response.getHeader("Location");
    if (StringUtils.hasText(location)) {
     event.addKeyValue("resourceLocation", location);
    }

    Map<String, String> payloadSummary = safePayloadSummary(
      wrappedRequest.getMethod(),
      wrappedRequest.getRequestURI(),
      wrappedRequest.getContentAsByteArray());
    if (!payloadSummary.isEmpty()) {
     event.addKeyValue("payloadSummary", payloadSummary);
    }

    event.log("HTTP request completed");
   } finally {
    MDC.remove("requestId");
   }
  }
 }

 Map<String, String> safePayloadSummary(String method, String uri, byte[] requestBody) {
  if (!"POST".equalsIgnoreCase(method) || !uri.endsWith("/payments") || requestBody.length == 0) {
   return Map.of();
  }

  try {
   JsonNode payload = objectMapper.readTree(requestBody);
   Map<String, String> summary = new LinkedHashMap<>();
   addIfPresent(summary, payload, "amount");
   addIfPresent(summary, payload, "currency");
   addIfPresent(summary, payload, "method");
   return Map.copyOf(summary);
  } catch (IOException exception) {
   return Map.of();
  }
 }

 private void addIfPresent(Map<String, String> summary, JsonNode payload, String field) {
  JsonNode value = payload.get(field);
  if (value != null && !value.isNull()) {
   summary.put(field, value.asText());
  }
 }
}