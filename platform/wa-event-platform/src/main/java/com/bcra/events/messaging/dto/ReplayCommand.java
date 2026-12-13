package com.bcra.events.messaging.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;

/**
 * Authorized support replay request. The access token must be a verified OIDC bearer token; the actor is never
 * taken from a client-supplied name.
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
