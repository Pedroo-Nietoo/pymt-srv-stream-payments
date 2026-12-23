package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.configuration.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.security.service-auth")
public record ServiceAuthProperties(
        boolean enabled,
        String token
) {
}
