package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.GetPaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Money;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentMethod;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web.exception.RestExceptionHandler;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.configuration.properties.ServiceAuthProperties;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ServiceAuthenticationFilterTest {

    private static final String VALID_TOKEN = "test-service-secret";

    @Mock
    private GetPaymentUseCase getPaymentUseCase;

    private ObjectMapper createObjectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    private MockMvc buildMockMvc(ServiceAuthProperties properties) {
        var filter = new ServiceAuthenticationFilter(properties, createObjectMapper());
        var controller = new GetPaymentController(getPaymentUseCase);
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new RestExceptionHandler())
                .addFilters(filter)
                .build();
    }

    @Test
    void shouldFailStartupWhenEnabledWithBlankOrNullToken() {
        ObjectMapper mapper = createObjectMapper();
        assertThrows(IllegalStateException.class,
                () -> new ServiceAuthenticationFilter(new ServiceAuthProperties(true, null), mapper));
        assertThrows(IllegalStateException.class,
                () -> new ServiceAuthenticationFilter(new ServiceAuthProperties(true, "   "), mapper));
    }

    @Test
    void shouldAllowBlankTokenWhenDisabled() throws Exception {
        var filter = new ServiceAuthenticationFilter(new ServiceAuthProperties(false, ""), createObjectMapper());
        var request = new MockHttpServletRequest("GET", "/v1/payments/" + UUID.randomUUID());
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        verify(chain).doFilter(request, response);
    }

    @Test
    void shouldFilterOnlyPaymentRoutes() {
        var filter = new ServiceAuthenticationFilter(new ServiceAuthProperties(true, VALID_TOKEN), createObjectMapper());

        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("POST", "/v1/payments")));
        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/v1/payments/123")));
        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("POST", "/v1/payments/123/cancel")));

        MockHttpServletRequest withContextPath = new MockHttpServletRequest("POST", "/api/v1/payments");
        withContextPath.setContextPath("/api");
        assertFalse(filter.shouldNotFilter(withContextPath));

        assertTrue(filter.shouldNotFilter(new MockHttpServletRequest("POST", "/v1/internal/ops/outbox/123/redrive")));
        assertTrue(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/actuator/health")));
        assertTrue(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/v3/api-docs")));
    }

    @Test
    void shouldReturn401WhenAuthorizationHeaderIsMissing() throws Exception {
        var filter = new ServiceAuthenticationFilter(new ServiceAuthProperties(true, VALID_TOKEN), createObjectMapper());
        var request = new MockHttpServletRequest("GET", "/v1/payments/" + UUID.randomUUID());
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("Missing or invalid service authentication token"));
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    void shouldReturn401ForInvalidSchemeOrBlankOrWrongToken() throws Exception {
        var filter = new ServiceAuthenticationFilter(new ServiceAuthProperties(true, VALID_TOKEN), createObjectMapper());
        var chain = mock(FilterChain.class);

        for (String header : new String[]{"Basic dXNlcjpwYXNz", "Bearer ", "Bearer    ", "Bearer wrong-token"}) {
            var request = new MockHttpServletRequest("POST", "/v1/payments");
            request.addHeader(HttpHeaders.AUTHORIZATION, header);
            var response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            assertEquals(401, response.getStatus());
            verify(chain, never()).doFilter(request, response);
        }
    }

    @Test
    void shouldAllowRequestWithValidBearerToken() throws Exception {
        var filter = new ServiceAuthenticationFilter(new ServiceAuthProperties(true, VALID_TOKEN), createObjectMapper());
        var request = new MockHttpServletRequest("POST", "/v1/payments");
        request.addHeader(HttpHeaders.AUTHORIZATION, "bearer " + VALID_TOKEN);
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        verify(chain).doFilter(request, response);
    }
}
