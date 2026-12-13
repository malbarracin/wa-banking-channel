package com.bcra.events.exception;

import java.time.Instant;
import java.util.List;

/** Respuesta común para errores de la API. */
public record ErrorResponse(ErrorCode code, String message, List<FieldError> details, Instant timestamp) {
    public ErrorResponse {
        details = List.copyOf(details);
    }
}
