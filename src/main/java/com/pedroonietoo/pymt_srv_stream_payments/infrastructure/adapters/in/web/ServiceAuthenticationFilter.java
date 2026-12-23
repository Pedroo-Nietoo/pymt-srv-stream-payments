package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web.exception.response.ApiErrorResponse;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.configuration.properties.ServiceAuthProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 30)
@EnableConfigurationProperties(ServiceAuthProperties.class)
public class ServiceAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ServiceAuthenticationFilter.class);
    private static final String BEARER_PREFIX = "Bearer ";

    private final boolean enabled;
    private final byte[] expectedTokenBytes;
    private final ObjectMapper objectMapper;

    public ServiceAuthenticationFilter(
            ServiceAuthProperties properties,
            ObjectMapper objectMapper) {
        this.enabled = properties.enabled();
        if (this.enabled && !StringUtils.hasText(properties.token())) {
            throw new IllegalStateException("Service authentication requires a non-blank token when enabled");
        }
        this.expectedTokenBytes = properties.token() != null
                ? properties.token().getBytes(StandardCharsets.UTF_8)
                : new byte[0];
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        String paymentsPrefix = request.getContextPath() + "/v1/payments";
        return !path.equals(paymentsPrefix) && !path.startsWith(paymentsPrefix + "/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if (!enabled) {
            filterChain.doFilter(request, response);
            return;
        }

        String providedToken = extractBearerToken(request.getHeader(HttpHeaders.AUTHORIZATION));
        if (providedToken == null || !MessageDigest.isEqual(
                expectedTokenBytes,
                providedToken.getBytes(StandardCharsets.UTF_8))) {
            log.atWarn()
                    .addKeyValue("event", "http.server.auth.failed")
                    .addKeyValue("method", request.getMethod())
                    .addKeyValue("uri", request.getRequestURI())
                    .log("Rejected unauthenticated service request");
            writeUnauthorizedResponse(response);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private String extractBearerToken(String authorizationHeader) {
        if (!StringUtils.hasText(authorizationHeader)
                || authorizationHeader.length() <= BEARER_PREFIX.length()
                || !authorizationHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = authorizationHeader.substring(BEARER_PREFIX.length()).trim();
        return StringUtils.hasText(token) ? token : null;
    }

    private void writeUnauthorizedResponse(HttpServletResponse response) throws IOException {
        var apiError = new ApiErrorResponse(
                HttpStatus.UNAUTHORIZED,
                "Missing or invalid service authentication token",
                "Provide a valid Bearer token in the Authorization header");
        apiError.addSubError("UNAUTHORIZED", "Service authentication is required to access payment endpoints");

        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), apiError);
    }
}
