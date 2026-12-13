package com.bcra.events.messaging.service;

import com.bcra.events.messaging.dto.AuthenticatedSupportActor;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * Resuelve el actor de soporte desde un access token OIDC verificado. Un nombre de actor suelto nunca cuenta
 * como identidad.
 */
public class OidcSupportIdentity {
    private final JwtDecoder jwtDecoder;
    private final String supportRole;

    public OidcSupportIdentity(JwtDecoder jwtDecoder, String supportRole) {
        this.jwtDecoder = Objects.requireNonNull(jwtDecoder, "jwtDecoder");
        this.supportRole = Objects.requireNonNull(supportRole, "supportRole");
        if (supportRole.isBlank()) {
            throw new IllegalArgumentException("supportRole is required");
        }
    }

    /** Decodifica y autoriza el Bearer; rechaza tokens inválidos o sin el rol de soporte. */
    public AuthenticatedSupportActor authenticate(String accessToken) {
        Objects.requireNonNull(accessToken, "accessToken");
        try {
            Jwt jwt = jwtDecoder.decode(accessToken.trim());
            Set<String> roles = rolesOf(jwt);
            if (!roles.contains(supportRole)) {
                throw new SecurityException("Support authorization required");
            }
            String subject = jwt.getSubject();
            if (subject == null || subject.isBlank()) {
                throw new SecurityException("Support identity missing subject");
            }
            return new AuthenticatedSupportActor(subject, roles);
        } catch (JwtException exception) {
            throw new SecurityException("Support identity verification failed", exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<String> rolesOf(Jwt jwt) {
        Set<String> roles = new HashSet<>();
        Object claim = jwt.getClaim("roles");
        if (claim instanceof Collection<?> collection) {
            collection.stream().map(Object::toString).forEach(roles::add);
        }
        Object realmAccess = jwt.getClaim("realm_access");
        if (realmAccess instanceof java.util.Map<?, ?> map) {
            Object nested = map.get("roles");
            if (nested instanceof Collection<?> collection) {
                collection.stream().map(Object::toString).forEach(roles::add);
            }
        }
        List<String> scope = jwt.getClaimAsStringList("scope");
        if (scope != null) {
            roles.addAll(scope);
        }
        return Set.copyOf(roles);
    }
}
