package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.ops;

import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging.OutboxRedriveService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class OutboxRedriveControllerTest {

    @Mock
    private OutboxRedriveService redriveService;

    @Test
    void shouldRequireANonBlankOperationsToken() {
        assertThrows(IllegalStateException.class,
                () -> new OutboxRedriveController(redriveService, " "));
    }

    @Test
    void shouldAuthorizeRedriveAndReturnNoContent() {
        var controller = new OutboxRedriveController(redriveService, "secret");
        UUID eventId = UUID.randomUUID();

        var response = controller.redrive(eventId, "secret");

        assertEquals(204, response.getStatusCode().value());
        verify(redriveService).redrive(eventId);
    }

    @Test
    void shouldRejectAnInvalidOperationsToken() {
        var controller = new OutboxRedriveController(redriveService, "secret");

        var response = controller.redrive(UUID.randomUUID(), "wrong");

        assertEquals(401, response.getStatusCode().value());
        verify(redriveService, never()).redrive(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldRejectMissingOperationsToken() {
        var controller = new OutboxRedriveController(redriveService, "secret");

        var response = controller.redrive(UUID.randomUUID(), null);

        assertEquals(401, response.getStatusCode().value());
        verify(redriveService, never()).redrive(org.mockito.ArgumentMatchers.any());
    }
}
