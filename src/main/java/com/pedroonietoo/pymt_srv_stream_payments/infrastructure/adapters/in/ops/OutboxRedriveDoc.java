package com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.in.ops;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;

import java.util.UUID;

@Tag(name = "Operations", description = "Operações internas de recuperação do serviço")
public interface OutboxRedriveDoc {

 @Operation(summary = "Reprocessar evento com falha na outbox", description = "Reagenda para publicação um evento da outbox em estado FAILED. "
   + "A operação é interna e exige o token operacional configurado no serviço.")
 @ApiResponses(value = {
   @ApiResponse(responseCode = "204", description = "Evento recolocado na fila de publicação"),
   @ApiResponse(responseCode = "401", description = "Token operacional ausente ou inválido"),
   @ApiResponse(responseCode = "404", description = "Evento da outbox não encontrado"),
   @ApiResponse(responseCode = "422", description = "Evento não está em estado FAILED")
 })
 ResponseEntity<Void> redrive(
   @Parameter(in = ParameterIn.PATH, name = "eventId", required = true, description = "UUID do evento da outbox que será reprocessado", example = "b7a2e2f4-7e82-4217-91f9-9eb10c9c223a") UUID eventId,
   @Parameter(in = ParameterIn.HEADER, name = "X-Operations-Token", required = true, description = "Token operacional configurado em OUTBOX_REDRIVE_TOKEN", example = "local-operations-token") String providedToken);
}