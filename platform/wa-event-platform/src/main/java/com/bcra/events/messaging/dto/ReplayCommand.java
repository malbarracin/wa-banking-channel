package com.bcra.events.messaging.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;

/**
 * Pedido de reproceso autorizado. El token debe ser un Bearer OIDC verificado; el actor nunca se toma de un
 * nombre enviado por el cliente.
 */
public record ReplayCommand(String accessToken, JsonNode deadLetter, String diagnosisReference) {
    public ReplayCommand {
        Objects.requireNonNull(accessToken, "accessToken");
        Objects.requireNonNull(deadLetter, "deadLetter");
        Objects.requireNonNull(diagnosisReference, "diagnosisReference");
        if (accessToken.isBlank() || diagnosisReference.isBlank()) {
            throw new IllegalArgumentException("accessToken and diagnosisReference are required");
        }
    }
}
