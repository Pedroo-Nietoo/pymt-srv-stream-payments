package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.ops;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging.OutboxRedriveService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

@RestController
@RequestMapping("/internal/ops/outbox")
@ConditionalOnProperty(name = "app.outbox.redrive.enabled", havingValue = "true")
public class OutboxRedriveController implements OutboxRedriveDoc {

    private final OutboxRedriveService redriveService;
    private final String expectedToken;

    public OutboxRedriveController(
            OutboxRedriveService redriveService,
            @Value("${app.outbox.redrive.token}") String expectedToken) {
        if (expectedToken.isBlank()) {
            throw new IllegalStateException("Outbox redrive requires a non-blank operations token");
        }
        this.redriveService = redriveService;
        this.expectedToken = expectedToken;
    }

    @PostMapping("/{eventId}/redrive")
    @Override
    public ResponseEntity<Void> redrive(
            @PathVariable UUID eventId,
            @RequestHeader("X-Operations-Token") String providedToken) {
        if (!MessageDigest.isEqual(
                expectedToken.getBytes(StandardCharsets.UTF_8),
                providedToken.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        redriveService.redrive(eventId);
        return ResponseEntity.noContent().build();
    }
}
