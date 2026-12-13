package com.bcra.events.messaging.dto;

import java.util.Objects;
import java.util.Set;

/** Actor de soporte obtenido de claims OIDC verificados (sujeto y roles). */
public record AuthenticatedSupportActor(String subject, Set<String> roles) {
    public AuthenticatedSupportActor {
        Objects.requireNonNull(subject, "subject");
        roles = Set.copyOf(Objects.requireNonNull(roles, "roles"));
        if (subject.isBlank()) {
            throw new IllegalArgumentException("subject is required");
        }
    }
}
