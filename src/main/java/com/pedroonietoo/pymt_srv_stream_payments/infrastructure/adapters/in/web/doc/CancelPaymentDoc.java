package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web.doc;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.web.dto.PaymentResponse;
import org.springframework.http.ResponseEntity;

import java.util.UUID;

@Tag(name = "Payments")
public interface CancelPaymentDoc {

    @Operation(summary = "Solicitar cancelamento", description = "Registra uma solicitação assíncrona de cancelamento.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "202", description = "Solicitação de cancelamento aceita"),
            @ApiResponse(responseCode = "401", description = "Token de autenticação de serviço ausente ou inválido"),
            @ApiResponse(responseCode = "404", description = "Pagamento não encontrado"),
            @ApiResponse(responseCode = "422", description = "Transição de status inválida (Ex: Pagamento não está PENDING)")
    })
    ResponseEntity<PaymentResponse> cancel(
            @Parameter(in = ParameterIn.PATH, name = "id", required = true, description = "ID (UUID) do pagamento")
            UUID id,
            @Parameter(in = ParameterIn.HEADER, name = "X-Customer-Id", required = true)
            @NotBlank @Size(max = 100) String customerId
    );
}